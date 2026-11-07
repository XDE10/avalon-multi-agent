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

# Conservative ceiling: high-peak rates after the promotion ends.
# CNY prices: input CNY 1.4 / 1M, output CNY 5.6 / 1M.
# Convert with a rounded 0.15 USD per CNY to avoid underestimating cost.
$parsedInput = 0.21
$parsedOutput = 0.84
$existing = [System.IO.File]::ReadAllLines($envPath)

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
    Write-Host "Conservative Juflow rates set: input USD 0.21 / 1M, output USD 0.84 / 1M (high-peak post-promotion ceiling)."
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
