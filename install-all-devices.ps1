param(
    [string]$ApkPath = (Join-Path $PSScriptRoot "LanLink-debug.apk")
)

$ErrorActionPreference = "Stop"
$Package = "com.lanlink.offline"
$Activity = "com.lanlink.MainActivity"

if (-not (Test-Path $ApkPath)) {
    Write-Error "APK not found at $ApkPath"
    exit 1
}

$devices = adb devices | Select-Object -Skip 1 | ForEach-Object {
    if ($_ -match '^(\S+)\s+device$') { $Matches[1] }
}

if (-not $devices -or $devices.Count -eq 0) {
    Write-Host "No wired or wireless ADB devices detected." -ForegroundColor Yellow
    Write-Host "  - Wired: Plug in via USB and accept the USB Debugging prompt."
    Write-Host "  - Wireless: Run 'adb pair <IP>:<PAIR_PORT> <CODE>' then 'adb connect <IP>:<PORT>'."
    exit 1
}

Write-Host "Installing $ApkPath onto $($devices.Count) device(s): $($devices -join ', ')"
foreach ($serial in $devices) {
    Write-Host "-> [$serial] Installing..."
    adb -s $serial install -r -g $ApkPath
    Write-Host "-> [$serial] Launching LanLink..."
    adb -s $serial shell am start -n "$Package/$Activity" | Out-Null
}

Write-Host "Done! Installed and launched LanLink on all $($devices.Count) connected device(s)." -ForegroundColor Green
