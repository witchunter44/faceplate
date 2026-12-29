# Makes the key that Faceplate is signed with. Run it once, in PowerShell:
#   powershell -ExecutionPolicy Bypass -File tools\make-keystore.ps1
# It asks for a password of your choice. The password is not saved anywhere: tools\release.ps1 asks for it again.
# Whoever has the key and the password can publish updates in your name; without them you cannot publish any. Keep a copy of both.
param([string]$Path = (Join-Path ([Environment]::GetFolderPath('MyDocuments')) 'Faceplate key\faceplate.jks'))
$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'java.ps1')
$keytool = Join-Path (Find-Java) 'bin\keytool.exe'

$Path = [IO.Path]::GetFullPath($Path)
if (Test-Path $Path) { Write-Host "There is a key already: $Path`nNothing was changed."; exit 1 }

Write-Host "The key will be saved as $Path"
$password = Read-Secret 'Password for the key: at least 8 letters, digits or signs, without accents'
if ($password.Length -lt 8) { Write-Host 'That is too short.'; exit 1 }
if ($password -cnotmatch '^[\x20-\x7E]+$') { Write-Host 'Only plain letters, digits and signs, please: Java cannot use accented letters here.'; exit 1 }
if ($password -cne (Read-Secret 'The same password again')) { Write-Host 'These two are not the same.'; exit 1 }
$name = Read-Host 'Name to put in the key; everybody who gets the app can read it (Enter: Faceplate)'
if (-not $name.Trim()) { $name = 'Faceplate' }
$name = $name -replace '[,"\\=+<>;#]', ' '

New-Item -ItemType Directory -Force (Split-Path $Path) | Out-Null
$env:FACEPLATE_KEY_PASSWORD = $password
try {
    # the password goes through the environment, so that it does not show up in the list of running programs
    & $keytool '-J-Duser.language=en' -genkeypair -keystore $Path -storetype PKCS12 -alias faceplate -keyalg RSA -keysize 4096 -validity 18250 `
        -dname "CN=$name" -storepass:env FACEPLATE_KEY_PASSWORD -keypass:env FACEPLATE_KEY_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw 'keytool could not make the key' }
    $root = Split-Path $PSScriptRoot
    [IO.File]::WriteAllLines((Join-Path $root 'keystore.properties'), @("storeFile=$($Path -replace '\\', '/')", 'keyAlias=faceplate'))
    Write-Host "`nThe key is ready: $Path"
    Write-Host 'Copy it to a safe place now, such as a USB stick, and write the password down somewhere else.'
    Write-Host 'Next: tools\release.ps1'
} finally { Remove-Item Env:FACEPLATE_KEY_PASSWORD -ErrorAction SilentlyContinue }
