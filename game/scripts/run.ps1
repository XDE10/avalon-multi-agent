$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$repoRoot = Split-Path -Parent $root
. (Join-Path $repoRoot 'scripts/load_env.ps1')
New-Item -ItemType Directory -Force -Path (Join-Path $root 'bin') | Out-Null
$javaFiles = @(Get-ChildItem (Join-Path $root 'src/avalon') -Filter '*.java' | ForEach-Object { $_.FullName })
& javac --release 17 -encoding UTF-8 -d (Join-Path $root 'bin') @javaFiles
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
$port = if ($args.Count -gt 0) { $args[0] } else { '8765' }
& java '-Dfile.encoding=UTF-8' "-Davalon.web=$(Join-Path $root 'web')" "-Davalon.personas.file=$(Join-Path $root 'config/roommates.json')" -cp (Join-Path $root 'bin') avalon.Server $port
