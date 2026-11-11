param([switch]$Online)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $workspace
$cluster = Join-Path $workspace 'target/delivery-postgres'
$marker = Join-Path $cluster '.swiftdrop-test-cluster'
$pgBin = 'C:/Program Files/PostgreSQL/18/bin'
if (-not (Test-Path -LiteralPath (Join-Path $pgBin 'initdb.exe'))) { throw 'Local PostgreSQL 18 binaries are required.' }
if (-not (Test-Path -LiteralPath $cluster)) {
    & (Join-Path $pgBin 'initdb.exe') -D $cluster -U swiftdrop_test --auth-local=trust --auth-host=trust --encoding=UTF8 --locale=C
    if ($LASTEXITCODE -ne 0) { throw 'Isolated cluster initialization failed.' }
    [IO.File]::WriteAllText($marker, 'SwiftDrop disposable delivery test cluster; loopback port 55439 only.')
}
if (-not (Test-Path -LiteralPath $marker)) { throw 'Refusing to use a cluster without the test ownership marker.' }
& (Join-Path $pgBin 'pg_ctl.exe') -D $cluster status *> $null
if ($LASTEXITCODE -eq 0) { throw 'Test cluster is already running; refusing to adopt a running database process.' }
$started = $false
try {
    & (Join-Path $pgBin 'pg_ctl.exe') -D $cluster -l (Join-Path $workspace 'target/delivery-postgres.log') -o '-p 55439 -h 127.0.0.1' -w start
    if ($LASTEXITCODE -ne 0) { throw 'Cannot start isolated PostgreSQL on loopback port 55439.' }
    $started = $true
    # Only this disposable test database is recreated. Never repair history to hide
    # an edited, not-yet-shared migration; a fresh run must execute the real chain.
    $actualDataDirectory = & (Join-Path $pgBin 'psql.exe') -h 127.0.0.1 -p 55439 -U swiftdrop_test -d postgres -At -c 'SHOW data_directory'
    if ($LASTEXITCODE -ne 0 -or [IO.Path]::GetFullPath([string]$actualDataDirectory).TrimEnd([char[]]@('\','/')) -ine [IO.Path]::GetFullPath($cluster).TrimEnd([char[]]@('\','/'))) {
        throw 'Refusing to reset a database outside the marked test cluster.'
    }
    & (Join-Path $pgBin 'dropdb.exe') -h 127.0.0.1 -p 55439 -U swiftdrop_test --if-exists swiftdrop_member2_test
    if ($LASTEXITCODE -ne 0) { throw 'Cannot reset the disposable test database.' }
    & (Join-Path $pgBin 'createdb.exe') -h 127.0.0.1 -p 55439 -U swiftdrop_test swiftdrop_member2_test
    if ($LASTEXITCODE -ne 0) { throw 'Cannot create isolated test database.' }
    $mavenArgs = @('-B', '-ntp', '-Dswiftdrop.test.postgres=true', '-Dtest=swiftdrop.backend.pricing.*Tests,swiftdrop.backend.deliveryrequest.*Tests,ParcelServiceConfirmedCreationTests', 'test')
    if (-not $Online) { $mavenArgs = @('-o') + $mavenArgs }
    & .\mvnw.cmd @mavenArgs 2>&1 | ForEach-Object { ([string]$_) -replace '(?i)(https?|file|jdbc):\S+', '[URL withheld]' } |
        Tee-Object -FilePath (Join-Path $workspace 'target/delivery-test.log') |
        Where-Object { $_ -match '^\[INFO\] (Tests run:|BUILD |Total time:|Results:|Running )|^\[ERROR\] Tests run:' }
    $testExit = $LASTEXITCODE
} finally {
    if ($started) {
        & (Join-Path $pgBin 'pg_ctl.exe') -D $cluster -m fast -w stop
        if ($LASTEXITCODE -ne 0) { Write-Warning 'The isolated test cluster could not be stopped automatically.' }
    }
}
exit $testExit
