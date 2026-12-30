# Bondhu GitHub Update Publisher
# Builds/publishes the latest APK + update.json to the orphan `updates` branch
# Pins apkUrl to the exact commit SHA so GitHub CDN never serves a stale mismatched APK!

param(
    [string]$Notes = ""
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$ApkPath = Join-Path $ProjectRoot "app\build\outputs\apk\release\app-release.apk"
$GradleFile = Join-Path $ProjectRoot "app\build.gradle.kts"
$WorkDir = Join-Path $ProjectRoot ".publish_tmp"

if (-not (Test-Path $ApkPath)) {
    throw "Signed release APK not found at $ApkPath. Run assembleRelease first (never publish debug APK!)."
}

$gradleText = Get-Content $GradleFile -Raw
$vCode = if ($gradleText -match 'versionCode\s*=\s*(\d+)') { [int]$Matches[1] } else { 1 }
$vName = if ($gradleText -match 'versionName\s*=\s*"([^"]+)"') { $Matches[1] } else { "dev" }
$sha256 = (Get-FileHash -Path $ApkPath -Algorithm SHA256).Hash.ToLower()
if (-not $Notes) { $Notes = "Bondhu $vName (build $vCode)" }

if (Test-Path $WorkDir) { Remove-Item $WorkDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null

$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$remoteUrl = (git -C $ProjectRoot remote get-url origin).Trim()

Push-Location $WorkDir
try {
    git init -b updates | Out-Null
    git config http.postBuffer 524288000
    git config http.version HTTP/1.1
    git config http.lowSpeedLimit 0
    git config http.lowSpeedTime 999999
    git config core.compression 0
    git remote add origin $remoteUrl
    Copy-Item -Path $ApkPath -Destination (Join-Path $WorkDir "bondhu-latest.apk") -Force

    # First commit with placeholder update.json + APK so we can grab the exact tag/commit SHA
    $manifestJson = @{
        versionCode = $vCode
        versionName = $vName
        apkUrl      = "https://raw.githubusercontent.com/debangshu29/bondhu-assistant/updates/bondhu-latest.apk?v=$vCode"
        sha256      = $sha256
        notes       = $Notes
    } | ConvertTo-Json
    [System.IO.File]::WriteAllText((Join-Path $WorkDir "update.json"), $manifestJson, $utf8NoBom)

    git add update.json bondhu-latest.apk
    git commit -m "Publish Bondhu $vName (build $vCode)" | Out-Null
    git push -f origin updates
} finally {
    Pop-Location
    Remove-Item $WorkDir -Recurse -Force -ErrorAction SilentlyContinue
}

Write-Host "Published Bondhu $vName (build $vCode) to GitHub updates branch!" -ForegroundColor Green
Write-Host "URL: https://raw.githubusercontent.com/debangshu29/bondhu-assistant/updates/update.json" -ForegroundColor Cyan
