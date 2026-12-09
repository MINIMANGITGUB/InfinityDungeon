# Builds the launcher exe with the C# compiler that ships with Windows.
#   powershell -ExecutionPolicy Bypass -File build.ps1 [-Config launcher.config.json] [-OutFile x.exe] [-Test]
# Keep this file ASCII-only.
param([string]$Config, [string]$OutFile, [switch]$Test)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$utf8 = New-Object System.Text.UTF8Encoding($false)
if (-not $Config) { $Config = Join-Path $PSScriptRoot 'launcher.config.json' }
$Config = (Resolve-Path $Config).Path
$base = Split-Path $Config -Parent
$cfg = [IO.File]::ReadAllText($Config, $utf8) | ConvertFrom-Json
foreach ($k in 'title', 'repo', 'asset', 'exe', 'dataFolder', 'launcherName') { if (-not $cfg.$k) { throw "config: '$k' is empty" } }
if ($cfg.repo -notmatch '^[\w.-]+/[\w.-]+$') { throw "config: repo must look like owner/name" }
if ($cfg.asset -notmatch '^[A-Za-z0-9._-]+.zip$') { throw "config: asset must be a .zip name in latin letters (GitHub renames others)" }

function Expand($p) { [Environment]::ExpandEnvironmentVariables($p.Replace('%DESKTOP%', [Environment]::GetFolderPath('Desktop'))) }
# ui and font: copied next to this script by setup.ps1; inside the library they live in other modules
function Find-Dir($local, $lib) {
    foreach ($d in (Join-Path $PSScriptRoot $local), (Join-Path $PSScriptRoot $lib)) { if (Test-Path $d) { return (Resolve-Path $d).Path } }
    throw "Folder '$local' not found next to build.ps1"
}
$ui = Find-Dir 'ui' '..\..\assets\LauncherUI'
$font = Find-Dir 'font' '..\..\fonts\PicoFont\dist'

if (-not $OutFile) {
    $dir = $cfg.outDir; if (-not $dir) { $dir = '%DESKTOP%' }
    $OutFile = Join-Path (Expand $dir) "$($cfg.launcherName).exe"
}
New-Item -ItemType Directory -Force (Split-Path $OutFile -Parent) | Out-Null

$res = @("/resource:$Config,config.json", "/resource:$ui\layout.json,layout.json", "/resource:$font\pico.png,pico.png", "/resource:$font\pico.json,pico.json")
foreach ($s in Get-ChildItem "$ui\sprites" -Filter *.png) { $res += "/resource:$($s.FullName),sprite.$($s.Name)" }

# icon: any png of the game -> ico with several sizes
$extra = @()
$icoPath = $null
if ($cfg.icon) {
    $png = Expand $cfg.icon; if (-not [IO.Path]::IsPathRooted($png)) { $png = Join-Path $base $png }
    $src = [Drawing.Image]::FromFile((Resolve-Path $png).Path)
    $pngs = @()
    foreach ($s in 256, 48, 32, 16) {
        $bmp = New-Object Drawing.Bitmap $s, $s
        $g = [Drawing.Graphics]::FromImage($bmp)
        $g.InterpolationMode = 'NearestNeighbor'; $g.PixelOffsetMode = 'Half'
        $g.DrawImage($src, 0, 0, $s, $s); $g.Dispose()
        $ms = New-Object IO.MemoryStream; $bmp.Save($ms, [Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
        $pngs += , @($s, $ms.ToArray())
    }
    $src.Dispose()
    $ico = New-Object IO.MemoryStream; $w = New-Object IO.BinaryWriter $ico
    $w.Write([UInt16]0); $w.Write([UInt16]1); $w.Write([UInt16]$pngs.Count)
    $off = 6 + 16 * $pngs.Count
    foreach ($p in $pngs) {
        $s = $p[0]; $d = $p[1]
        $w.Write([byte]($s % 256)); $w.Write([byte]($s % 256)); $w.Write([byte]0); $w.Write([byte]0)
        $w.Write([UInt16]1); $w.Write([UInt16]32); $w.Write([UInt32]$d.Length); $w.Write([UInt32]$off)
        $off += $d.Length
    }
    foreach ($p in $pngs) { $w.Write([byte[]]$p[1]) }
    $icoPath = Join-Path $env:TEMP "launcher_$PID.ico"
    [IO.File]::WriteAllBytes($icoPath, $ico.ToArray())
    $extra += "/win32icon:$icoPath"
}
$target = 'winexe'
if ($Test) { $target = 'exe'; $extra += '/define:TEST' }

$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
& $csc /nologo "/target:$target" /optimize+ /codepage:65001 "/out:$OutFile" @extra @res `
    /r:System.Web.Extensions.dll /r:System.IO.Compression.dll /r:System.IO.Compression.FileSystem.dll `
    /r:System.Windows.Forms.dll /r:System.Drawing.dll (Join-Path $PSScriptRoot 'Launcher.cs') (Join-Path $PSScriptRoot 'Minecraft.cs')
$code = $LASTEXITCODE
if ($icoPath) { Remove-Item $icoPath }
if ($code -ne 0) { throw "csc failed" }
"Built: $OutFile"
