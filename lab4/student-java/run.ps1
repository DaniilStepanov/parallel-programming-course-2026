$ErrorActionPreference = 'Stop'

Push-Location -LiteralPath (Join-Path $PSScriptRoot '..')
try {
    & uv run --python '>=3.9' python -X utf8 harness.py @args --cmd .\kotlin.bat run -m student-java
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
