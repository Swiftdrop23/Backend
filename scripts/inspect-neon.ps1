$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $workspace
$driverRoot = Join-Path $env:USERPROFILE '.m2/repository/org/postgresql/postgresql'
$driver = Get-ChildItem -LiteralPath $driverRoot -Recurse -Filter 'postgresql-*.jar' |
    Where-Object { $_.Name -notmatch '(sources|javadoc)' } |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $driver) { throw 'The PostgreSQL JDBC driver must already be present in the local Maven cache.' }
# Java source launcher: no Spring startup, Maven, migrations, or secret arguments.
& java --class-path $driver.FullName (Join-Path $PSScriptRoot 'InspectNeon.java')
exit $LASTEXITCODE
