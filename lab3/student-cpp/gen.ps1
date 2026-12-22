# Generates ../data/schedule.bin (and queries.txt, airlines.conf) from the seed, then prints its sha256.
#   .\gen.ps1 [--seed 2026]
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
$appArgs = @(Join-ListArgs $args)
Push-Location -LiteralPath $PSScriptRoot
try {
    Build-Tool gen -IfStale
    & .\out\gen.exe --seed 2026 --out ../data @appArgs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $hash = (Get-FileHash -LiteralPath ../data/schedule.bin -Algorithm SHA256).Hash.ToLower()
    "$hash  ../data/schedule.bin"
} finally { Pop-Location }
