[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('init','list','pin','unpin','verify','restore','rollback')][string]$Action,
    [string]$Directory = $env:SHIYE_BACKUP_DIR,
    [guid]$Batch = [guid]::Empty,
    [string]$OutputDirectory,
    [string]$Jar = (Join-Path $PSScriptRoot '..\server\target\shiye-0.1.0-SNAPSHOT.jar'),
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
if (-not $Directory -or -not [IO.Path]::IsPathRooted($Directory)) {
    throw 'Supply an absolute path to a dedicated archive directory.'
}
$Java = if ($Jdk) { Join-Path $Jdk 'bin\java.exe' } else { 'java.exe' }
$Arguments = @()
if ([Console]::OutputEncoding.CodePage -eq 65001) {
    $Arguments += @('-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8')
}
$Arguments += @('-jar', (Resolve-Path -LiteralPath $Jar).Path, '--shiye-recovery', $Action.ToLowerInvariant(), $Directory)
if ($Action -notin @('init','list')) {
    if ($Batch -eq [guid]::Empty) { throw 'Supply -Batch with the archive UUID.' }
    $Arguments += $Batch.ToString()
}
if ($Action -in @('restore','rollback')) {
    if (-not $OutputDirectory -or -not [IO.Path]::IsPathRooted($OutputDirectory)) {
        throw 'Supply a new absolute -OutputDirectory for the recovery receipt.'
    }
    $Arguments += $OutputDirectory
}
& $Java @Arguments
if ($LASTEXITCODE -ne 0) { throw 'Archive operation failed. Keep any partial recovery isolated.' }
