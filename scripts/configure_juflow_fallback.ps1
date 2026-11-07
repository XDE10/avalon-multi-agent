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

Write-Host "Configure DeepSeek fallback: OpenCode Go -> Juflow"
Write-Host "The API key is entered as a hidden secure prompt and is never printed."
$secureKey = Read-Host "Paste your NEWLY ROTATED Juflow API key" -AsSecureString
if ($null -eq $secureKey -or $secureKey.Length -eq 0) {
    throw "No API key entered. Existing .env was not modified."
}

$inputRate = Read-Host "Juflow DeepSeek input price (USD per 1,000,000 tokens; read from Juflow model plaza)"
$outputRate = Read-Host "Juflow DeepSeek output price (USD per 1,000,000 tokens; read from Juflow model plaza)"
$existing = [System.IO.File]::ReadAllLines($envPath)
$stopLine = $existing | Where-Object { $_ -match '^\s*AVALON_AUDIT_COST_STOP_USD\s*=' } | Select-Object -First 1
$stopUsd = 0.0
if ($stopLine -match '=\s*([0-9]+(?:\.[0-9]+)?)') {
    [void][double]::TryParse($Matches[1], [Globalization.NumberStyles]::Float,
        [Globalization.CultureInfo]::InvariantCulture, [ref]$stopUsd)
}
if ($stopUsd -gt 0) {
    $parsedInput = 0.0
    $parsedOutput = 0.0
    $validInput = [double]::TryParse($inputRate, [Globalization.NumberStyles]::Float,
        [Globalization.CultureInfo]::InvariantCulture, [ref]$parsedInput)
    $validOutput = [double]::TryParse($outputRate, [Globalization.NumberStyles]::Float,
        [Globalization.CultureInfo]::InvariantCulture, [ref]$parsedOutput)
    if (-not $validInput -or -not $validOutput -or $parsedInput -le 0 -or $parsedOutput -le 0) {
        throw "The USD cost stop is enabled ($stopUsd). Enter positive Juflow USD-per-million-token rates; .env was not modified."
    }
} else {
    $parsedInput = 0.0
    $parsedOutput = 0.0
    if ($inputRate -and -not [double]::TryParse($inputRate, [Globalization.NumberStyles]::Float,
        [Globalization.CultureInfo]::InvariantCulture, [ref]$parsedInput)) {
        throw "Invalid Juflow input rate; .env was not modified."
    }
    if ($outputRate -and -not [double]::TryParse($outputRate, [Globalization.NumberStyles]::Float,
        [Globalization.CultureInfo]::InvariantCulture, [ref]$parsedOutput)) {
        throw "Invalid Juflow output rate; .env was not modified."
    }
}

$ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureKey)
try {
    $plainKey = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    if ([string]::IsNullOrWhiteSpace($plainKey) -or $plainKey -ne $plainKey.Trim() -or $plainKey -match '[\r\n]') {
        throw "The API key is blank or contains line breaks/outer whitespace; .env was not modified."
    }
    $inputRateText = if ($parsedInput -gt 0) { $parsedInput.ToString("0.########", [Globalization.CultureInfo]::InvariantCulture) } else { "" }
    $outputRateText = if ($parsedOutput -gt 0) { $parsedOutput.ToString("0.########", [Globalization.CultureInfo]::InvariantCulture) } else { "" }
    $updates = [ordered]@{
        "AVALON_DEEPSEEK_FALLBACK_ENABLED" = "1"
        "JUFLOW_API_KEY" = $plainKey
        "JUFLOW_BASE_URL" = "https://juflowai.com/v1"
        "JUFLOW_DEEPSEEK_MODEL" = "DeepSeek-V4.1-flash"
        "JUFLOW_INPUT_USD_PER_MILLION" = $inputRateText
        "JUFLOW_OUTPUT_USD_PER_MILLION" = $outputRateText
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
    Write-Host "Updated local .env. Juflow fallback is enabled for DeepSeek seats #2 and #6."
    Write-Host "Backup: $backup"
    Write-Host "Secrets were not displayed. .env remains Git-ignored."
}
finally {
    if ($ptr -ne [IntPtr]::Zero) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr)
    }
    $plainKey = $null
    if ($null -ne $secureKey) { $secureKey.Dispose() }
}
