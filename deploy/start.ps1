[CmdletBinding()]
param(
    [string]$Jar = (Join-Path $PSScriptRoot '..\server\target\shiye-0.1.0-SNAPSHOT.jar'),
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$Java = if ($Jdk) { Join-Path $Jdk 'bin\java.exe' } else { 'java.exe' }
# A packaged deployment receives its configuration from the parent process.
$archive = (Resolve-Path -LiteralPath $Jar).Path
& $Java "-Dshiye.backup.jar=$archive" -jar $archive
if ($LASTEXITCODE -ne 0) { throw 'Shiye exited with an error' }
