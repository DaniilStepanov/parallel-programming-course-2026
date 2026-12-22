# Stage 2 harness. The mock must be running (.\run-mock.ps1). Rebuilds your code first if it changed.
#   .\run.ps1 --impl lab3.StudentAggregator --rate 200
#   .\run.ps1 --impl lab3.StudentAggregator --sweep 50,100,200,500,1000 --seconds 10
# Unlike run.sh, there is no CP variable: put extra code in src/ or add a dependency to module.yaml.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
if ($env:CP) { throw 'CP is not supported with Kotlin Toolchain: put the code in src/ or add a dependency to module.yaml' }
$appArgs = @(Join-ListArgs $args)
Push-Location -LiteralPath $PSScriptRoot
try {
    & .\kotlin.bat run "--project-dir=$PSScriptRoot" -m lab3-java --main-class=lab3.Harness `
        --jvm-args=-Xmx2g "--working-dir=$PSScriptRoot" '--' --data ../data @appArgs
    exit $LASTEXITCODE
} finally { Pop-Location }
