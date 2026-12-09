# Publishes a new game version to GitHub Releases for the launcher.
#   .\release.ps1 -Version 0.2 -NotesFile notes.txt [-DryRun]
# -DryRun builds and packs everything but does not publish. Needs GitHub CLI (gh auth login) to publish.
# Keep this file ASCII-only.
param(
    [Parameter(Mandatory = $true)][string]$Version,
    [string]$Notes = "", [string]$NotesFile = "", [string]$Config, [switch]$SkipBuild, [switch]$DryRun
)
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding($false)
if (-not $Config) { $Config = Join-Path $PSScriptRoot 'launcher.config.json' }
$Config = (Resolve-Path $Config).Path
$base = Split-Path $Config -Parent
$cfg = [IO.File]::ReadAllText($Config, $utf8) | ConvertFrom-Json
if ($Version -notmatch '^\d+(\.\d+)*$') { throw "Version must look like 0.2 or 1.4.1" }
if ($NotesFile) { $Notes = [IO.File]::ReadAllText((Resolve-Path $NotesFile).Path, $utf8) }
if (-not $Notes.Trim()) { throw 'Describe the changes: -Notes "- ..." or -NotesFile file' }
function Expand($p) {
    $p = [Environment]::ExpandEnvironmentVariables($p.Replace('%DESKTOP%', [Environment]::GetFolderPath('Desktop')))
    if (-not [IO.Path]::IsPathRooted($p)) { $p = Join-Path $base $p }
    return $p
}

$gh = $null
if (-not $DryRun) {
    $gh = (Get-Command gh -ErrorAction SilentlyContinue).Source
    if (-not $gh) { $gh = "$env:ProgramFiles\GitHub CLI\gh.exe" }
    if (-not (Test-Path $gh)) { throw "GitHub CLI not found: winget install GitHub.cli, then gh auth login" }
}

# 1. build the game (command from the config), then check that the files are fresh
$start = Get-Date
if ($cfg.buildCommand -and -not $SkipBuild) {
    Push-Location $base
    try {
        $ErrorActionPreference = 'Continue'   # engines write warnings to stderr
        cmd /c $cfg.buildCommand
        $ErrorActionPreference = 'Stop'
        if ($LASTEXITCODE -ne 0) { throw "buildCommand failed with code $LASTEXITCODE" }
    } finally { Pop-Location }
}
if (-not $cfg.files) { throw "config: 'files' is empty - list the files or folders of the game build" }
$items = @(foreach ($f in $cfg.files) { Get-Item (Expand $f) })
if ($cfg.buildCommand -and -not $SkipBuild -and -not ($items | Where-Object { -not $_.PSIsContainer -and $_.LastWriteTime -ge $start })) {
    if (-not ($items | Where-Object { $_.PSIsContainer })) { throw "buildCommand did not update any of the listed files" }
}

# 2. pack: files go to the zip root, folders contribute their contents
$tmp = Join-Path $env:TEMP "release_$($cfg.dataFolder)"
if (Test-Path $tmp) { Remove-Item $tmp -Recurse -Force }
New-Item -ItemType Directory $tmp | Out-Null
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$zip = Join-Path $tmp $cfg.asset
$z = [IO.Compression.ZipFile]::Open($zip, 'Create')
$names = @()
try {
    foreach ($it in $items) {
        if ($it.PSIsContainer) {
            foreach ($f in Get-ChildItem $it.FullName -File -Recurse) { $names += , @($f.FullName, $f.FullName.Substring($it.FullName.TrimEnd('\').Length + 1).Replace('\', '/')) }
        } else { $names += , @($it.FullName, $it.Name) }
    }
    foreach ($n in $names) { [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $n[0], $n[1], 'Optimal') | Out-Null }
} finally { $z.Dispose() }
if (-not ($names | Where-Object { $_[1] -eq $cfg.exe.Replace('\', '/') })) { throw "The zip has no '$($cfg.exe)' - check 'files' and 'exe' in the config" }
$launcher = Join-Path $tmp "$($cfg.launcherName).exe"
& (Join-Path $PSScriptRoot 'build.ps1') -Config $Config -OutFile $launcher | Out-Null
"Packed $($names.Count) file(s):"; $names | ForEach-Object { "  $($_[1])" }

if ($DryRun) { "Dry run, nothing published. Result: $tmp"; return }

# 3. publish
$nf = Join-Path $tmp 'notes.md'; [IO.File]::WriteAllText($nf, $Notes, $utf8)
& $gh release create "v$Version" $zip $launcher --repo $cfg.repo --title "$($cfg.title) $Version" --notes-file $nf
if ($LASTEXITCODE -ne 0) { throw "gh: release was not created" }
Remove-Item $tmp -Recurse -Force
"Published $Version. Players will be offered the update."
