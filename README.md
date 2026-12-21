# Still

Un mode veille simple et discret pour la charge du téléphone, dans l'esprit du mode StandBy d'iOS.

![Still : l'heure, la batterie et le lecteur](fastlane/metadata/android/fr-FR/images/phoneScreenshots/1.png)

Posé de côté sur son chargeur (filaire ou sans fil), le téléphone affiche :

- une **horloge** numérique ou analogique (au choix dans les réglages) ;
- la **batterie** (« Pilule » comme dans la barre d'état de One UI, « Nothing » comme celle de Nothing OS, horizontale ou verticale), avec le temps restant avant la charge complète ;
- vos **photos**, des albums que vous choisissez, de 5 à 20 secondes chacune (12 par défaut) ; touchez l'horloge pour laisser toute la place à la photo, avec juste l'heure et une petite pile discrète en bas ;
- les **notifications**, qui arrivent en douceur puis rejoignent une petite pile ; touchez-en une pour la lire en entier, encore une fois pour la ranger ; balayez-la vers la gauche pour passer à la précédente, vers la droite pour la supprimer (du téléphone aussi). En option (décochée par défaut), les bandeaux des autres applis ne passent plus par-dessus (mode Ne pas déranger « Still », le temps de l'affichage : appels et réveils sonnent toujours) ;
- un **lecteur** pour la musique ou la vidéo en cours, coloré d'après la pochette, avec le temps écoulé et la durée ; touchez la barre de progression pour vous déplacer dans le morceau. Touchez la carte pour la masquer, la moitié droite de l'écran pour la ramener. Style **Still**, **Android** (comme le lecteur des Réglages rapides : pochette en fond, barre ondulée) ou **One UI** (comme le volet des Galaxy : pochette assombrie, curseur rond aux couleurs de la pochette, boutons ronds discrets) ;
- une **liste des notifications** : touchez deux fois une notification ou la pile, la liste reste affichée à côté de l'heure ;
- les **appels manqués**, mis en avant au retour (pendant un appel, c'est l'écran d'appel du téléphone qui s'affiche).

**Pages**, comme StandBy : balayez de côté pour passer de la photo à l'horloge et ses widgets (batterie, lecteur, notifications), puis à la **grande horloge** sur tout l'écran (numérique, fine ou épaisse, ou analogique), puis à l'**agenda** (les semaines du mois à gauche, les rendez-vous du jour à droite). Pendant une lecture, une page **Lecteur** s'ajoute après l'horloge : grande pochette, titre, progression et commandes sur tout l'écran. Still se rouvre sur la dernière page vue ; la nuit, il peut s'ouvrir sur la grande horloge. Sur la page photo, touchez la photo pour passer à la suivante. Dans les réglages, cochez les pages à garder (au moins une), ou choisissez « Écran unique » pour garder l'affichage d'avant.

**Démarrage** : par défaut, seulement posé en paysage et en charge ; à plat ou debout, l'écran s'éteint comme d'habitude, et Still se ferme si on remet le téléphone debout. Réglable (toutes positions ; charge filaire ou sans fil seulement). Mode paysage : l'affichage reste en paysage jusqu'à la sortie (pas de bascule en portrait au moment où l'on redresse le téléphone), et si Still ne démarre pas, le téléphone se met en veille normalement.

**Écran pliant (Flip)** (dernier réglage, grisé sur un téléphone qui ne se plie pas) : à demi plié, l'heure et la photo dans la moitié du haut, le lecteur dans celle du bas.

Chiffres **Fine** (comme One UI) ou **Épaisse** (comme l'horloge d'Android : Roboto Flex très grasse, deux tons), pour toutes les horloges numériques.

Option **Material You** : la couleur principale du fond d'écran (Android 12+) pour l'heure et la charge, le reste en blanc, sur fond toujours noir.

La nuit (22 h – 7 h) : normal, rouge sombre, ou écran éteint (touchez-le pour voir l'heure quelques secondes). Touchez deux fois l'écran pour quitter.

**Sobre** : le zoom des photos, leur fondu et les petites animations tournent à 12–30 images par seconde au lieu des 120 de l'écran (aucune différence à l'œil à cette lenteur). Sur un Galaxy S23, environ 4 fois moins d'images dessinées et 3 fois moins de calcul qu'en 0.3.0.

**Activer Still** : une seconde icône ouvre Still tout de suite, sans attendre la charge, même par-dessus l'écran de verrouillage. Sur un Galaxy, mettez simplement l'icône **Still** dans les raccourcis de l'écran de verrouillage (Samsung n'y propose qu'une icône par appli) : lancée de là, elle ouvre Still directement après le déverrouillage, au lieu des réglages. Samsung demande toujours de déverrouiller avant d'ouvrir une appli depuis ces raccourcis.

**Albums de personnes Samsung** : la Galerie ne les partage avec aucune autre appli. Sélectionnez les photos dans la Galerie, puis **Partager › Album Still** : elles forment un album Still à cocher dans les réglages.

## Installation

1. Installer Still d'une de ces façons :
   - **F-Droid** (mises à jour automatiques) : dans F-Droid, Réglages › Dépôts › **+**, puis coller l'adresse ci-dessous (ou l'ouvrir sur le téléphone), et chercher Still :
     `https://deepwaters82.github.io/Still/repo?fingerprint=BA48D774196C0C67E27DDC17EAAD0447BCB0E9DF7DEE97B56AC3B19058BA8ED1`
   - **Obtainium** : ajouter `https://github.com/DeepWaters82/Still` ;
   - ou télécharger le dernier APK dans les [Releases](https://github.com/DeepWaters82/Still/releases).
2. Ouvrir Still, puis **Économiseur d'écran › Ouvrir** : choisir **Still** et **Pendant la charge**.
3. Autoriser **Photos**, **Notifications et lecteur** et, pour la page agenda, **Agenda** (lecture seule). Si l'accès aux notifications est grisé (appli installée hors Play Store) : Infos sur l'appli › ⋮ › **Autoriser les paramètres restreints**, puis recommencer.

Android 10 ou plus récent. Aucune connexion Internet, aucune dépendance : l'APK pèse environ 250 Ko.

Play Protect peut avertir à l'installation (appli inconnue qui lit les notifications) : choisir « Installer quand même ».

**Signature** : depuis la 0.7.3, les APK sont signés avec la clé de Still. Empreinte SHA-256 du certificat :
`fc:49:3a:20:95:4c:51:c2:d2:06:e1:c1:ce:d5:22:63:d9:bb:e2:bd:00:58:0c:3e:fb:76:61:25:6a:27:69:fe`.
Les versions précédentes (signées avec une clé de débogage) doivent être désinstallées avant d'installer la 0.7.3.

## Compiler

Kotlin et les vues d'Android, sans bibliothèque. JDK 17 ou plus, Android SDK 36 :

```
./gradlew assembleRelease
```

Sans clé de publication, l'APK est signé avec la clé de débogage locale.

## Licence

[GPL-3.0](LICENSE). Icônes d'appel : Material Icons (Apache 2.0).
