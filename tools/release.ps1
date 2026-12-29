# Builds the signed files: the AAB for Google Play and the APK for everybody else. Run in PowerShell:
#   powershell -ExecutionPolicy Bypass -File tools\release.ps1
# Needs the key from tools\make-keystore.ps1 and the native libraries (docs\BUILDING.md). Nothing is sent anywhere.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
. (Join-Path $PSScriptRoot 'java.ps1')
if (-not (Test-Path (Join-Path $root 'keystore.properties'))) { Write-Host 'There is no key yet. Run tools\make-keystore.ps1 first.'; exit 1 }
$settings = @{}
Get-Content -Encoding UTF8 (Join-Path $root 'keystore.properties') | ForEach-Object { if ($_ -match '^\s*([^#=]+?)\s*=\s*(.*)$') { $settings[$Matches[1]] = $Matches[2] } }
if (-not (Test-Path $settings.storeFile)) { Write-Host "The key is not at $($settings.storeFile)."; exit 1 }

$env:JAVA_HOME = Find-Java
if (-not $env:GRADLE_USER_HOME -and (Test-Path "$HOME\Android\gradle-home")) { $env:GRADLE_USER_HOME = "$HOME\Android\gradle-home" }
$sdk = (Select-String -Path (Join-Path $root 'local.properties') -Pattern '^sdk\.dir=(.*)$' | Select-Object -First 1).Matches.Groups[1].Value
$env:FACEPLATE_KEY_PASSWORD = Read-Secret 'Password for the key'
Push-Location $root
try {
    & "$env:JAVA_HOME\bin\keytool.exe" -list -keystore $settings.storeFile -alias $settings.keyAlias -storepass:env FACEPLATE_KEY_PASSWORD | Out-Null
    if ($LASTEXITCODE -ne 0) { Write-Host 'The password does not fit the key.'; exit 1 }
    # no daemon and no configuration cache: the password must not stay behind in either
    & .\gradlew.bat :app:bundleRelease :app:assembleRelease --no-daemon --no-configuration-cache --console=plain -q
    if ($LASTEXITCODE -ne 0) { throw 'The build failed' }
    $version = (Select-String -Path app\build.gradle.kts -Pattern 'versionName = "(.*)"').Matches.Groups[1].Value
    New-Item -ItemType Directory -Force dist | Out-Null
    Copy-Item app\build\outputs\bundle\release\app-release.aab "dist\Faceplate-$version.aab"
    Copy-Item app\build\outputs\apk\release\app-release.apk "dist\Faceplate-$version.apk"
    $signer = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory | Sort-Object { [version]($_.Name -replace '[^0-9.].*') } | Select-Object -Last 1
    & (Join-Path $signer.FullName 'apksigner.bat') verify --print-certs "dist\Faceplate-$version.apk"
    if ($LASTEXITCODE -ne 0) { throw 'The APK is not signed properly' }
    Write-Host "`nReady:`n  dist\Faceplate-$version.aab  for Google Play`n  dist\Faceplate-$version.apk  for installing without the store"
} finally {
    Remove-Item Env:FACEPLATE_KEY_PASSWORD -ErrorAction SilentlyContinue
    Pop-Location
}
