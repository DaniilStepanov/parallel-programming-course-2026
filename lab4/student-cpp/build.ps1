$ErrorActionPreference = 'Stop'

$distro = if ($env:LAB4_WSL_DISTRO) { $env:LAB4_WSL_DISTRO } else { 'Ubuntu' }
$compiler = if ($env:CXX) { $env:CXX } else { 'c++' }
$sources = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot 'src') -Filter '*.cpp' -File | ForEach-Object { "src/$($_.Name)" })

New-Item -ItemType Directory -Force -Path (Join-Path $PSScriptRoot 'out') | Out-Null
& wsl.exe --distribution $distro --cd $PSScriptRoot --exec $compiler -std=c++20 -O2 -Wall -Wextra -pthread @sources -o out/worker
exit $LASTEXITCODE
