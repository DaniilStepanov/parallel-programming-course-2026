# Helpers shared by the scripts in this folder (dot-sourced, not meant to be run).

# Compiler: $env:CXX (a command name or a path, without flags), g++ by default.
$Cxx = if ($env:CXX) { $env:CXX } else { 'g++' }
# Boost.Asio uses Winsock.
$SocketLibs = @('-lws2_32', '-lmswsock')

# PowerShell parses an unquoted 50,100,200 as an array; turn it back into one argument.
function Join-ListArgs($Arguments) {
    foreach ($a in $Arguments) {
        if ($a -is [array]) { $a -join ',' } else { [string]$a }
    }
}

# Builds tools/<Name>.cpp into out/<Name>.exe. Expects the current folder to be student-cpp.
function Build-Tool([string]$Name, [switch]$IfStale) {
    $src = "tools/$Name.cpp"
    $exe = "out/$Name.exe"
    if ($IfStale -and (Test-Path $exe) -and
        (Get-Item $src).LastWriteTimeUtc -le (Get-Item $exe).LastWriteTimeUtc) { return }
    New-Item -ItemType Directory -Force out | Out-Null
    $flags = @('-O2', '-std=c++20', '-Wall')
    $libs = @()
    if ($Name -eq 'mock') {
        $flags += '-pthread'
        $libs = $SocketLibs
    }
    & $Cxx @flags $src -o $exe @libs
    if ($LASTEXITCODE -ne 0) { throw "failed to build $src" }
}
