param(
    [Parameter(Mandatory = $true)]
    [string]$ProjectUrl,
    [string]$ApkPath = (Join-Path $PSScriptRoot 'app\build\outputs\apk\release\app-release.apk'),
    [string]$Notes = ''
)

$ErrorActionPreference = 'Stop'
$ProjectUri = [Uri]$ProjectUrl.TrimEnd('/')
if ($ProjectUri.Scheme -ne 'https' -or !$ProjectUri.Host.EndsWith('.supabase.co') -or $ProjectUri.AbsolutePath -ne '/') {
    throw 'ProjectUrl must look like https://PROJECT_REF.supabase.co'
}

$BuildFile = Join-Path $PSScriptRoot 'app\build.gradle.kts'
$BuildText = Get-Content -LiteralPath $BuildFile -Raw
$CodeMatch = [Regex]::Match($BuildText, 'versionCode\s*=\s*(\d+)')
$NameMatch = [Regex]::Match($BuildText, 'versionName\s*=\s*"([^"]+)"')
if (!$CodeMatch.Success -or !$NameMatch.Success) { throw 'Could not read APK version from app/build.gradle.kts.' }
$VersionCode = [Int64]$CodeMatch.Groups[1].Value
$VersionName = $NameMatch.Groups[1].Value

$ApkPath = (Resolve-Path -LiteralPath $ApkPath).Path
$ApkInfo = Get-Item -LiteralPath $ApkPath
if ($ApkInfo.Length -gt 49MB) { throw 'APK exceeds 49 MB, which is above the supported Supabase Free upload size.' }
$Hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $ApkPath).Hash.ToLowerInvariant()

$OutputDirectory = Join-Path $PSScriptRoot 'supabase-upload'
if (!(Test-Path -LiteralPath $OutputDirectory)) { New-Item -ItemType Directory -Path $OutputDirectory | Out-Null }
if ((Resolve-Path -LiteralPath $OutputDirectory).Path -ne $OutputDirectory) { throw 'Unexpected upload output path.' }

$ApkName = "TGWSProxy-Android-$VersionCode.apk"
$OutputApk = Join-Path $OutputDirectory $ApkName
Copy-Item -LiteralPath $ApkPath -Destination $OutputApk -Force
$StorageBase = "$($ProjectUri.AbsoluteUri.TrimEnd('/'))/storage/v1/object/public/tgwsp-apk-releases-z3rxvv"
$Manifest = [ordered]@{
    packageName = 'org.flowseal.tgwsproxy'
    versionCode = $VersionCode
    versionName = $VersionName
    apkUrl = "$StorageBase/$ApkName"
    sha256 = $Hash
    notes = $Notes
}
$ManifestPath = Join-Path $OutputDirectory 'latest.json'
$ManifestJson = $Manifest | ConvertTo-Json -Depth 4
[System.IO.File]::WriteAllText($ManifestPath, $ManifestJson, [System.Text.UTF8Encoding]::new($false))

Write-Host "Prepared files in: $OutputDirectory"
Write-Host "Upload bucket: tgwsp-apk-releases-z3rxvv (public read)"
Write-Host "Upload APK first: $ApkName"
Write-Host 'Then upload latest.json and replace the previous manifest.'
Write-Host "Manifest URL to paste into TGWSP: $StorageBase/latest.json"
Write-Host "APK SHA-256: $Hash"
