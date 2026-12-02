$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$envPath = Join-Path $repoRoot ".env"
$examplePath = Join-Path $repoRoot ".env.example"
$backup = "$envPath.backup"

$script:ownerSid = [Security.Principal.WindowsIdentity]::GetCurrent().User
if ($null -eq $script:ownerSid) {
    throw "Cannot determine the current Windows user; refusing to write provider credentials."
}

function New-OwnerOnlyFileSecurity {
    $security = [Security.AccessControl.FileSecurity]::new()
    $security.SetOwner($script:ownerSid)
    $security.SetAccessRuleProtection($true, $false)
    $rule = [Security.AccessControl.FileSystemAccessRule]::new(
        $script:ownerSid,
        [Security.AccessControl.FileSystemRights]::FullControl,
        [Security.AccessControl.AccessControlType]::Allow
    )
    [void]$security.AddAccessRule($rule)
    return $security
}

function Assert-RegularSecretFile {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [switch]$AllowMissing
    )

    try {
        $item = Get-Item -LiteralPath $Path -Force -ErrorAction Stop
    }
    catch [Management.Automation.ItemNotFoundException] {
        if ($AllowMissing) { return }
        throw "Missing secret file: $Path"
    }

    if ($item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Refusing to use a directory or reparse point as a secret file: $Path"
    }
}

function Assert-OwnerOnlyAcl {
    param([Parameter(Mandatory = $true)][string]$Path)

    Assert-RegularSecretFile -Path $Path
    $acl = Get-Acl -LiteralPath $Path
    $actualOwner = $acl.GetOwner([Security.Principal.SecurityIdentifier])
    $rules = $acl.GetAccessRules($true, $false, [Security.Principal.SecurityIdentifier])
    $ownerRule = if ($rules.Count -eq 1) { $rules[0] } else { $null }
    if (
        -not $acl.AreAccessRulesProtected -or
        $actualOwner.Value -ne $script:ownerSid.Value -or
        $null -eq $ownerRule -or
        $ownerRule.IdentityReference.Value -ne $script:ownerSid.Value -or
        $ownerRule.AccessControlType -ne [Security.AccessControl.AccessControlType]::Allow -or
        $ownerRule.FileSystemRights -ne [Security.AccessControl.FileSystemRights]::FullControl
    ) {
        throw "Secret file ACL is not restricted to the current Windows user: $Path"
    }
}

function Protect-OwnerOnlyFile {
    param([Parameter(Mandatory = $true)][string]$Path)

    Assert-RegularSecretFile -Path $Path
    Set-Acl -LiteralPath $Path -AclObject (New-OwnerOnlyFileSecurity)
    Assert-OwnerOnlyAcl -Path $Path
}

function New-OwnerOnlyFileStream {
    param([Parameter(Mandatory = $true)][string]$Path)

    $security = New-OwnerOnlyFileSecurity
    $constructorTypes = [Type[]]@(
        [string],
        [IO.FileMode],
        [Security.AccessControl.FileSystemRights],
        [IO.FileShare],
        [int],
        [IO.FileOptions],
        [Security.AccessControl.FileSecurity]
    )
    $arguments = [object[]]@(
        $Path,
        [IO.FileMode]::CreateNew,
        [Security.AccessControl.FileSystemRights]::Write,
        [IO.FileShare]::None,
        4096,
        [IO.FileOptions]::WriteThrough,
        $security
    )
    $constructor = [IO.FileStream].GetConstructor($constructorTypes)
    if ($null -ne $constructor) {
        return [IO.FileStream]$constructor.Invoke($arguments)
    }

    # PowerShell 7 uses the access-control extension instead of the legacy constructor.
    return [IO.FileSystemAclExtensions]::Create(
        [IO.FileInfo]::new($Path),
        [IO.FileMode]::CreateNew,
        [Security.AccessControl.FileSystemRights]::Write,
        [IO.FileShare]::None,
        4096,
        [IO.FileOptions]::WriteThrough,
        $security
    )
}

function New-SecretTemporaryPath {
    param([Parameter(Mandatory = $true)][string]$DestinationPath)

    $directory = Split-Path -Parent $DestinationPath
    $name = ".{0}.{1}.tmp" -f ([IO.Path]::GetFileName($DestinationPath)), ([Guid]::NewGuid().ToString("N"))
    return Join-Path $directory $name
}

function Write-OwnerOnlyLines {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [Parameter(Mandatory = $true)]$Lines
    )

    $stream = $null
    $writer = $null
    try {
        $stream = New-OwnerOnlyFileStream -Path $Path
        $writer = [IO.StreamWriter]::new($stream, [Text.UTF8Encoding]::new($false), 4096, $false)
        foreach ($line in $Lines) {
            $writer.WriteLine($line)
        }
        $writer.Flush()
        $stream.Flush($true)
    }
    finally {
        if ($null -ne $writer) {
            $writer.Dispose()
        } elseif ($null -ne $stream) {
            $stream.Dispose()
        }
    }
    Assert-OwnerOnlyAcl -Path $Path
}

function Copy-ToOwnerOnlyFile {
    param(
        [Parameter(Mandatory = $true)][string]$SourcePath,
        [Parameter(Mandatory = $true)][string]$DestinationPath
    )

    Assert-RegularSecretFile -Path $SourcePath
    $source = $null
    $destination = $null
    try {
        $source = [IO.File]::Open($SourcePath, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
        $destination = New-OwnerOnlyFileStream -Path $DestinationPath
        $source.CopyTo($destination)
        $destination.Flush($true)
    }
    finally {
        if ($null -ne $destination) { $destination.Dispose() }
        if ($null -ne $source) { $source.Dispose() }
    }
    Assert-OwnerOnlyAcl -Path $DestinationPath
}

function Install-OwnerOnlyFile {
    param(
        [Parameter(Mandatory = $true)][string]$TemporaryPath,
        [Parameter(Mandatory = $true)][string]$DestinationPath
    )

    Assert-OwnerOnlyAcl -Path $TemporaryPath
    Assert-RegularSecretFile -Path $DestinationPath -AllowMissing
    if (Test-Path -LiteralPath $DestinationPath) {
        Protect-OwnerOnlyFile -Path $DestinationPath
        [IO.File]::Replace($TemporaryPath, $DestinationPath, [NullString]::Value)
    } else {
        [IO.File]::Move($TemporaryPath, $DestinationPath)
    }
    Assert-OwnerOnlyAcl -Path $DestinationPath
}

Assert-RegularSecretFile -Path $envPath -AllowMissing
Assert-RegularSecretFile -Path $backup -AllowMissing
if (Test-Path -LiteralPath $envPath) {
    Protect-OwnerOnlyFile -Path $envPath
}
if (Test-Path -LiteralPath $backup) {
    Protect-OwnerOnlyFile -Path $backup
}

if (-not (Test-Path -LiteralPath $envPath)) {
    if (-not (Test-Path -LiteralPath $examplePath)) {
        throw "Missing .env.example; cannot initialize local configuration."
    }
    $temporary = New-SecretTemporaryPath -DestinationPath $envPath
    try {
        Copy-ToOwnerOnlyFile -SourcePath $examplePath -DestinationPath $temporary
        Install-OwnerOnlyFile -TemporaryPath $temporary -DestinationPath $envPath
    }
    finally {
        if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary -Force }
    }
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

    $backupTemporary = New-SecretTemporaryPath -DestinationPath $backup
    $envTemporary = New-SecretTemporaryPath -DestinationPath $envPath
    try {
        Copy-ToOwnerOnlyFile -SourcePath $envPath -DestinationPath $backupTemporary
        Write-OwnerOnlyLines -Path $envTemporary -Lines $newLines
        Install-OwnerOnlyFile -TemporaryPath $backupTemporary -DestinationPath $backup
        Install-OwnerOnlyFile -TemporaryPath $envTemporary -DestinationPath $envPath
    }
    finally {
        if (Test-Path -LiteralPath $backupTemporary) { Remove-Item -LiteralPath $backupTemporary -Force }
        if (Test-Path -LiteralPath $envTemporary) { Remove-Item -LiteralPath $envTemporary -Force }
    }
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
