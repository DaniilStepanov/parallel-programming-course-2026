$ErrorActionPreference = 'Stop'

$distro = if ($env:LAB4_WSL_DISTRO) { $env:LAB4_WSL_DISTRO } else { 'Ubuntu' }

# The broker and POSIX worker must run in the same WSL network namespace.
& wsl.exe --distribution $distro --cd $PSScriptRoot --exec bash -lc 'exec uv "$@"' bash run --python '>=3.9' python -X utf8 ../harness.py @args --cmd ./out/worker
exit $LASTEXITCODE
