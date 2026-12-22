# Builds the stage 2 harness with your aggregator: .\build.ps1 [your .cpp files ...] [-Idir ...]
# Needs g++ (C++20) or another compiler in $env:CXX, and Boost headers (Boost.Asio).
# If Boost is not on the default include path, set $env:CPLUS_INCLUDE_PATH or pass -Idir.
# Every .cpp becomes an object in out/obj/ and is recompiled only when it or a kit header changed,
# so after the first build only your edited files are recompiled.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\_common.ps1"

# Start-Process in Windows PowerShell 5.1 does not quote arguments itself.
function Format-Arg([string]$Arg) {
    if ($Arg -match '\s') { '"' + $Arg + '"' } else { $Arg }
}

# True if the object is missing or older than any file listed in its .d file (the source and its headers).
function Test-Stale([string]$Obj, [string]$Dep) {
    if (-not (Test-Path -LiteralPath $Obj) -or -not (Test-Path -LiteralPath $Dep)) { return $true }
    $objTime = (Get-Item -LiteralPath $Obj).LastWriteTimeUtc
    # Join continued lines, then drop the target. It ends with a colon followed by whitespace,
    # which a drive letter (C:\...) is not. Spaces inside paths are escaped with a backslash.
    $text = (Get-Content -LiteralPath $Dep -Raw) -replace '\\\r?\n', ' ' -replace '^.*?:\s', ''
    foreach ($token in ($text -split '(?<!\\)\s+')) {
        if (-not $token) { continue }
        $path = $token -replace '\\ ', ' ' -replace '\\#', '#' -replace '\$\$', '$'
        if (-not (Test-Path -LiteralPath $path)) { return $true }
        if ((Get-Item -LiteralPath $path).LastWriteTimeUtc -gt $objTime) { return $true }
    }
    return $false
}

$flags = @('-O2', '-std=c++20', '-pthread', '-Wall', '-Wno-unused-parameter', '-Wno-unused-private-field')
$srcs = @('src/harness.cpp', 'src/kit.cpp', 'src/schedule.cpp', 'src/airline_client.cpp', 'src/student_aggregator.cpp')
$incs = @()
foreach ($a in $args) {
    if ("$a" -clike '-I*') { $incs += "$a" } else { $srcs += "$a" }
}

Push-Location -LiteralPath $PSScriptRoot
try {
    New-Item -ItemType Directory -Force out/obj | Out-Null
    $objs = @()
    $procs = @()
    foreach ($s in $srcs) {
        if (-not (Test-Path -LiteralPath $s -PathType Leaf)) { throw "no such file: $s" }
        $abs = (Resolve-Path -LiteralPath $s).ProviderPath
        $base = 'out/obj/' + ($abs -replace '\.cpp$', '' -replace '[\\/:\s]', '_')
        $obj = "$base.o"
        $dep = "$base.d"
        if (Test-Stale $obj $dep) {
            "compiling $s"
            $cxxArgs = $flags + '-Isrc' + $incs + @('-MMD', '-MF', $dep, '-c', $abs, '-o', $obj)
            $quoted = $cxxArgs | ForEach-Object { Format-Arg $_ }
            $p = Start-Process -FilePath $Cxx -ArgumentList $quoted -NoNewWindow -PassThru
            $null = $p.Handle   # otherwise ExitCode is empty in Windows PowerShell 5.1
            $procs += $p
        }
        $objs += $obj
    }
    $failed = $false
    foreach ($p in $procs) {
        $p.WaitForExit()
        if ($p.ExitCode -ne 0) { $failed = $true }
    }
    if ($failed) { throw 'build failed' }
    & $Cxx @flags @objs -o out/harness.exe @SocketLibs
    if ($LASTEXITCODE -ne 0) { throw 'link failed' }
    "built $PSScriptRoot\out\harness.exe"
} finally { Pop-Location }
