# Checks your stage 1 output against ../data/expected-stage1.txt (ms= is ignored).
#   .\check.ps1 my-output.txt
# Kotlin Toolchain builds and runs it from the tools module.
$ErrorActionPreference = 'Stop'
if ($args.Count -lt 1) { throw 'usage: .\check.ps1 my-output.txt' }
$out = (Resolve-Path -LiteralPath $args[0]).ProviderPath
Push-Location -LiteralPath $PSScriptRoot
try {
    & .\kotlin.bat run "--project-dir=$PSScriptRoot" -m tools --main-class=Stage1Check `
        "--working-dir=$PSScriptRoot" '--' $out ../data/expected-stage1.txt
    exit $LASTEXITCODE
} finally { Pop-Location }
