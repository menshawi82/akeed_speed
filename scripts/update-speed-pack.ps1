param(
    [switch]$SkipDownload,
    [switch]$DryRun
)

# Native tools (pip, python, curl, gh) report progress on stderr; failures are caught via $LASTEXITCODE.
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$repo = 'menshawi82/akeed_speed'
$tag = 'speed-pack'
$workDir = Join-Path $root 'build/osm'
$pbf = Join-Path $workDir 'gcc-states-latest.osm.pbf'
$pack = Join-Path $workDir 'speed_pack.bin.gz'
$manifest = Join-Path $workDir 'speed_pack.json'
$asset = Join-Path $root 'app/src/main/assets/speed_pack.akp'
$url = "https://github.com/$repo/releases/download/$tag/speed_pack.bin.gz"

New-Item -ItemType Directory -Force $workDir | Out-Null

if (-not $SkipDownload -or -not (Test-Path $pbf)) {
    Write-Host 'Downloading OpenStreetMap extract (about 250 MB)...'
    curl.exe -L --fail -o $pbf 'https://download.geofabrik.de/asia/gcc-states-latest.osm.pbf'
    if ($LASTEXITCODE -ne 0) { throw 'Download failed' }
}

python -m pip install --quiet --disable-pip-version-check -r (Join-Path $root 'tools/speed_pack/requirements.txt')
if ($LASTEXITCODE -ne 0) { throw 'pip install failed' }

python (Join-Path $root 'tools/speed_pack/build_speed_pack.py') $pbf --out $pack --url $url
if ($LASTEXITCODE -ne 0) { throw 'Pack build failed' }

New-Item -ItemType Directory -Force (Split-Path $asset) | Out-Null
Copy-Item $pack $asset -Force -ErrorAction Stop
Write-Host "Copied pack into $asset (bundled in the next app build)."

if ($DryRun) {
    Write-Host 'Dry run: nothing was published.'
    return
}

gh release view $tag --repo $repo *> $null
$exists = $LASTEXITCODE -eq 0
if (-not $exists) {
    gh release create $tag --repo $repo --title 'Speed limit data' --prerelease --latest=false `
        --notes 'Offline speed limits for Saudi Arabia. Data (c) OpenStreetMap contributors, ODbL.'
    if ($LASTEXITCODE -ne 0) { throw 'gh release create failed' }
}

# Upload the pack before the manifest so apps never see a manifest pointing at a missing file.
gh release upload $tag $pack --repo $repo --clobber
if ($LASTEXITCODE -ne 0) { throw 'Uploading the pack failed' }
gh release upload $tag $manifest --repo $repo --clobber
if ($LASTEXITCODE -ne 0) { throw 'Uploading the manifest failed' }
Write-Host 'Published. Installed apps will pick it up on their next weekly check or via the update button.'
