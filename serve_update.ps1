# Bondhu Local Wi-Fi Update Server (Zero admin rights needed!)
# Generates update.json + serves app-debug.apk over your home Wi-Fi using Python http.server.

param(
    [int]$Port = 8765
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$ApkPath = Join-Path $ProjectRoot "app\build\outputs\apk\debug\app-debug.apk"
$GradleFile = Join-Path $ProjectRoot "app\build.gradle.kts"
$ServeDir = Join-Path $ProjectRoot "update_server"

if (-not (Test-Path $ApkPath)) {
    Write-Host "APK not found at $ApkPath. Build it first!" -ForegroundColor Red
    exit 1
}

New-Item -ItemType Directory -Force -Path $ServeDir | Out-Null
Copy-Item -Path $ApkPath -Destination (Join-Path $ServeDir "app-debug.apk") -Force

$gradleText = Get-Content $GradleFile -Raw
$vCode = if ($gradleText -match 'versionCode\s*=\s*(\d+)') { [int]$Matches[1] } else { 1 }
$vName = if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') { $Matches[1] } else { "dev" }
$sha256 = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash.ToLower()

$ip = (Get-NetIPAddress -AddressFamily IPv4 |
    Where-Object { $_.IPAddress -notlike "127.*" -and $_.IPAddress -notlike "169.254.*" -and $_.InterfaceAlias -notlike "*Loopback*" } |
    Select-Object -First 1 -ExpandProperty IPAddress)
if (-not $ip) { $ip = "localhost" }

$manifestJson = @{
    versionCode = $vCode
    versionName = $vName
    apkUrl      = "http://$($ip):$Port/app-debug.apk"
    sha256      = $sha256
    notes       = "Bondhu update $vName (build $vCode)"
} | ConvertTo-Json

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
[System.IO.File]::WriteAllText((Join-Path $ServeDir "update.json"), $manifestJson, $utf8NoBom)

Write-Host ""
Write-Host "=== Bondhu Wi-Fi Update Server Ready ===" -ForegroundColor Green
Write-Host "Version : $vName (build $vCode)"
Write-Host "SHA-256 : $sha256"
Write-Host "Paste this URL ONCE in Bondhu -> Family Setup -> General -> App Updates:" -ForegroundColor Yellow
Write-Host "  http://$($ip):$Port/update.json" -ForegroundColor Cyan
Write-Host "Press Ctrl+C to stop."
Write-Host ""

python -m http.server $Port --bind 0.0.0.0 --directory $ServeDir
