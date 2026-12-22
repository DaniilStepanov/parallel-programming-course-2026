# Generates ../data/schedule.bin (and queries.txt, airlines.conf) from the seed, then prints its sha256.
#   .\gen.ps1 [--seed 2026]
# Kotlin Toolchain builds and runs it from the tools module.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
$appArgs = @(Join-ListArgs $args)
Push-Location -LiteralPath $PSScriptRoot
try {
    & .\kotlin.bat run "--project-dir=$PSScriptRoot" -m tools --main-class=Gen `
        "--working-dir=$PSScriptRoot" '--' --seed 2026 --out ../data @appArgs
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
    $hash = (Get-FileHash -LiteralPath ../data/schedule.bin -Algorithm SHA256).Hash.ToLower()
    "$hash  ../data/schedule.bin"
} finally { Pop-Location }
