param(
    [Parameter(Mandatory = $true)][ValidateSet('info', 'migrate')][string]$Mode,
    [string]$ExpectedCurrent,
    [string]$Target
)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $workspace

$javaArgs = @($Mode)
if ($Mode -eq 'migrate') {
    if (-not $ExpectedCurrent -or -not $Target) { throw 'Usage: migrate <expectedCurrentVersion> <targetVersion>   e.g. migrate 6 7' }
    $javaArgs += @($ExpectedCurrent, $Target)
}

$runtimeLibraryPath = & (Join-Path $PSScriptRoot 'prepare-runtime-libraries.ps1')
& java '-Dlogback.configurationFile=scripts/neon-migration-logback.xml' '-Dorg.slf4j.simpleLogger.defaultLogLevel=off' --class-path (Join-Path $runtimeLibraryPath '*') scripts/ApplyPendingMigrations.java @javaArgs
exit $LASTEXITCODE
