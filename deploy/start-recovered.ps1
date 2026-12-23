[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$OutputDirectory,
    [ValidateRange(1024,65535)][int]$Port = 18080,
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$Java = if ($Jdk) { Join-Path $Jdk 'bin\java.exe' } else { 'java.exe' }
$Receipt = Get-Content -LiteralPath (Join-Path $OutputDirectory 'receipt.json') -Raw -Encoding UTF8 | ConvertFrom-Json
$Jar = Join-Path $OutputDirectory 'shiye.jar'
if ($Receipt.format -ne 1 -or $Receipt.bucket -cnotmatch '^shiye-restore-[a-f0-9]{32}$' -or
    $Receipt.databaseUrl -cnotmatch '^jdbc:postgresql://[^/?@]+/shiye_restore_[a-f0-9]{32}(\?sslmode=[a-z-]+)?$') {
    throw 'An isolated recovery receipt is required.'
}
if (-not $Receipt.jarSha256 -or (Get-FileHash -LiteralPath $Jar -Algorithm SHA256).Hash -ne $Receipt.jarSha256) {
    throw 'This command requires the matching archived JAR.'
}
if ($env:SHIYE_RESTORE_URL -cnotmatch '^jdbc:postgresql://[^/?@]+/' -or
    -not $env:SHIYE_RESTORE_URL -or -not $env:SHIYE_RESTORE_ENDPOINT) {
    throw 'Restore host and endpoint are required.'
}
$Target = [Uri]$env:SHIYE_RESTORE_URL.Substring(5)
$Database = [Uri]$Receipt.databaseUrl.Substring(5)
$TargetPort = if ($Target.Port -eq -1) { 5432 } else { $Target.Port }
if ($Database.Host -ne $Target.Host -or $Database.Port -ne $TargetPort -or
    $Database.Query -cne $Target.Query -or
    $Receipt.endpoint -ne $env:SHIYE_RESTORE_ENDPOINT) {
    throw 'Restore host or endpoint does not match the receipt.'
}
$Settings = @{
    SPRING_DATASOURCE_URL = $Receipt.databaseUrl
    SPRING_DATASOURCE_USERNAME = $env:SHIYE_RESTORE_USER
    SPRING_DATASOURCE_PASSWORD = $env:SHIYE_RESTORE_PASSWORD
    RUSTFS_ACCESS_KEY_ID = $env:SHIYE_RESTORE_ACCESS_KEY
    RUSTFS_SECRET_ACCESS_KEY = $env:SHIYE_RESTORE_SECRET_KEY
    RUSTFS_BUCKET = $Receipt.bucket
    RUSTFS_ENDPOINT = $Receipt.endpoint
    RUSTFS_REGION = $Receipt.region
}
$Previous = @{}
try {
    foreach ($Key in $Settings.Keys) {
        if (-not $Settings[$Key]) { throw "Missing recovery setting for $Key" }
        $Previous[$Key] = [Environment]::GetEnvironmentVariable($Key, 'Process')
        [Environment]::SetEnvironmentVariable($Key, $Settings[$Key], 'Process')
    }
    $Options = @('--server.address=127.0.0.1',"--server.port=$Port","--shiye.origins=http://127.0.0.1:$Port",
        '--spring.flyway.enabled=false','--shiye.purge-enabled=false','--shiye.backup.enabled=false',
        "--spring.datasource.url=$($Receipt.databaseUrl)","--shiye.storage.endpoint=$($Receipt.endpoint)",
        "--shiye.storage.bucket=$($Receipt.bucket)")
    & $Java -jar $Jar @Options
    if ($LASTEXITCODE -ne 0) { throw 'Recovered application exited with an error.' }
} finally {
    foreach ($Key in $Previous.Keys) {
        [Environment]::SetEnvironmentVariable($Key, $Previous[$Key], 'Process')
    }
}
