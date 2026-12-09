<#
  Pull selected text exports from a debuggable app. This is a diagnostic aid, not a backup system.
#>
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^[A-Za-z][A-Za-z0-9_.]+$')]
    [string]$PackageName,
    [Parameter(Mandatory)]
    [string]$Destination,
    [string]$Serial,
    [string]$FilePattern = '\.(json|csv)$'
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\common.ps1"

$adb = Get-AdbPath
$device = Get-AuthorizedDeviceSerial -Adb $adb -RequestedSerial $Serial
$destinationPath = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
[System.IO.Directory]::CreateDirectory($destinationPath) | Out-Null

$listing = Invoke-NativeCommand -FilePath $adb `
    -Arguments @('-s', $device, 'exec-out', 'run-as', $PackageName, 'sh', '-c', 'ls -1 files') `
    -FailureMessage 'Could not read app-private files. Confirm this is a debuggable build'

$names = @($listing | ForEach-Object { $_.Trim() } | Where-Object { $_ -match $FilePattern })
foreach ($name in $names) {
    $leaf = [System.IO.Path]::GetFileName($name)
    if ($leaf -ne $name) {
        throw "Unsafe filename returned by device: $name"
    }
    $target = Join-Path $destinationPath $leaf
    $partial = "$target.part"
    # Byte-exact: adb writes straight to the file, so nothing goes through the text pipeline.
    $process = Start-Process -FilePath $adb -NoNewWindow -Wait -PassThru `
        -ArgumentList @('-s', $device, 'exec-out', 'run-as', $PackageName, 'cat', "files/$leaf") `
        -RedirectStandardOutput $partial
    if ($process.ExitCode -ne 0) {
        Remove-Item -LiteralPath $partial -Force -ErrorAction SilentlyContinue
        throw "Failed to pull files/$leaf"
    }
    Move-Item -LiteralPath $partial -Destination $target -Force
    Write-Host "Pulled $leaf -> $target" -ForegroundColor Green
}
