#!/usr/bin/env bash
set -euo pipefail

APK_PATH="${1:-$(dirname "$0")/LanLink-debug.apk}"
PKG="com.lanlink.offline"
ACTIVITY="com.lanlink.MainActivity"

if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: APK not found at $APK_PATH"
  exit 1
fi

# Collect all online wired (USB) and wireless (IP:port) ADB devices
mapfile -t DEVICES < <(adb devices | awk 'NR>1 && $2=="device" {print $1}')

if [[ ${#DEVICES[@]} -eq 0 ]]; then
  echo "No wired or wireless ADB devices detected."
  echo "  • Wired: Plug in via USB and accept the USB Debugging prompt."
  echo "  • Wireless: Run 'adb pair <IP>:<PAIR_PORT> <CODE>' then 'adb connect <IP>:<PORT>'."
  exit 1
fi

echo "Installing $APK_PATH onto ${#DEVICES[@]} device(s): ${DEVICES[*]}"
for SERIAL in "${DEVICES[@]}"; do
  echo "→ [$SERIAL] Installing..."
  adb -s "$SERIAL" install -r -g "$APK_PATH"
  echo "→ [$SERIAL] Launching LanLink..."
  adb -s "$SERIAL" shell am start -n "$PKG/$ACTIVITY" >/dev/null
done

echo "Done! Installed and launched LanLink on all ${#DEVICES[@]} connected device(s)."
