# Builds the C++ tools of the kit into out/: gen (data generator), stage1_check (stage 1 checker), mock (airline mock).
# Needs g++ (C++20) or another compiler in $env:CXX; the mock also needs Boost headers (Boost.Asio).
# If Boost is not on the default include path, set $env:CPLUS_INCLUDE_PATH.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"
Push-Location -LiteralPath $PSScriptRoot
try {
    foreach ($tool in 'gen', 'stage1_check', 'mock') { Build-Tool $tool }
    "built $PSScriptRoot\out\{gen,stage1_check,mock}.exe"
} finally { Pop-Location }
