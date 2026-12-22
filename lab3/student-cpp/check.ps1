# Checks your stage 1 output against ../data/expected-stage1.txt (ms= is ignored).
#   .\check.ps1 my-output.txt
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
if ($args.Count -lt 1) { throw 'usage: .\check.ps1 my-output.txt' }
$out = (Resolve-Path -LiteralPath $args[0]).ProviderPath
Push-Location -LiteralPath $PSScriptRoot
try {
    Build-Tool stage1_check -IfStale
    & .\out\stage1_check.exe $out ../data/expected-stage1.txt
    exit $LASTEXITCODE
} finally { Pop-Location }
