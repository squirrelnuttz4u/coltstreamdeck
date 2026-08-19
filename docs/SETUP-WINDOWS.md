# Windows setup

Tested against Windows 10 and 11, PowerShell 5.1 (the one that ships with
Windows) and PowerShell 7.

## 1. Prerequisites

| Thing | Why | Check |
|---|---|---|
| Node 18+ | Runs the daemon | `node --version` |
| Android platform-tools | `adb`, for the USB path | `adb version` |
| Claude Code | The thing you're controlling | `claude --version` |
| Samsung USB driver | Windows needs it to see an S7 | Device Manager |

### Installing adb

Either download [platform-tools][pt] and unzip it somewhere permanent (e.g.
`C:\platform-tools`), then add that folder to `PATH`, or:

```powershell
winget install Google.PlatformTools
```

The daemon also auto-detects adb at these locations even if it is not on `PATH`:

- `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`
- `%ProgramFiles%\platform-tools\adb.exe`
- `C:\platform-tools\adb.exe`

Failing that, set `adb.path` in `config.json`.

[pt]: https://developer.android.com/tools/releases/platform-tools

### Samsung driver

Windows often enumerates a Galaxy S7 as a media device with no ADB interface.
Install the [Samsung USB Driver for Mobile Phones][samsung], then confirm the
phone appears under *Device Manager → Android Device → Android Composite ADB
Interface*.

[samsung]: https://developer.samsung.com/android-usb-driver

## 2. Install the daemon

```powershell
cd host
npm install
npm run build
node dist\index.js doctor
```

`doctor` should report a path for `adb`, `claude`, and `input backend windows ok`.
The first `input backend` check is what proves the PowerShell helper compiled;
if it fails, see [Troubleshooting](TROUBLESHOOTING.md#windows-input-agent).

## 3. Run it

```powershell
node dist\index.js
```

Leave this window open. It prints the pairing token you need on the phone.

If your Mac is also on `8765`, leave Windows on the default and give the Mac
`8766` — the phone tells the two machines apart by port over USB.

## 4. Hooks

```powershell
node dist\index.js install-hooks
```

On Windows the generated hook command wraps in `cmd /c` so the port can be
passed through the environment, since the `VAR=value cmd` prefix form is not
valid in `cmd`.

Restart any running Claude Code session afterwards.

## 5. Which terminal is Claude Code in?

The `keyboard` route needs to know which window to focus. Set `claude.terminal`
in `config.json`:

```jsonc
"terminal": { "app": "WindowsTerminal" }        // by process name
"terminal": { "match": "Claude" }               // by window-title substring
```

`app` is matched against the process name with `.exe` stripped, and falls back
to a title search. Common values: `WindowsTerminal`, `powershell`, `cmd`,
`WezTerm`, `alacritty`.

To check what the daemon currently sees as the foreground window:

```powershell
node dist\index.js doctor
```

The `input backend` line reports it.

### Prefer tmux if you can

Keystroke injection is inherently a bit fragile — it depends on the right window
being focused. If you run Claude Code inside WSL, tmux is much more reliable:

```bash
wsl
tmux new -s claude claude
```

The daemon detects `wsl.exe` and drives `wsl tmux send-keys` automatically. Set
`claude.route` to `tmux` to pin it.

## 6. Run it automatically at login

Create a shortcut in `shell:startup` (Win+R → `shell:startup`) pointing at:

```
"C:\Program Files\nodejs\node.exe" "C:\path\to\coltstreamdeck\host\dist\index.js"
```

Set *Run* to *Minimised* in the shortcut properties.

For a windowless service, use [NSSM](https://nssm.cc/):

```powershell
nssm install ColtDeck "C:\Program Files\nodejs\node.exe" "C:\path\to\host\dist\index.js"
nssm set ColtDeck AppDirectory "C:\path\to\host"
nssm start ColtDeck
```

> A service runs in session 0 and **cannot** inject keystrokes into your desktop
> session. Under NSSM, use the `tmux` or `headless` routes, or the `shell` and
> `git` actions — all of which work fine without desktop access. If you want
> hotkeys and the `keyboard` route, use the startup shortcut instead.

## 7. Firewall

Not needed for USB — loopback traffic never touches the firewall. Only if you
run with `--lan` will Windows prompt to allow Node through, and you should allow
it on **private networks only**.
