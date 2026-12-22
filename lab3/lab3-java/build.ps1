# Compiles the kit and your code (Java and Kotlin) into build/ with Kotlin Toolchain.
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    & .\kotlin.bat build "--project-dir=$PSScriptRoot" -m lab3-java
    exit $LASTEXITCODE
} finally { Pop-Location }
