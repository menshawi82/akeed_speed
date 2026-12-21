param(
    [Parameter(Mandatory = $true)]
    [string]$Notes,
    [switch]$SkipBuild,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$repo = 'menshawi82/akeed_speed'
$gradleFile = Join-Path $root 'app/build.gradle.kts'
$gradleText = Get-Content $gradleFile -Raw -Encoding UTF8
$versionCode = [int]([regex]::Match($gradleText, 'versionCode\s*=\s*(\d+)').Groups[1].Value)
$versionName = [regex]::Match($gradleText, 'versionName\s*=\s*"([^"]+)"').Groups[1].Value
if ($versionCode -le 0 -or [string]::IsNullOrWhiteSpace($versionName)) {
    throw 'Could not read versionCode/versionName from app/build.gradle.kts'
}
$tag = "v$versionName"

if (-not (Test-Path (Join-Path $root 'keystore/keystore.properties'))) {
    throw 'Release keystore is missing: updates must be signed with keystore/akeed-speed-release.jks'
}

$speedPackAsset = Join-Path $root 'app/src/main/assets/speed_pack.akp'
if (-not (Test-Path $speedPackAsset)) {
    Write-Host 'Speed pack asset missing: fetching the published one...'
    New-Item -ItemType Directory -Force (Split-Path $speedPackAsset) | Out-Null
    gh release download speed-pack --repo $repo --pattern 'speed_pack.bin.gz' --output $speedPackAsset --clobber
    if ($LASTEXITCODE -ne 0) { throw 'Could not fetch the speed pack. Run scripts/update-speed-pack.ps1 first.' }
}

if (-not $SkipBuild) {
    & (Join-Path $root 'gradlew.bat') ':app:testDebugUnitTest' ':app:assembleRelease' '--console=plain'
    if ($LASTEXITCODE -ne 0) { throw 'Gradle build failed' }
}

$builtApk = Join-Path $root 'app/build/outputs/apk/release/app-release.apk'
if (-not (Test-Path $builtApk)) { throw "Release APK not found: $builtApk" }

$deliveryApk = Join-Path $root 'AkeedSpeed.apk'
Copy-Item $builtApk $deliveryApk -Force
$sha256 = (Get-FileHash $deliveryApk -Algorithm SHA256).Hash.ToLowerInvariant()

$manifest = [ordered]@{
    versionCode = $versionCode
    versionName = $versionName
    apkUrl      = "https://github.com/$repo/releases/download/$tag/AkeedSpeed.apk"
    sha256      = $sha256
    notes       = $Notes
}
$manifestPath = Join-Path $root 'app/build/outputs/apk/release/version.json'
$json = $manifest | ConvertTo-Json
[System.IO.File]::WriteAllText($manifestPath, $json, (New-Object System.Text.UTF8Encoding $false))

Write-Host "Version : $versionName ($versionCode)"
Write-Host "Tag     : $tag"
Write-Host "SHA-256 : $sha256"
Write-Host "Manifest: $manifestPath"

if ($DryRun) {
    Write-Host 'Dry run: nothing was published.'
    return
}

$ErrorActionPreference = 'Continue'
gh release view $tag --repo $repo *> $null
$exists = $LASTEXITCODE -eq 0
$ErrorActionPreference = 'Stop'
if ($exists) { throw "Release $tag already exists. Bump versionCode and versionName first." }

gh release create $tag $deliveryApk $manifestPath --repo $repo --title "Akeed Speed $versionName" --notes $Notes --latest
if ($LASTEXITCODE -ne 0) { throw 'gh release create failed' }
Write-Host "Published $tag. Installed apps will see it on their next update check."
