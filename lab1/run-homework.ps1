param([string]$OutputDir = 'results')

$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
Push-Location $PSScriptRoot
try {
    $runId = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
    $buildDir = Join-Path $PSScriptRoot "build/homework-$runId"
    $logDir = Join-Path $buildDir 'run-logs'
    New-Item -ItemType Directory -Path $logDir -Force | Out-Null
    $outputPath = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot $OutputDir))
    New-Item -ItemType Directory -Path $outputPath -Force | Out-Null
    & ./scripts/cpu-topology.ps1 | ConvertTo-Json | Set-Content (Join-Path $outputPath 'cpu_topology.json') -Encoding UTF8

    function Invoke-Lab([string]$Name, [string[]]$CliArguments) {
        Write-Output "Starting $Name at $([DateTime]::UtcNow.ToString('o'))"
        & .\kotlin.bat @CliArguments 2>&1 | Tee-Object -FilePath (Join-Path $logDir "$Name.log")
        if ($LASTEXITCODE -ne 0) { throw "$Name failed with exit code $LASTEXITCODE" }
    }

    $sourceFiles = @(Get-ChildItem src,test -Recurse -File) + @(Get-Item module.yaml)
    $sourceHashes = @($sourceFiles | Get-FileHash -Algorithm SHA256 | Select-Object Path,Hash)
    $startedAt = [DateTime]::UtcNow.ToString('o')
    Invoke-Lab 'tests' @('test', '-m', 'lab1', "--build-dir=$buildDir")
    $types = @('not_concurrent', 'naively_synchronized_empty_body', 'naively_synchronized', 'lock_sharding', 'thread_local', 'double_buffer')
    foreach ($type in $types) {
        # Every invocation launches a separate JVM. Never run throughput cases concurrently.
        Invoke-Lab "benchmark-$type" @('run', '-m', 'lab1', "--build-dir=$buildDir", '--', 'benchmark', $type, "--output-dir=$outputPath")
    }
    Invoke-Lab 'consistency-double_buffer' @('run', '-m', 'lab1', "--build-dir=$buildDir", '--', 'consistency', 'double_buffer', '--runs=5', "--output-dir=$outputPath")
    Invoke-Lab 'consistency-double_buffer_no_recheck' @('run', '-m', 'lab1', "--build-dir=$buildDir", '--', 'consistency', 'double_buffer_no_recheck', '--runs=10', "--output-dir=$outputPath")
    Invoke-Lab 'redraw' @('run', '-m', 'lab1', "--build-dir=$buildDir", '--', 'redraw', "--input-dir=$outputPath")

    foreach ($type in $types) {
        $result = Get-Content (Join-Path $outputPath "benchmark_$type.json") -Raw | ConvertFrom-Json
        $expectedPoints = if ($type -eq 'not_concurrent') { @('1') } else { @('1', '2', '4', '8', '16') }
        $actualPoints = @($result.results.PSObject.Properties.Name)
        if (@(Compare-Object $expectedPoints $actualPoints).Count -ne 0) { throw "Wrong thread counts for $type" }
        if ($result.config.singleRunTime -ne 'PT5S' -or $result.config.repeats -ne 5 -or $result.config.inputSize -ne 1048576) {
            throw "Wrong benchmark protocol for $type"
        }
        foreach ($point in $result.results.PSObject.Properties.Value) {
            if ($point.ops.Count -ne 5 -or @($point.ops | Where-Object { $_ -le 0 -or [double]::IsNaN($_) -or [double]::IsInfinity($_) }).Count -gt 0) {
                throw "Invalid throughput for $type"
            }
            if ($type -ne 'naively_synchronized_empty_body' -and $point.finalExpectedCount -ne $point.finalActualCount) {
                throw "Incorrect benchmark count for $type"
            }
        }
        if (($result.consistencyTestResults.counts.PSObject.Properties.Value | Measure-Object -Sum).Sum -ne 10000) {
            throw "Wrong stress-test snapshot count for $type"
        }
    }
    $newHashes = @($sourceFiles | Get-FileHash -Algorithm SHA256 | Select-Object Path,Hash)
    if (($sourceHashes | ConvertTo-Json -Compress) -ne ($newHashes | ConvertTo-Json -Compress)) { throw 'Sources changed during the run' }
    $manifest = [ordered]@{
        startedAt = $startedAt
        finishedAt = [DateTime]::UtcNow.ToString('o')
        cpu = @(Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors)
        os = Get-CimInstance Win32_OperatingSystem | Select-Object Caption,Version
        buildDirectory = $buildDir
        logs = $logDir
        sourceHashes = $sourceHashes
        tests = '8 passed'
        throughputCases = $types
        throughputUnit = 'operations per millisecond in JSON; million operations per second in SVG and README'
    }
    $manifest | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $outputPath 'run_manifest.json') -Encoding UTF8
    Write-Output "Full homework run passed. Results: $outputPath; logs: $logDir"
} finally {
    Pop-Location
}
