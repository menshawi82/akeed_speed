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
$index = Join-Path $workDir 'speed_pack_index.json'
$cellsDir = Join-Path $workDir 'cells'
$asset = Join-Path $root 'app/src/main/assets/speed_pack.akp'
$url = "https://github.com/$repo/releases/download/$tag/speed_pack.bin.gz"

New-Item -ItemType Directory -Force $workDir | Out-Null
if (Test-Path $cellsDir) { Remove-Item -Recurse -Force $cellsDir }
New-Item -ItemType Directory -Force $cellsDir | Out-Null

if (-not $SkipDownload -or -not (Test-Path $pbf)) {
    Write-Host 'Downloading OpenStreetMap extract (about 250 MB)...'
    curl.exe -L --fail -o $pbf 'https://download.geofabrik.de/asia/gcc-states-latest.osm.pbf'
    if ($LASTEXITCODE -ne 0) { throw 'Download failed' }
}

python -m pip install --quiet --disable-pip-version-check -r (Join-Path $root 'tools/speed_pack/requirements.txt')
if ($LASTEXITCODE -ne 0) { throw 'pip install failed' }

python (Join-Path $root 'tools/speed_pack/build_speed_pack.py') $pbf --out $pack --url $url `
    --cells-dir $cellsDir --index $index
if ($LASTEXITCODE -ne 0) { throw 'Pack build failed' }

New-Item -ItemType Directory -Force (Split-Path $asset) | Out-Null
Copy-Item $pack $asset -Force -ErrorAction Stop
Write-Host "Copied base pack into $asset (bundled in the next app build)."
Write-Host "Built region cells in $cellsDir and index at $index."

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

# Upload the base pack and every region cell before the manifests so apps never
# see a manifest pointing at a missing file. Stable cell file names are overwritten.
gh release upload $tag $pack --repo $repo --clobber
if ($LASTEXITCODE -ne 0) { throw 'Uploading the base pack failed' }
$cellFiles = @(Get-ChildItem $cellsDir -Filter '*.bin.gz' -File | ForEach-Object { $_.FullName })
for ($i = 0; $i -lt $cellFiles.Count; $i += 80) {
    $last = [Math]::Min($i + 79, $cellFiles.Count - 1)
    $batch = @($cellFiles[$i..$last])
    gh release upload $tag $batch --repo $repo --clobber
    if ($LASTEXITCODE -ne 0) { throw "Uploading region cells failed at batch starting index $i" }
}
gh release upload $tag $manifest --repo $repo --clobber
if ($LASTEXITCODE -ne 0) { throw 'Uploading the base manifest failed' }
gh release upload $tag $index --repo $repo --clobber
if ($LASTEXITCODE -ne 0) { throw 'Uploading the region pack index failed' }
Write-Host 'Published base pack, region cells, and manifests. Installed apps will pick them up on their next check or via the update button.'
