# Extract installed application dependencies only; never starts Spring or connects to a database.
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$applicationJar = Join-Path $workspace 'target/backend-0.0.1-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $applicationJar)) {
    throw 'Build the backend first with .\mvnw.cmd -DskipTests package.'
}
$jarHash = (Get-FileHash -LiteralPath $applicationJar -Algorithm SHA256).Hash
$libraryDirectory = Join-Path $workspace (Join-Path 'target/delivery-tools' $jarHash)
$marker = Join-Path $libraryDirectory '.ready'
if (-not (Test-Path -LiteralPath $marker)) {
    New-Item -ItemType Directory -Path $libraryDirectory -Force | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($applicationJar)
    try {
        $libraryCount = 0
        foreach ($entry in $archive.Entries) {
            if (-not $entry.FullName.StartsWith('BOOT-INF/lib/') -or -not $entry.FullName.EndsWith('.jar')) { continue }
            $fileName = [IO.Path]::GetFileName($entry.FullName)
            if ($fileName -notmatch '^[A-Za-z0-9._-]+\.jar$') { throw 'Unexpected runtime dependency filename.' }
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $libraryDirectory $fileName), $true)
            $libraryCount++
        }
        if ($libraryCount -eq 0) { throw 'Build the executable Spring Boot JAR before running the operator tools.' }
        [IO.File]::WriteAllText($marker, $jarHash)
    } finally {
        $archive.Dispose()
    }
}
$libraryDirectory
