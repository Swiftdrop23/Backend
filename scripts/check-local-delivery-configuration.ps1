$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath ([IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..')))
$runtimeLibraryPath = & (Join-Path $PSScriptRoot 'prepare-runtime-libraries.ps1')
& java '-Dlogback.configurationFile=scripts/neon-migration-logback.xml' --class-path (Join-Path $runtimeLibraryPath '*') scripts/CheckLocalDeliveryConfiguration.java
exit $LASTEXITCODE
