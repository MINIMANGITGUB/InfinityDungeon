# Offers the current build to the desktop launcher WITHOUT publishing anything: a local release list.
#   .\local.ps1 [-Notes "- what changed"]
# Remove %LOCALAPPDATA%\InfinityDungeon\local-releases.json to go back to GitHub releases. Keep this file ASCII-only.
param([string]$NotesFile = "", [string]$Data = "$env:LOCALAPPDATA\InfinityDungeon")
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding($false)
$root = Split-Path $PSScriptRoot -Parent
if (-not $NotesFile) { $NotesFile = Join-Path $root 'CHANGES.md' }
$notes = [IO.File]::ReadAllText($NotesFile, $utf8)
$version = (Select-String -Path (Join-Path $root 'mod\gradle.properties') -Pattern '^mod_version=(.+)$').Matches[0].Groups[1].Value.Trim()
& (Join-Path $PSScriptRoot 'pack.ps1')
$out = Join-Path $root 'dist\local'
New-Item -ItemType Directory -Force $out, $Data | Out-Null
$zip = Join-Path $out 'InfinityDungeon.zip'
if (Test-Path $zip) { Remove-Item $zip }
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$pack = Join-Path $root 'dist\pack'
$z = [IO.Compression.ZipFile]::Open($zip, 'Create')
try {
    foreach ($f in Get-ChildItem $pack -File -Recurse) {
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($z, $f.FullName, $f.FullName.Substring($pack.Length + 1).Replace('\', '/')) | Out-Null
    }
} finally { $z.Dispose() }
$release = [ordered]@{
    tag_name = "v$version"; name = "Infinity Dungeon $version"; body = $notes; published_at = (Get-Date -Format s)
    assets = @([ordered]@{ name = 'InfinityDungeon.zip'; browser_download_url = (New-Object Uri $zip).AbsoluteUri; size = (Get-Item $zip).Length })
}
[IO.File]::WriteAllText("$Data\local-releases.json", "[$($release | ConvertTo-Json -Depth 5)]", $utf8)
"Local release $version ready for the launcher"
