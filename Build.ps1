# Builds the game from source: Server\server.jar and Client\client.jar.  (Needs a JDK 17+ and internet for the first Maven download.)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

Write-Host "Building the server ..."
Push-Location Server
& .\mvnw.cmd -q clean
if ($LASTEXITCODE -ne 0) { throw "server clean failed" }
& .\mvnw.cmd -q -DskipTests package
if ($LASTEXITCODE -ne 0) { throw "server build failed" }
Copy-Item target\server-1.0.0-jar-with-dependencies.jar server.jar -Force
Pop-Location

Write-Host "Building the client ..."
Push-Location Client
if (Test-Path out) { Remove-Item out -Recurse -Force }
New-Item -ItemType Directory out\ann, out\sign, out\client | Out-Null
$lib = (Get-ChildItem lib\*.jar | ForEach-Object { $_.FullName }) -join ';'
function Write-Args($dir, $file) {
    Get-ChildItem $dir -Recurse -Filter *.java | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' } | Set-Content $file -Encoding ascii
}
Write-Args deob-annotations out\ann.txt
Write-Args signlink\src\main\java out\sign.txt
Write-Args client\src\main\java out\client.txt
javac -nowarn -encoding UTF-8 --release 8 -d out\ann "@out\ann.txt"
if ($LASTEXITCODE -ne 0) { throw "client build failed (annotations)" }
javac -nowarn -encoding UTF-8 --release 8 -cp "out\ann;$lib" -d out\sign "@out\sign.txt"
if ($LASTEXITCODE -ne 0) { throw "client build failed (signlink)" }
javac -nowarn -encoding UTF-8 --release 8 -cp "out\ann;out\sign;$lib" -d out\client "@out\client.txt"
if ($LASTEXITCODE -ne 0) { throw "client build failed" }
Copy-Item client\src\main\resources\* out\client -Recurse -Force
if (Test-Path client.jar) { Remove-Item client.jar }
jar cf client.jar -C out\ann . -C out\sign . -C out\client .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }
Pop-Location
Write-Host "Done."
