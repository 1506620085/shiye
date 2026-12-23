[CmdletBinding()]
param([string]$Jdk = $env:JAVA_HOME)
$ErrorActionPreference = 'Stop'
$OldJava = $env:JAVA_HOME
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    if ($Jdk) { $env:JAVA_HOME = $Jdk }
    Set-Location -LiteralPath 'web'
    & npm.cmd ci
    if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
    & npm.cmd run build
    if ($LASTEXITCODE -ne 0) { throw 'Web build failed' }
    Set-Location -LiteralPath '..\server'
    & .\mvnw.cmd --batch-mode clean package
    if ($LASTEXITCODE -ne 0) { throw 'Server build failed' }
} finally {
    $env:JAVA_HOME = $OldJava
    Pop-Location
}
