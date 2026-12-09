# Crée la clé de publication de Still (une seule fois).
#   %USERPROFILE%\.android-keys\still-release.jks : la clé (RSA 4096, valable 10 000 jours)
#   %USERPROFILE%\.android-keys\still.properties  : chemin et mot de passe, lus par Gradle
# À sauvegarder ailleurs que sur ce PC (gestionnaire de mots de passe + copie du .jks) :
# sans cette clé, plus aucune mise à jour de Still ne pourra s'installer par-dessus.

$ErrorActionPreference = "Stop"
$dir = Join-Path $env:USERPROFILE ".android-keys"
$jks = Join-Path $dir "still-release.jks"
$props = Join-Path $dir "still.properties"
$keytool = Join-Path $env:LOCALAPPDATA "Android\jdk21\bin\keytool.exe"

if (Test-Path $jks) { Write-Host "La clé existe déjà : $jks (rien n'est changé)."; exit 1 }
if (-not (Test-Path $keytool)) { Write-Host "keytool introuvable : $keytool"; exit 1 }

function Read-Plain([string]$prompt) {
  $s = Read-Host $prompt -AsSecureString
  $b = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($s)
  try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b) }
}

$pw = Read-Plain "Mot de passe de la clé (12 caractères au moins, sans accents)"
$pw2 = Read-Plain "Encore une fois"
if ($pw -ne $pw2) { Write-Host "Les deux mots de passe diffèrent. Rien n'est créé."; exit 1 }
if ($pw.Length -lt 12) { Write-Host "Trop court (12 caractères au moins). Rien n'est créé."; exit 1 }
if ($pw -match '[^\x21-\x7E]') { Write-Host "Lettres sans accents ni espaces seulement. Rien n'est créé."; exit 1 }

New-Item -ItemType Directory -Force $dir | Out-Null
$env:STILL_KEY_PW = $pw
try {
  & $keytool -genkeypair -keystore $jks -storetype PKCS12 -alias still -keyalg RSA -keysize 4096 `
    -validity 10000 -dname "CN=Still, O=deepwaters82" -storepass:env STILL_KEY_PW -keypass:env STILL_KEY_PW
} finally {
  Remove-Item Env:STILL_KEY_PW -ErrorAction SilentlyContinue
}
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $jks)) { Write-Host "keytool a échoué. Rien n'est créé."; exit 1 }

# Fichier de propriétés Java : la barre oblique inverse s'écrit doublée.
$esc = $pw -replace '\\', '\\'
Set-Content -Path $props -Encoding ascii -Value @(
  "storeFile=$($jks -replace '\\', '/')",
  "storePassword=$esc",
  "keyAlias=still",
  "keyPassword=$esc"
)
Write-Host ""
Write-Host "Clé créée : $jks"
Write-Host "Réglages pour Gradle : $props"
Write-Host "Sauvegardez le mot de passe et une copie du fichier .jks ailleurs que sur ce PC."
