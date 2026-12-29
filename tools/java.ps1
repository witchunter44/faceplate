# Shared by make-keystore.ps1 and release.ps1
function Find-Java {
    $places = @($env:JAVA_HOME) + @(Get-ChildItem (Join-Path $HOME 'Android\jdk') -Directory -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }) + @("$env:ProgramFiles\Android\Android Studio\jbr")
    foreach ($p in $places) { if ($p -and (Test-Path (Join-Path $p 'bin\keytool.exe'))) { return $p } }
    throw 'No JDK was found. Install JDK 21 and set JAVA_HOME.'
}

function Read-Secret([string]$Prompt) {
    $secure = Read-Host $Prompt -AsSecureString
    $p = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($p) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($p) }
}
