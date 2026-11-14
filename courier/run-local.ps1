param(
    [ValidatePattern('^[a-zA-Z0-9.-]+$')][string]$DatabaseHost = 'ep-long-credit-az2xpygp-pooler.c-3.ap-southeast-1.aws.neon.tech',
    [ValidatePattern('^[a-zA-Z0-9_]+$')][string]$DatabaseName = 'neondb',
    [string]$DatabaseUser = 'neondb_owner',
    [switch]$LocalDevelopmentAccess
)
$ErrorActionPreference = 'Stop'
$previousUrl = $env:COURIER_DATABASE_URL
$previousUser = $env:COURIER_DATABASE_USER
$previousPassword = $env:COURIER_DATABASE_PASSWORD
$secret = Read-Host 'Neon database password' -AsSecureString
$pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try {
    $env:COURIER_DATABASE_URL = "jdbc:postgresql://${DatabaseHost}:5432/${DatabaseName}?sslmode=require&connectTimeout=30&sslResponseTimeout=30000&socketTimeout=60&tcpKeepAlive=true"
    $env:COURIER_DATABASE_USER = $DatabaseUser
    $env:COURIER_DATABASE_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    Push-Location (Split-Path $PSScriptRoot -Parent)
    try {
        $courierProfiles = if ($LocalDevelopmentAccess) { 'courier,courier-local' } else { 'courier' }
        if ($LocalDevelopmentAccess) { Write-Host 'Local development courier: member7-local. Live database, loopback access only. Team login is not active.' }
        & .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=$courierProfiles" '-Dspring-boot.run.arguments=--debug=false --logging.level.root=INFO --logging.file.name=target/courier-runtime.log'
    }
    finally { Pop-Location }
} finally {
    $env:COURIER_DATABASE_URL = $previousUrl
    $env:COURIER_DATABASE_USER = $previousUser
    $env:COURIER_DATABASE_PASSWORD = $previousPassword
    [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    $secret.Dispose()
}
