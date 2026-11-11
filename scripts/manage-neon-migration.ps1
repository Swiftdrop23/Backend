param([ValidateSet('backup','rehearse','apply','verify')][string]$Mode)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $workspace
if (-not $Mode) { throw 'Specify backup, rehearse, apply or verify.' }
$runtimeLibraryPath = & (Join-Path $PSScriptRoot 'prepare-runtime-libraries.ps1')
& java '-Dlogback.configurationFile=scripts/neon-migration-logback.xml' '-Dorg.slf4j.simpleLogger.defaultLogLevel=off' --class-path (Join-Path $runtimeLibraryPath '*') scripts/ManageNeonMigration.java $Mode
exit $LASTEXITCODE
