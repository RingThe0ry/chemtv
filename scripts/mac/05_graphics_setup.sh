#!/bin/bash
# One-time setup for the ChemTV graphics helper on this Mac.
set -e
H="$HOME/.chemtv"; mkdir -p "$H"
PLIST="$HOME/Library/LaunchAgents/com.chemtv.graphics.plist"

command -v gh >/dev/null || HOMEBREW_NO_INSTALL_CLEANUP=1 brew install gh
gh auth status >/dev/null 2>&1 || gh auth login
gh auth setup-git

if [ ! -d "$H/repo/.git" ]; then
  gh repo clone RingThe0ry/chemtv "$H/repo" -- --depth 20
else
  git -C "$H/repo" pull -q --rebase origin main
fi

PY="$(command -v python3)"
mkdir -p "$HOME/Library/LaunchAgents"
cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>com.chemtv.graphics</string>
  <key>ProgramArguments</key>
  <array><string>$PY</string><string>$H/repo/scripts/mac/chemtv_graphics.py</string></array>
  <key>StartInterval</key><integer>7200</integer>
  <key>RunAtLoad</key><true/>
  <key>EnvironmentVariables</key>
  <dict><key>PATH</key><string>/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin</string></dict>
  <key>StandardOutPath</key><string>$H/launchd.log</string>
  <key>StandardErrorPath</key><string>$H/launchd.log</string>
</dict>
</plist>
EOF

echo
echo ">>> In Chrome, turn on: View > Developer > Allow JavaScript from Apple Events"
read -r -p ">>> Press Enter once that's on... "
open -a "Google Chrome"; sleep 3

echo "First run (macOS may ask to let Terminal control Google Chrome: click OK)..."
"$PY" "$H/repo/scripts/mac/chemtv_graphics.py"

launchctl unload "$PLIST" 2>/dev/null || true
launchctl load "$PLIST"
echo
echo "Installed. It runs every 2 hours while Chrome is open. Log: $H/graphics.log"
