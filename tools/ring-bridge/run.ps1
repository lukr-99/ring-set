# Runs the ring bridge with its own venv (created on first use). All args go to bridge.py.
# Examples:
#   .\run.ps1 --fake                  # simulated ring, no Bluetooth needed
#   .\run.ps1 --name R04_EBDF         # the new ring, found by name
#   .\run.ps1 --address 3D:DA:3F:AC:1D:CF -v   # the old ring, log every packet
#   .\run.ps1 --test                  # run the bridge self-test (fake mode, no Bluetooth)
# Then start the app in the emulator with the bridge link, see docs/ring-bridge.md.
# Native tools (pip) write notices to stderr; judge them by exit code only (see CodePrint pitfalls).
$ErrorActionPreference = 'Continue'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$venv = Join-Path $here '.venv'
$py = Join-Path $venv 'Scripts\python.exe'

if (-not (Test-Path $py)) {
    Write-Host 'Creating the bridge venv (first run only)...'
    python -m venv $venv
    if ($LASTEXITCODE -ne 0) { Write-Error 'Could not create the venv. Is Python 3.10+ on PATH?'; exit 1 }
    & $py -m pip install --quiet --disable-pip-version-check -r (Join-Path $here 'requirements.txt') 2>$null
    if ($LASTEXITCODE -ne 0) {
        Remove-Item -Recurse -Force $venv
        Write-Error 'pip install failed; run again to retry.'
        exit 1
    }
}

if ($args.Count -gt 0 -and $args[0] -eq '--test') {
    Push-Location $here
    try { & $py -m unittest -v test_bridge } finally { Pop-Location }
    exit $LASTEXITCODE
}

& $py (Join-Path $here 'bridge.py') @args
exit $LASTEXITCODE
