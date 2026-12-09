# Crée la clé du dépôt F-Droid de Still (une seule fois) et la range dans les secrets du dépôt GitHub.
#   %USERPROFILE%\.android-keys\fdroid-repo.p12 : la clé (RSA 4096) qui signe la liste du dépôt F-Droid
#   Secrets GitHub FDROID_KEYSTORE et FDROID_KEYSTORE_PASS : lus par .github/workflows/fdroid.yml
# À sauvegarder (gestionnaire de mots de passe + copie du .p12) : avec une autre clé, les téléphones
# qui ont ajouté le dépôt refuseraient sa liste et il faudrait le rajouter partout.

$ErrorActionPreference = "Stop"
$dir = Join-Path $env:USERPROFILE ".android-keys"
$p12 = Join-Path $dir "fdroid-repo.p12"
$keytool = Join-Path $env:LOCALAPPDATA "Android\jdk21\bin\keytool.exe"
$gh = "C:\Program Files\GitHub CLI\gh.exe"
$repo = "DeepWaters82/Still"

if (Test-Path $p12) { Write-Host "La clé existe déjà : $p12 (rien n'est changé)."; exit 1 }
if (-not (Test-Path $keytool)) { Write-Host "keytool introuvable : $keytool"; exit 1 }
if (-not (Test-Path $gh)) { Write-Host "GitHub CLI introuvable : $gh"; exit 1 }

function Read-Plain([string]$prompt) {
  $s = Read-Host $prompt -AsSecureString
  $b = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($s)
  try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b) }
}

Write-Host "Clé du dépôt F-Droid : choisissez un mot de passe différent de celui de la clé de Still."
$pw = Read-Plain "Mot de passe (12 caractères au moins, sans accents)"
$pw2 = Read-Plain "Encore une fois"
if ($pw -ne $pw2) { Write-Host "Les deux mots de passe diffèrent. Rien n'est créé."; exit 1 }
if ($pw.Length -lt 12) { Write-Host "Trop court (12 caractères au moins). Rien n'est créé."; exit 1 }
if ($pw -match '[^\x21-\x7E]') { Write-Host "Lettres sans accents ni espaces seulement. Rien n'est créé."; exit 1 }

New-Item -ItemType Directory -Force $dir | Out-Null
$env:STILL_REPO_PW = $pw
try {
  & $keytool -genkeypair -keystore $p12 -storetype PKCS12 -alias fdroid -keyalg RSA -keysize 4096 `
    -validity 10000 -dname "CN=Still F-Droid repo, O=deepwaters82" -storepass:env STILL_REPO_PW -keypass:env STILL_REPO_PW
  if ($LASTEXITCODE -ne 0 -or -not (Test-Path $p12)) { Write-Host "keytool a échoué. Rien n'est créé."; exit 1 }
} finally {
  Remove-Item Env:STILL_REPO_PW -ErrorAction SilentlyContinue
}

$b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($p12))
& $gh secret set FDROID_KEYSTORE --repo $repo --body $b64
if ($LASTEXITCODE -ne 0) { Write-Host "Envoi du secret FDROID_KEYSTORE refusé par GitHub."; exit 1 }
& $gh secret set FDROID_KEYSTORE_PASS --repo $repo --body $pw
if ($LASTEXITCODE -ne 0) { Write-Host "Envoi du secret FDROID_KEYSTORE_PASS refusé par GitHub."; exit 1 }

Write-Host ""
Write-Host "Clé créée : $p12"
Write-Host "Secrets FDROID_KEYSTORE et FDROID_KEYSTORE_PASS enregistrés dans $repo."
Write-Host "Sauvegardez le mot de passe et une copie du fichier .p12 ailleurs que sur ce PC."
