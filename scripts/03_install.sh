#!/bin/bash
# Install the latest ChemTV build on the TV and make it the active screensaver.
# Usage: ./03_install.sh <TV_IP>
set -e
TV_IP="${1:?Usage: ./03_install.sh <TV_IP>}"
T="$TV_IP:5555"
REPO="RingThe0ry/chemtv"
PKG="dev.chemtv.screensaver"
DREAM="$PKG/dev.chemtv.ChemDreamService"
DIR="$(cd "$(dirname "$0")" && pwd)"

if ! command -v gh >/dev/null 2>&1; then
  echo "Installing GitHub CLI (gh) via Homebrew..."
  HOMEBREW_NO_INSTALL_CLEANUP=1 brew install gh || true
fi
if ! gh auth status >/dev/null 2>&1; then
  echo "Sign in to GitHub once (choose GitHub.com, HTTPS, login with a web browser):"
  gh auth login
fi

echo "Downloading latest build..."
gh release download latest -R "$REPO" -p chemtv.apk -D "$DIR" --clobber

adb connect "$T" >/dev/null
adb -s "$T" get-state >/dev/null || { echo "Can't reach TV at $T"; exit 1; }

echo "Installing..."
if ! out=$(adb -s "$T" install -r "$DIR/chemtv.apk" 2>&1); then
  echo "$out"
  if echo "$out" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then
    adb -s "$T" uninstall "$PKG" && adb -s "$T" install "$DIR/chemtv.apk"
  else
    exit 1
  fi
fi

echo "Setting ChemTV as the screensaver..."
adb -s "$T" shell settings put secure screensaver_enabled 1
adb -s "$T" shell settings put secure screensaver_components "$DREAM"
adb -s "$T" shell settings put secure screensaver_default_component "$DREAM" || true
echo "Active screensaver: $(adb -s "$T" shell settings get secure screensaver_components)"

echo "Opening a preview on the TV (OK = refresh feed, Right = next paper, Back = exit)..."
adb -s "$T" shell am start -n "$PKG/dev.chemtv.MainActivity" >/dev/null
echo "Done."
