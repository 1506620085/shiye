[CmdletBinding()]
param(
    [string]$Destination = (Join-Path $PSScriptRoot 'backups'),
    [string]$Database = 'shiye',
    [string]$DatabaseHost = '127.0.0.1',
    [int]$Port = 5433,
    [string]$User = $env:POSTGRES_USER
)
$ErrorActionPreference = 'Stop'
if (-not $User) { throw 'Specify -User or set POSTGRES_USER. Use pgpass for the password.' }
$Directory = New-Item -ItemType Directory -Force -Path $Destination
$Name = 'shiye-' + [DateTime]::UtcNow.ToString('yyyyMMdd-HHmmss-fffffff') + '.dump'
$Path = Join-Path $Directory.FullName $Name
& pg_dump --no-password --format=custom --host=$DatabaseHost --port=$Port --username=$User --dbname=$Database --file="$Path.partial"
if ($LASTEXITCODE -ne 0) { throw 'pg_dump failed. A partial archive is not a backup.' }
Rename-Item -LiteralPath "$Path.partial" -NewName $Name
Write-Output $Path
