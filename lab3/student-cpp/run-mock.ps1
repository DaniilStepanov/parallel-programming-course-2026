# Airline mock (C++) on 127.0.0.1:7700. Leave it running in a separate terminal.
#   .\run-mock.ps1 [--port 7700] [--airlines ../data/airlines.conf]
# Builds out/mock.exe on first use (requirements: see build-tools.ps1).
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
$appArgs = @(Join-ListArgs $args)
Push-Location -LiteralPath $PSScriptRoot
try {
    Build-Tool mock -IfStale
    & .\out\mock.exe --schedule ../data/schedule.bin --airlines ../data/airlines.conf @appArgs
    exit $LASTEXITCODE
} finally { Pop-Location }
