[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('server','web','demo')][string]$Part,
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
$OldJava = $env:JAVA_HOME
Push-Location $Root
try {
    switch ($Part) {
        server {
            if ($Jdk) { $env:JAVA_HOME = $Jdk }
            Set-Location -LiteralPath 'server'
            & .\mvnw.cmd '-Dspring-boot.run.profiles=local' spring-boot:run
        }
        web {
            Set-Location -LiteralPath 'web'
            & npm.cmd ci
            if ($LASTEXITCODE -ne 0) { throw 'npm ci failed' }
            & npm.cmd run dev
        }
        demo { & node .\deploy\seed-demo.mjs }
    }
    if ($LASTEXITCODE -ne 0) { throw "Failed to run $Part" }
} finally {
    $env:JAVA_HOME = $OldJava
    Pop-Location
}
