# Builds the game and packs everything into dist\IdleScape.zip: extract it anywhere and double-click
# "Launch Idle Scape.bat". It contains its own Java, so nothing else has to be installed or downloaded.
#
#   .\Make-Shareable-Zip.ps1              includes the game files in Server\data\cache if you have them
#   .\Make-Shareable-Zip.ps1 -NoCache     leaves the game files out (friends must add their own)
param([switch]$NoCache)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

& "$PSScriptRoot\Build.ps1"

$dist = Join-Path $PSScriptRoot 'dist\IdleScape'
if (Test-Path $dist) { Remove-Item $dist -Recurse -Force }
New-Item -ItemType Directory $dist | Out-Null

# --- a private, trimmed Java runtime (so friends do not need Java) ---
$javaExe = (Get-Command java).Source
$jdk = Split-Path (Split-Path $javaExe)
$jlink = Join-Path $jdk 'bin\jlink.exe'
if (-not (Test-Path $jlink)) { throw "jlink not found in $jdk - install a full JDK 17 or 21 to build the package." }
Write-Host "Creating the bundled Java runtime ..."
& $jlink --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.charsets,jdk.zipfs --strip-debug --no-header-files --no-man-pages --compress=2 --output (Join-Path $dist 'jre')
if ($LASTEXITCODE -ne 0) { throw "jlink failed" }

# --- server ---
Write-Host "Copying the server ..."
$srv = Join-Path $dist 'Server'
New-Item -ItemType Directory $srv | Out-Null
Copy-Item Server\server.jar $srv
Copy-Item Server\worldprops (Join-Path $srv 'worldprops') -Recurse
$data = Join-Path $srv 'data'
New-Item -ItemType Directory $data | Out-Null
foreach ($d in 'configs', 'botdata') { Copy-Item "Server\data\$d" (Join-Path $data $d) -Recurse }
foreach ($d in 'players', 'logs', 'idlebots', 'playerstats', 'serverstore', 'eco', 'cache') { New-Item -ItemType Directory (Join-Path $data $d) | Out-Null }
Get-ChildItem Server\data -File | Copy-Item -Destination $data

$cacheNote = 'NOT included'
if (-not $NoCache -and (Test-Path 'Server\data\cache\main_file_cache.dat2')) {
    Write-Host "Copying the game files (cache) ..."
    Copy-Item 'Server\data\cache\*' (Join-Path $data 'cache') -Recurse -Force
    $cacheNote = 'included'
}

# --- client ---
Write-Host "Copying the client ..."
$cli = Join-Path $dist 'Client'
New-Item -ItemType Directory $cli, (Join-Path $cli 'client') | Out-Null
Copy-Item Client\client.jar $cli
Copy-Item Client\lib (Join-Path $cli 'lib') -Recurse
Copy-Item Client\client\config.json (Join-Path $cli 'client')

# --- launcher + readme ---
Copy-Item 'Launch Idle Scape.bat' $dist
Copy-Item LICENSE $dist
Copy-Item NOTICE.md $dist
Copy-Item 'PLAYER-README.txt' (Join-Path $dist 'README.txt')

$zip = Join-Path $PSScriptRoot 'dist\IdleScape.zip'
if (Test-Path $zip) { Remove-Item $zip -Force }
Write-Host "Zipping ..."
Compress-Archive -Path $dist -DestinationPath $zip -CompressionLevel Optimal
$mb = [math]::Round((Get-Item $zip).Length / 1MB)
Write-Host ""
Write-Host "Done: $zip  ($mb MB)   game files (cache): $cacheNote"
if ($cacheNote -eq 'included') {
    Write-Host "NOTE: the game files come from a game owned by Jagex Ltd. Sharing them is your decision and your risk."
}
