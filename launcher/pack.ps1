# Builds the mod and fills dist/pack: what the launcher unpacks into game/. Keep this file ASCII-only.
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding($false)
$root = Split-Path $PSScriptRoot -Parent
$mod = Join-Path $root 'mod'
$props = @{}
foreach ($line in Get-Content (Join-Path $mod 'gradle.properties')) { if ($line -match '^([\w.]+)=(.*)$') { $props[$Matches[1]] = $Matches[2].Trim() } }
if (-not $env:JAVA_HOME -or $env:JAVA_HOME -notmatch '25') { $env:JAVA_HOME = (Get-ChildItem "$env:ProgramFiles\Java" -Directory -Filter 'jdk-25*' | Select-Object -Last 1).FullName }
Push-Location $mod
try {
    $ErrorActionPreference = 'Continue'
    & .\gradlew.bat build -q --console=plain
    $ErrorActionPreference = 'Stop'
    if ($LASTEXITCODE -ne 0) { throw "mod build failed" }
} finally { Pop-Location }

$pack = Join-Path $root 'dist\pack'
if (Test-Path $pack) { Remove-Item $pack -Recurse -Force }
New-Item -ItemType Directory -Force "$pack\mods" | Out-Null
Copy-Item (Join-Path $mod "build\libs\infdungeon-$($props.mod_version).jar") "$pack\mods"

$api = $props.fabric_api_version
$enc = $api.Replace('+', '%2B')
$url = "https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/$enc/fabric-api-$enc.jar"
[Net.ServicePointManager]::SecurityProtocol = 'Tls12'
$sha = (New-Object Net.WebClient).DownloadString("$url.sha1").Trim()
$json = [ordered]@{
    mc = $props.minecraft_version
    loader = $props.loader_version
    mods = @([ordered]@{ file = "fabric-api-$api.jar"; url = $url; sha1 = $sha },
        [ordered]@{ file = 'effortlessbuilding-fabric-26.3-4.3.jar'; url = 'https://cdn.modrinth.com/data/DYtfQEYj/versions/R8eAP63A/effortlessbuilding-fabric-26.3-4.3.jar'; sha1 = '358ce2e85f0b53369bf48f044451fc062f85d0a0' })
    # Golden Days (beta 1.7.3 textures and sounds) by PoeticRainbow, downloaded from Modrinth by the launcher
    resourcepacks = @([ordered]@{ file = 'golden-days.zip'; url = 'https://cdn.modrinth.com/data/BFzJ6aQL/versions/NuAGXyft/golden-days-base-16.8-%5B1.20-to-26.4%5D.zip'; sha1 = 'c00349c0115bf8192d12b1ef4945679a735989ae' })
    enable = @('programmer_art', 'file/golden-days.zip')
    jvm = @('-Didg.autoplay=true')
    options = @('lang:ru_ru', 'onboardAccessibility:false', 'tutorialStep:none', 'skipMultiplayerWarning:true', 'gamma:0.8')
}
[IO.File]::WriteAllText("$pack\pack.json", ($json | ConvertTo-Json -Depth 5), $utf8)
"Packed $($props.mod_version)"
