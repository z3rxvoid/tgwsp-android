$ErrorActionPreference = 'Stop'

$signingDirectory = Join-Path $PSScriptRoot 'signing'
$encryptedPasswordFile = Join-Path $signingDirectory 'release-password.dpapi'
$keystoreFile = Join-Path $signingDirectory 'TGWSP-release.p12'
if (!(Test-Path -LiteralPath $encryptedPasswordFile) -or !(Test-Path -LiteralPath $keystoreFile)) {
    throw 'Release signing files are missing. Restore the keystore and the current Windows-user DPAPI password file.'
}

Add-Type -AssemblyName System.Security
$encryptedPassword = [System.IO.File]::ReadAllBytes($encryptedPasswordFile)
$passwordBytes = [System.Security.Cryptography.ProtectedData]::Unprotect(
    $encryptedPassword,
    $null,
    [System.Security.Cryptography.DataProtectionScope]::CurrentUser
)
$password = [System.Text.Encoding]::UTF8.GetString($passwordBytes)

try {
    $env:TGWSP_RELEASE_STORE_FILE = $keystoreFile
    $env:TGWSP_RELEASE_STORE_PASSWORD = $password
    $env:TGWSP_RELEASE_KEY_PASSWORD = $password
    $env:TGWSP_RELEASE_KEY_ALIAS = 'tgwsp'
    & (Join-Path $PSScriptRoot 'gradlew.bat') --no-daemon assembleRelease
    if ($LASTEXITCODE -ne 0) { throw "Release APK build failed with exit code $LASTEXITCODE." }
}
finally {
    Remove-Item Env:TGWSP_RELEASE_STORE_FILE -ErrorAction SilentlyContinue
    Remove-Item Env:TGWSP_RELEASE_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:TGWSP_RELEASE_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:TGWSP_RELEASE_KEY_ALIAS -ErrorAction SilentlyContinue
    [Array]::Clear($passwordBytes, 0, $passwordBytes.Length)
    $password = $null
}
