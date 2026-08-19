# macOS setup

Tested on Apple Silicon and Intel, macOS 12 and later.

## 1. Prerequisites

```bash
brew install node
brew install --cask android-platform-tools   # provides adb
```

Check:

```bash
node --version     # 18+
adb version
claude --version
```

`adb` is auto-detected at `/opt/homebrew/bin/adb`, `/usr/local/bin/adb`, and
`~/Library/Android/sdk/platform-tools/adb` even if it is not on `PATH`.

## 2. Install the daemon

```bash
cd host
npm install
npm run build
node dist/index.js doctor
```

## 3. Grant Accessibility permission — do not skip this

macOS refuses synthetic keyboard events from an app without Accessibility
permission, and it does so **silently**: `osascript` succeeds, nothing happens.

The permission belongs to whichever app *hosts* the daemon process, not to
`node`. If you launch it from Terminal, Terminal needs the permission; from
iTerm, iTerm does.

1. *System Settings → Privacy & Security → Accessibility*
2. Add Terminal (or iTerm), and switch it **on**
3. **Quit and reopen the terminal app** — the permission is only picked up on
   process start

`doctor` probes this at startup and prints a warning if the probe fails. The
daemon also logs a clear error the first time a key injection is refused.

> If you later move the daemon under `launchd` (step 7), the permission has to
> be granted to the launchd-spawned process, which is fiddly. Using the `tmux`
> route sidesteps Accessibility entirely.

## 4. Run it

```bash
node dist/index.js --port 8766
```

Give the Mac a different port from the Windows machine. Over USB the phone
reaches every host at `127.0.0.1`, so the **port is how it tells them apart**.
Set it permanently in `config.json` at
`~/Library/Application Support/coltdeck/config.json`.

## 5. Hooks

```bash
node dist/index.js install-hooks
```

Restart any running Claude Code session.

## 6. Choose a route

### tmux (recommended)

```bash
brew install tmux
tmux new -s claude claude
```

The daemon auto-detects the session named `claude` and uses `tmux send-keys`.
This needs no Accessibility permission, does not care which window is focused,
and cannot mis-deliver a prompt into the wrong app.

Change the session name with `claude.tmuxTarget`. You can also target a specific
pane: `"claude:0.1"`.

### keyboard

Focuses your terminal and types. Set the app name:

```jsonc
"terminal": { "app": "Terminal" }   // or "iTerm2", "Ghostty", "WezTerm", "Alacritty"
```

The app name must match what AppleScript knows the application as — the name
shown in the menu bar. `activate` is tried first, then a System Events process
search.

## 7. Run it automatically at login

Create `~/Library/LaunchAgents/com.coltstreamdeck.host.plist`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN"
  "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>Label</key>
    <string>com.coltstreamdeck.host</string>
    <key>ProgramArguments</key>
    <array>
        <string>/opt/homebrew/bin/node</string>
        <string>/Users/YOU/coltstreamdeck/host/dist/index.js</string>
        <string>--port</string>
        <string>8766</string>
    </array>
    <key>RunAtLoad</key>
    <true/>
    <key>KeepAlive</key>
    <true/>
    <key>StandardOutPath</key>
    <string>/tmp/coltdeck.log</string>
    <key>StandardErrorPath</key>
    <string>/tmp/coltdeck.err</string>
</dict>
</plist>
```

```bash
launchctl load ~/Library/LaunchAgents/com.coltstreamdeck.host.plist
```

Adjust the node path — `/usr/local/bin/node` on Intel, or whatever `which node`
reports. Note the Accessibility caveat in step 3: under launchd, prefer the
`tmux` route.

## 8. USB notes

macOS needs no driver for adb. If `adb devices` shows nothing:

```bash
adb kill-server && adb start-server
adb devices -l
```

An S7 shows as `unauthorized` until you accept the **Allow USB debugging**
dialog on the phone. The daemon logs this explicitly rather than sitting there
silently.
