param(
    [int]$Port = 7700,
    [ValidateRange(1, 2000)][int]$Pool = 128,
    [double[]]$Rates = @(25, 40, 60, 90, 120, 180, 250, 350, 500, 700, 1000),
    [ValidateRange(1, 600)][double]$Seconds = 10,
    [ValidateRange(0, 60)][double]$Warmup = 2,
    [string]$ResultsDirectory = (Join-Path $PSScriptRoot 'stage2-results')
)

$ErrorActionPreference = 'Stop'
if ($Rates.Count -eq 0 -or @($Rates | Where-Object { $_ -le 0 }).Count -gt 0) { throw 'Specify positive rates' }
$Rates = @($Rates | Sort-Object -Unique)
$results = New-Item -ItemType Directory -Force -Path $ResultsDirectory
$metrics = Join-Path $results.FullName 'metrics.csv'
$harnessLog = Join-Path $results.FullName 'harness.txt'
$culture = [Globalization.CultureInfo]::InvariantCulture

Push-Location -LiteralPath $PSScriptRoot
try {
    Set-Content -LiteralPath $harnessLog -Encoding utf8 -Value "Measurement: $Seconds s, warm-up: $Warmup s"
    $writeHeader = $true
    foreach ($case in @(@{ mode='pool'; size=$Pool }, @{ mode='pool'; size=2 * $Pool }, @{ mode='virtual'; size=0 })) {
        $impl = if ($case.mode -eq 'pool') { 'lab3.StudentAggregator' } else { 'lab3.VirtualThreadAggregator' }
        foreach ($rate in $Rates) {
            $appArgs = @('--port', $Port, '--impl', $impl, '--rate', $rate.ToString($culture),
                '--seconds', $Seconds.ToString($culture), '--warmup', $Warmup.ToString($culture))
            if ($case.size) { $appArgs += @('--opt', "pool=$($case.size)") }
            Write-Host "Measuring $($case.mode) $($case.size) at $rate searches/s"
            $output = @(& .\run.ps1 @appArgs)
            if ($LASTEXITCODE -ne 0) { throw "Harness exited with $LASTEXITCODE" }
            $output | Add-Content -LiteralPath $harnessLog -Encoding utf8
            $summary = @($output | Where-Object { $_ -match '^\s*\d+\s+\d+\s+.*\s+(HOLDS|fails)\s*$' })
            if ($summary.Count -ne 1) { throw "Expected one harness result for $rate searches/s" }
            $fields = $summary[0].Trim() -split '\s+'
            if ($fields.Count -ne 15) { throw "Unexpected harness output: $($summary[0])" }
            Write-Host $summary[0]
            [pscustomobject]@{
                mode=$case.mode; pool=$case.size; rate=$rate.ToString($culture); n=$fields[1]; p50_ms=$fields[2]
                p99_ms=$fields[3]; max_ms=$fields[4]; late_pct=$fields[5]; partial_pct=$fields[6]
                answered_pct=$fields[7]; wrong=$fields[8]; orphans=$fields[9]; limit=$fields[10]
                requests_per_search=$fields[11]; threads=$fields[12]; rss_mb=$fields[13]; result=$fields[14]
            } | Export-Csv -LiteralPath $metrics -NoTypeInformation -Append:(!$writeHeader)
            $writeHeader = $false
            if ($fields[8] -ne '0' -or $fields[9] -ne '0' -or $fields[10] -ne '0') {
                $output | Write-Host
                throw 'Harness reported wrong answers, orphans or LIMIT. Inspect the log before continuing the sweep.'
            }
            if ($fields[14] -eq 'fails') { break }
        }
    }
} finally {
    Pop-Location
}
