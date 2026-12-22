# Stage 2 harness. The mock must be running (.\run-mock.ps1).
#   .\run.ps1 --impl student --rate 200
#   .\run.ps1 --impl student --sweep 50,100,200,500,1000 --seconds 10
# Another binary (e.g. with your extra files linked in): $env:BIN = 'path'; .\run.ps1 ...
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
$appArgs = @(Join-ListArgs $args)
$bin = if ($env:BIN) { $env:BIN } else { '.\out\harness.exe' }
Push-Location -LiteralPath $PSScriptRoot
try {
    & $bin --data ../data @appArgs
    exit $LASTEXITCODE
} finally { Pop-Location }
