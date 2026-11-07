# Loads the repository-root .env into this PowerShell process.
$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot '.env'
if (Test-Path -LiteralPath $envFile) {
    $lineNumber = 0
    foreach ($line in Get-Content -LiteralPath $envFile) {
        $lineNumber++
        if ([string]::IsNullOrWhiteSpace($line) -or $line -match '^\s*#') { continue }
        if ($line -notmatch '^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
            throw "Invalid .env syntax at line $lineNumber ($envFile)"
        }
        $key = $Matches[1]
        $value = $Matches[2].Trim()
        if ($key -notmatch '^(OPENCODE_GO_[A-Za-z0-9_]+|JUFLOW_[A-Za-z0-9_]+|GLM_API_KEY|GLM_MODEL|GLM_ENDPOINT|AVALON_[A-Za-z0-9_]+)$') {
            throw "Unsupported .env variable '$key' at line $lineNumber"
        }
        if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        } else {
            $value = ($value -replace '\s+#.*$', '').TrimEnd()
        }
        # Existing process environment variables take precedence over .env.
        if ($null -eq [Environment]::GetEnvironmentVariable($key, 'Process')) {
            [Environment]::SetEnvironmentVariable($key, $value, 'Process')
        }
    }
    Write-Host "[Avalon env] Loaded local settings from .env (values hidden)."
}
