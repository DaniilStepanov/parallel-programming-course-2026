# Helpers shared by the scripts in this folder (dot-sourced, not meant to be run).

# PowerShell parses an unquoted 50,100,200 as an array; turn it back into one argument.
function Join-ListArgs($Arguments) {
    foreach ($a in $Arguments) {
        if ($a -is [array]) { $a -join ',' } else { [string]$a }
    }
}
