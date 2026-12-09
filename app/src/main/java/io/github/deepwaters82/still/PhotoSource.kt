package io.github.deepwaters82.still

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size

/** Lecture de la galerie par MediaStore : albums (dossiers) et photos. */
object PhotoSource {
  class Album(val id: String, val name: String, var count: Int, val cover: Uri)

  private val IMAGES: Uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

  fun permissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
      Manifest.permission.READ_MEDIA_IMAGES,
      Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
  }

  fun hasAccess(ctx: Context): Boolean =
    permissions().any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

  /** Accès limité aux photos choisies (Android 14+). */
  fun isPartial(ctx: Context): Boolean =
    Build.VERSION.SDK_INT >= 34 &&
      ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED &&
      ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED

  fun albums(ctx: Context): List<Album> {
    if (!hasAccess(ctx)) return emptyList()
    val byId = LinkedHashMap<String, Album>()
    val projection = arrayOf(
      MediaStore.Images.Media._ID,
      MediaStore.Images.Media.BUCKET_ID,
      MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
    )
    runCatching {
      ctx.contentResolver.query(IMAGES, projection, null, null, "${MediaStore.Images.Media.DATE_MODIFIED} DESC")?.use { c ->
        val iId = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val iBucket = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
        val iName = c.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
        while (c.moveToNext()) {
          val bucket = c.getString(iBucket) ?: continue
          val album = byId[bucket]
          if (album != null) album.count++
          else byId[bucket] = Album(
            bucket,
            c.getString(iName) ?: "Sans nom",
            1,
            ContentUris.withAppendedId(IMAGES, c.getLong(iId)),
          )
        }
      }
    }
    return byId.values.sortedByDescending { it.count }
  }

  /** Photos des albums choisis (tous si aucun), dans le désordre. */
  fun photos(ctx: Context, albums: Set<String>): List<Uri> {
    if (!hasAccess(ctx)) return emptyList()
    val ids = LinkedHashSet<Long>()
    // Albums Still : identifiants enregistrés lors d'un partage depuis la Galerie.
    val customNames = albums.filter { it.startsWith(Prefs.CUSTOM) }.map { it.removePrefix(Prefs.CUSTOM) }
    if (customNames.isNotEmpty()) {
      val all = Prefs(ctx).customAlbums()
      customNames.forEach { n -> all[n]?.forEach { s -> s.toLongOrNull()?.let(ids::add) } }
    }
    val buckets = albums.filterNot { it.startsWith(Prefs.CUSTOM) }
    if (buckets.isNotEmpty() || albums.isEmpty()) {
      val selection = if (buckets.isEmpty()) null
      else "${MediaStore.Images.Media.BUCKET_ID} IN (${buckets.joinToString(",") { "?" }})"
      val args = if (buckets.isEmpty()) null else buckets.toTypedArray()
      runCatching {
        ctx.contentResolver.query(IMAGES, arrayOf(MediaStore.Images.Media._ID), selection, args, null)?.use { c ->
          while (c.moveToNext()) ids += c.getLong(0)
        }
      }
    }
    return ids.map { ContentUris.withAppendedId(IMAGES, it) }.shuffled()
  }

  fun uriOf(id: Long): Uri = ContentUris.withAppendedId(IMAGES, id)

  /**
   * Identifiant MediaStore d'une image partagée par une autre appli : directement si l'adresse
   * vient de MediaStore, sinon en retrouvant le fichier par son nom et sa taille.
   */
  fun idOf(ctx: Context, uri: Uri): Long? {
    if (uri.authority == MediaStore.AUTHORITY) uri.lastPathSegment?.toLongOrNull()?.let { return it }
    return runCatching {
      var name: String? = null
      var size = -1L
      ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
          name = c.getString(0)
          if (!c.isNull(1)) size = c.getLong(1)
        }
      }
      val n = name ?: return@runCatching null
      val sel = if (size >= 0) "${MediaStore.Images.Media.DISPLAY_NAME}=? AND ${MediaStore.Images.Media.SIZE}=?"
      else "${MediaStore.Images.Media.DISPLAY_NAME}=?"
      val args = if (size >= 0) arrayOf(n, size.toString()) else arrayOf(n)
      ctx.contentResolver.query(IMAGES, arrayOf(MediaStore.Images.Media._ID), sel, args, null)?.use { c ->
        if (c.moveToFirst()) c.getLong(0) else null
      }
    }.getOrNull()
  }

  /**
   * Décode une photo juste assez grande pour couvrir [w]×[h] (rotation EXIF appliquée).
   * À appeler hors du fil principal.
   */
  fun decode(ctx: Context, uri: Uri, w: Int, h: Int): Bitmap? = runCatching {
    val src = ImageDecoder.createSource(ctx.contentResolver, uri)
    ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
      // Taille exacte pour couvrir w×h (0.6.6). L'ancien sous-échantillonnage entier gardait
      // souvent la photo entière (12 Mpx pour un écran de 2,6 Mpx) : la carte graphique du
      // Nothing passait 12 à 14 ms par image sur la page photo, au-delà des 8,3 ms à 120 Hz.
      val s = info.size
      val k = maxOf(w.toFloat() / s.width, h.toFloat() / s.height)
      if (k < 1f) decoder.setTargetSize((s.width * k).toInt().coerceAtLeast(1), (s.height * k).toInt().coerceAtLeast(1))
    }
  }.getOrNull()

  fun thumbnail(ctx: Context, uri: Uri, px: Int): Bitmap? =
    runCatching { ctx.contentResolver.loadThumbnail(uri, Size(px, px), null) }.getOrNull()
}
