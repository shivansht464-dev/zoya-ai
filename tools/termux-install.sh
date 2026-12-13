#!/data/data/com.termux/files/usr/bin/bash
# Zoya AI installer for Termux (installs over wireless ADB, so Play Protect
# stays ON). Usage: bash termux-install.sh
set -e
command -v adb >/dev/null || { echo "adb install ho raha hai..."; pkg install -y android-tools; }
APK_URL=$(curl -sL https://api.github.com/repos/shivansht464-dev/zoya-ai/releases/tags/zoya-latest \
  | grep -o '"browser_download_url": *"[^"]*\.apk"' | sed 's/.*"\(https[^"]*\)"/\1/' | sort -V | tail -1)
[ -n "$APK_URL" ] || { echo "APK link nahi mila"; exit 1; }

if ! adb devices | grep -q "device$"; then
  echo ""
  echo "== Pairing (sirf pehli baar) =="
  echo "Settings > Developer options > Wireless debugging > 'Pair device with pairing code'"
  read -p "Pairing wala port (jaise 37123): " PPORT
  read -p "6 digit pairing code: " PCODE
  adb pair "localhost:$PPORT" "$PCODE"
  echo ""
  echo "Ab Wireless debugging screen par upar 'IP address & Port' mein jo port hai (pairing wala nahi)"
  read -p "Wo port: " CPORT
  adb connect "localhost:$CPORT"
fi

echo "Zoya download ho rahi hai: $APK_URL"
curl -L -o "$HOME/zoya.apk" "$APK_URL"
echo "Install ho rahi hai..."
adb install -r "$HOME/zoya.apk"
echo ""
echo "Ho gaya! Zoya kholo > Settings > '1. Accessibility ON karo'."
