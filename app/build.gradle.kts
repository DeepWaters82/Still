import java.util.Properties

plugins {
  id("com.android.application")
}

// Clé de publication (0.7.3) : hors du projet, dans %USERPROFILE%\.android-keys (créée par
// tools/creer-cle.ps1). Ni la clé ni son mot de passe ne doivent finir dans le dépôt.
val signingFile = File(System.getProperty("user.home"), ".android-keys/still.properties")
val signing = Properties().apply { if (signingFile.isFile) signingFile.inputStream().use { load(it) } }
val hasKey = signing.getProperty("storeFile")?.let { File(it).isFile } == true
if (!hasKey) logger.warn("Still : pas de clé de publication (${signingFile.path}), APK signé avec la clé de débogage")

android {
  namespace = "io.github.deepwaters82.still"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "io.github.deepwaters82.still"
    minSdk = 29
    targetSdk = 36
    versionCode = 40
    versionName = "0.7.7"
  }

  signingConfigs {
    if (hasKey) create("still") {
      storeFile = File(signing.getProperty("storeFile"))
      storePassword = signing.getProperty("storePassword")
      keyAlias = signing.getProperty("keyAlias")
      keyPassword = signing.getProperty("keyPassword")
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.findByName("still") ?: signingConfigs.getByName("debug")
    }
    debug {
      // Même clé que la release : la version de débogage (essais par adb) s'installe par-dessus.
      signingConfigs.findByName("still")?.let { signingConfig = it }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    buildConfig = false
    resValues = false
  }

  dependenciesInfo {
    includeInApk = false
    includeInBundle = false
  }

  packaging {
    resources.excludes += setOf("META-INF/**", "kotlin/**", "DebugProbesKt.bin")
  }
}
