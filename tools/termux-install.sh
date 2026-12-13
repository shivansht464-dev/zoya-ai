#!/data/data/com.termux/files/usr/bin/bash
# Zoya AI installer for Termux (installs over wireless ADB, so Play Protect
# stays ON). Usage: bash termux-install.sh
set -e
APK_URL="https://github.com/shivansht464-dev/zoya-ai/releases/download/zoya-latest/Zoya-AI-1.7-9-run81.apk"
command -v adb >/dev/null || { echo "adb install ho raha hai..."; pkg install -y android-tools; }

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

echo "Zoya download ho rahi hai..."
curl -L -o "$HOME/zoya.apk" "$APK_URL"
echo "Install ho rahi hai..."
adb install -r "$HOME/zoya.apk"
echo ""
echo "Ho gaya! Zoya kholo > Settings > '1. Accessibility ON karo'."
