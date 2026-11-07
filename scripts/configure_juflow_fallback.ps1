$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $repoRoot ".env"
$examplePath = Join-Path $repoRoot ".env.example"

if (-not (Test-Path -LiteralPath $envPath)) {
    if (-not (Test-Path -LiteralPath $examplePath)) {
        throw "Missing .env.example; cannot initialize local configuration."
    }
    Copy-Item -LiteralPath $examplePath -Destination $envPath
}

# Credential lookup order: inherited process environment, then the ignored
# project-root .env. Only ask once if neither source contains a key.
$existing = [System.IO.File]::ReadAllLines($envPath)
$existingJuflowKey = ""
foreach ($line in $existing) {
    if ($line -match '^\s*(?:export\s+)?JUFLOW_API_KEY=(.*)$') {
        $existingJuflowKey = $Matches[1].Trim()
        if ($existingJuflowKey.Length -ge 2 -and $existingJuflowKey.StartsWith('"') -and $existingJuflowKey.EndsWith('"')) {
            $existingJuflowKey = $existingJuflowKey.Substring(1, $existingJuflowKey.Length - 2)
        } elseif ($existingJuflowKey.Length -ge 2 -and $existingJuflowKey.StartsWith("'") -and $existingJuflowKey.EndsWith("'")) {
            $existingJuflowKey = $existingJuflowKey.Substring(1, $existingJuflowKey.Length - 2)
        }
        break
    }
}

$plainKey = [string]$env:JUFLOW_API_KEY
$keySource = "inherited environment"
if ([string]::IsNullOrWhiteSpace($plainKey)) {
    $plainKey = $existingJuflowKey
    $keySource = "project .env"
}
$secureKey = $null
$ptr = [IntPtr]::Zero

try {
    if ([string]::IsNullOrWhiteSpace($plainKey)) {
        Write-Host "No existing Juflow key was found in the environment or project .env."
        $secureKey = Read-Host "Enter the Juflow key once; it will be saved locally without echoing" -AsSecureString
        if ($null -eq $secureKey -or $secureKey.Length -eq 0) {
            throw "No Juflow key entered; .env was not modified."
        }
        $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureKey)
        $plainKey = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
        $keySource = "one-time secure setup"
    } else {
        Write-Host "Reusing the existing Juflow key from $keySource; no API prompt is needed."
    }

    if ([string]::IsNullOrWhiteSpace($plainKey) -or $plainKey -ne $plainKey.Trim() -or $plainKey -match '[\r\n]') {
        throw "The Juflow key is invalid; .env was not modified."
    }

    # Conservative ceiling: high-peak prices after the promotion ends.
    # CNY input 1.4 / 1M and output 5.6 / 1M, converted at 0.15 USD/CNY.
    $inputRateText = "0.21"
    $outputRateText = "0.84"
    $updates = [ordered]@{
        "AVALON_DEEPSEEK_FALLBACK_ENABLED" = "1"
        "JUFLOW_API_KEY" = $plainKey
        "JUFLOW_BASE_URL" = "https://juflowai.com/v1"
        "JUFLOW_DEEPSEEK_MODEL" = "DeepSeek-V4.1-flash"
        "JUFLOW_INPUT_USD_PER_MILLION" = $inputRateText
        "JUFLOW_OUTPUT_USD_PER_MILLION" = $outputRateText
        "AVALON_AUDIT_COST_STOP_USD" = "0"
    }

    $keys = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    $newLines = [System.Collections.Generic.List[string]]::new()
    foreach ($line in $existing) {
        if ($line -match '^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)=') {
            $key = $Matches[1]
            if ($updates.Contains($key)) {
                if ($keys.Add($key)) {
                    $newLines.Add("$key=$($updates[$key])")
                }
                continue
            }
        }
        $newLines.Add($line)
    }
    foreach ($key in $updates.Keys) {
        if ($keys.Add($key)) {
            $newLines.Add("$key=$($updates[$key])")
        }
    }

    $backup = "$envPath.backup"
    Copy-Item -LiteralPath $envPath -Destination $backup -Force
    [System.IO.File]::WriteAllLines($envPath, $newLines, [System.Text.UTF8Encoding]::new($false))
    Write-Host "Juflow fallback is enabled for DeepSeek seats #2 and #6."
    Write-Host "Conservative rates: USD 0.21 input / USD 0.84 output per 1M tokens."
    Write-Host "Hard cost stop disabled; usage estimates and missing-usage warnings remain enabled."
    Write-Host "Local backup: $backup"
    Write-Host "The API key was not printed. .env is Git-ignored."
}
finally {
    if ($ptr -ne [IntPtr]::Zero) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    }
    $plainKey = $null
    $existingJuflowKey = $null
    if ($null -ne $secureKey) { $secureKey.Dispose() }
}
