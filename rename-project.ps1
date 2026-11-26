param([Parameter(Mandatory = $true)][string]$Name)
# Renames the placeholder "Idle RPG" everywhere (text files only).  Usage:  .\rename-project.ps1 -Name "My Game"
$old = "Idle RPG"
$oldId = "idlerpg"
$newId = ($Name.ToLower() -replace '[^a-z0-9]', '')
if (-not $newId) { Write-Error "Name must contain letters or digits"; exit 1 }
$skip = @('.git', 'target', 'out', 'cache', 'lib')
$ext = @('.kt', '.java', '.json', '.conf', '.md', '.bat', '.sql', '.xml', '.yml', '.txt', '.sh', '.ps1', '.properties', '.proto')
Get-ChildItem -Path $PSScriptRoot -Recurse -File | Where-Object {
    $p = $_.FullName.Substring($PSScriptRoot.Length)
    $ext -contains $_.Extension.ToLower() -and -not ($skip | Where-Object { $p -match "[\\/]$_[\\/]" }) -and $_.Name -ne 'rename-project.ps1' -and $_.Name -notin @('LICENSE', 'License')
} | ForEach-Object {
    $t = [IO.File]::ReadAllText($_.FullName)
    $n = $t.Replace($old, $Name).Replace($oldId, $newId)
    if ($n -ne $t) { [IO.File]::WriteAllText($_.FullName, $n) }
}
Write-Host "Renamed to '$Name' (id '$newId'). Delete Client\out and rebuild the server (Server\server.jar) to apply."
