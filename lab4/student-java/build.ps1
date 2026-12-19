$ErrorActionPreference = 'Stop'

Push-Location -LiteralPath (Join-Path $PSScriptRoot '..')
try {
    & .\kotlin.bat build -m student-java
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
