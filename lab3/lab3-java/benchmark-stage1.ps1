param(
    [string]$ResultsDirectory = (Join-Path $PSScriptRoot 'stage1-results'),
    [ValidateRange(5, 1000)][int]$Repeats = 5,
    [ValidateRange(1, 1000)][int]$Warmup = 1,
    [ValidateRange(11, 20)][int]$LightQuery = 16
)

$ErrorActionPreference = 'Stop'
$results = New-Item -ItemType Directory -Force -Path $ResultsDirectory
$timingsPath = Join-Path $results.FullName 'timings.csv'
$workersPath = Join-Path $results.FullName 'workers.csv'
$correctnessPath = Join-Path $results.FullName 'correctness.txt'
$processors = [Environment]::ProcessorCount
$threadCounts = @(for ($n = 1; $n -lt $processors; $n *= 2) { $n }) + @($processors, (2 * $processors))
$queries = @(1, 2, 6, $LightQuery)
$modes = @('stream', 'pool-split')
$defaultChunk = 128
$chunkSizes = @(1, 8, 32, $defaultChunk, 512, 4096, 65536)

function Invoke-Search($mode, $threads, $chunk, $selected, $repeat, $warm, $workFile, $phase) {
    $appArgs = @("--mode=$mode", "--threads=$threads", "--warmup=$warm", "--repeat=$repeat", "--queries=$($selected -join ',')")
    if ($mode -eq 'pool-split') { $appArgs += "--connection-chunk=$chunk" }
    if ($workFile) { $appArgs += "--work-file=$workFile" }
    $runs = @{}
    $rows = & .\kotlin.bat run "--project-dir=$PSScriptRoot" -m lab3-java --main-class=lab3.stage1.Stage1Kt '--' @appArgs ../data |
        ForEach-Object {
            if ($_ -match '^Q(\d+) .* count=\d+ ms=(\d+)$') {
                $query = [int]$Matches[1]
                $milliseconds = [int]$Matches[2]
                $runs[$query] = 1 + [int]$runs[$query]
                [pscustomobject]@{
                    phase = $phase; mode = $mode; threads = $threads; chunk = $chunk
                    query = $query; run = $runs[$query]; ms = $milliseconds
                }
            }
        }
    if ($LASTEXITCODE -ne 0) { throw "Search failed ($mode, $threads threads)" }
    foreach ($query in $selected) {
        if ($runs[$query] -ne $repeat) { throw "Expected $repeat measurements for Q$query ($mode, $threads threads)" }
    }
    $rows
}

function Get-MedianMs($rows) {
    $millis = @($rows | ForEach-Object { [double]$_.ms } | Sort-Object)
    $middle = [int][Math]::Floor($millis.Count / 2)
    if ($millis.Count % 2 -eq 1) { $millis[$middle] }
    else { ($millis[$middle - 1] + $millis[$middle]) / 2 }
}

Push-Location -LiteralPath $PSScriptRoot
try {
    & .\build.ps1
    if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
    @(
        "processors=$processors"
        "threads=$($threadCounts -join ',')"
        "queries=$($queries -join ',')"
        "warmup=$Warmup"
        "repeats=$Repeats"
        "default_chunk=$defaultChunk"
        "chunk_sizes=$($chunkSizes -join ',')"
        "cpu=$((Get-CimInstance Win32_Processor | Select-Object -ExpandProperty Name) -join ', ')"
    ) | Set-Content -LiteralPath (Join-Path $results.FullName 'environment.txt') -Encoding utf8

    Write-Host 'Measuring sequential baseline'
    Invoke-Search sequential 1 0 $queries $Repeats $Warmup $null scaling |
        Export-Csv -LiteralPath $timingsPath -NoTypeInformation
    foreach ($threads in $threadCounts) {
        foreach ($mode in $modes) {
            $chunk = if ($mode -eq 'pool-split') { $defaultChunk } else { 0 }
            Write-Host "Measuring $mode with $threads threads"
            Invoke-Search $mode $threads $chunk $queries $Repeats $Warmup $null scaling |
                Export-Csv -LiteralPath $timingsPath -NoTypeInformation -Append
        }
    }

    foreach ($chunk in $chunkSizes | Where-Object { $_ -ne $defaultChunk }) {
        Write-Host "Measuring Q6 with block size $chunk"
        Invoke-Search pool-split $processors $chunk @(6) $Repeats $Warmup $null chunk |
            Export-Csv -LiteralPath $timingsPath -NoTypeInformation -Append
    }

    $atP = Import-Csv -LiteralPath $timingsPath | Where-Object { $_.phase -eq 'scaling' -and $_.query -eq 6 -and $_.threads -eq $processors -and $_.mode -ne 'sequential' }
    $ranked = $atP | Group-Object mode | Sort-Object { Get-MedianMs $_.Group }
    "fastest_at_p_q6=$($ranked[0].Name)" | Add-Content -LiteralPath (Join-Path $results.FullName 'environment.txt') -Encoding utf8
    foreach ($mode in $modes) {
        $chunk = if ($mode -eq 'pool-split') { $defaultChunk } else { 0 }
        $workFile = [IO.Path]::GetTempFileName()
        Write-Host "Profiling Q6 with $mode"
        try {
            Invoke-Search $mode $processors $chunk @(6) 1 $Warmup $workFile profile | Out-Null
            Import-Csv -LiteralPath $workFile | Select-Object @{Name='mode'; Expression={$mode}},query,worker,busy_ms |
                Export-Csv -LiteralPath $workersPath -NoTypeInformation -Append:($mode -ne 'stream')
        } finally {
            Remove-Item -LiteralPath $workFile
        }
    }

    Set-Content -LiteralPath $correctnessPath -Value 'Stage1Check' -Encoding utf8
    foreach ($mode in @('sequential') + $modes) {
        Write-Host "Checking all queries with $mode"
        $output = Join-Path $PSScriptRoot "build/stage1-check-$mode.txt"
        $appArgs = @("--mode=$mode", "--threads=$processors")
        if ($mode -eq 'pool-split') { $appArgs += "--connection-chunk=$defaultChunk" }
        & .\kotlin.bat run "--project-dir=$PSScriptRoot" -m lab3-java --main-class=lab3.stage1.Stage1Kt '--' @appArgs ../data $output
        if ($LASTEXITCODE -ne 0) { throw "Search failed ($mode)" }
        "$mode" | Add-Content -LiteralPath $correctnessPath -Encoding utf8
        $check = & .\check.ps1 $output
        if ($LASTEXITCODE -ne 0) { throw "Checker failed ($mode)" }
        $check | Add-Content -LiteralPath $correctnessPath -Encoding utf8
        $check
    }
} finally {
    Pop-Location
}
