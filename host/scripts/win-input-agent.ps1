<#
    Colt Deck - Windows input agent.

    Long-lived helper started once by the host daemon. Reads one JSON command
    per line on stdin and writes one JSON result per line on stdout, so the
    daemon pays the Add-Type compilation cost a single time instead of on every
    button press.

    Commands (all objects, "op" selects the operation):
      {"id":1,"op":"ping"}
      {"id":2,"op":"hotkey","chords":[{"mods":[17,16],"key":80}],"repeat":1,"delayMs":0}
      {"id":3,"op":"text","text":"hello"}
      {"id":4,"op":"clipSet","text":"hello"}
      {"id":5,"op":"clipGet"}
      {"id":6,"op":"media","vk":179}
      {"id":7,"op":"focus","match":"Windows Terminal"}
      {"id":8,"op":"focusProcess","process":"WindowsTerminal"}

    Results: {"id":1,"ok":true,"value":...} or {"id":1,"ok":false,"error":"..."}
#>

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::InputEncoding = [System.Text.Encoding]::UTF8

$source = @'
using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;

public static class ColtInput
{
    [StructLayout(LayoutKind.Sequential)]
    public struct KEYBDINPUT { public ushort wVk; public ushort wScan; public uint dwFlags; public uint time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Sequential)]
    public struct MOUSEINPUT { public int dx; public int dy; public uint mouseData; public uint dwFlags; public uint time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Sequential)]
    public struct HARDWAREINPUT { public uint uMsg; public ushort wParamL; public ushort wParamH; }

    [StructLayout(LayoutKind.Explicit)]
    public struct INPUTUNION
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    public struct INPUT { public uint type; public INPUTUNION u; }

    const uint INPUT_KEYBOARD = 1;
    const uint KEYEVENTF_KEYUP = 0x0002;
    const uint KEYEVENTF_UNICODE = 0x0004;
    const uint KEYEVENTF_EXTENDEDKEY = 0x0001;

    [DllImport("user32.dll", SetLastError = true)]
    static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    static extern IntPtr GetForegroundWindow();

    [DllImport("user32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    static extern bool SetForegroundWindow(IntPtr hWnd);

    [DllImport("user32.dll")]
    static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);

    [DllImport("user32.dll")]
    static extern bool IsIconic(IntPtr hWnd);

    [DllImport("user32.dll")]
    static extern bool IsWindowVisible(IntPtr hWnd);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    static extern int GetWindowTextW(IntPtr hWnd, StringBuilder lpString, int nMaxCount);

    delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);

    [DllImport("user32.dll")]
    static extern bool EnumWindows(EnumWindowsProc lpEnumFunc, IntPtr lParam);

    [DllImport("user32.dll")]
    static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint lpdwProcessId);

    [DllImport("kernel32.dll")]
    static extern uint GetCurrentThreadId();

    [DllImport("user32.dll")]
    static extern bool AttachThreadInput(uint idAttach, uint idAttachTo, bool fAttach);

    // Extended keys need the extended-key flag or the OS maps them to the numpad.
    static bool IsExtended(ushort vk)
    {
        switch (vk)
        {
            case 0x21: case 0x22: case 0x23: case 0x24:            // page up/down, end, home
            case 0x25: case 0x26: case 0x27: case 0x28:            // arrows
            case 0x2D: case 0x2E:                                   // insert, delete
            case 0x5B: case 0x5C:                                   // left/right win
            case 0xA5:                                              // right alt
            case 0xAD: case 0xAE: case 0xAF:                        // volume keys
            case 0xB0: case 0xB1: case 0xB2: case 0xB3:             // media keys
                return true;
            default:
                return false;
        }
    }

    static INPUT KeyInput(ushort vk, bool up)
    {
        INPUT i = new INPUT();
        i.type = INPUT_KEYBOARD;
        i.u.ki.wVk = vk;
        i.u.ki.wScan = 0;
        i.u.ki.dwFlags = (up ? KEYEVENTF_KEYUP : 0) | (IsExtended(vk) ? KEYEVENTF_EXTENDEDKEY : 0);
        i.u.ki.time = 0;
        i.u.ki.dwExtraInfo = IntPtr.Zero;
        return i;
    }

    static INPUT UnicodeInput(ushort ch, bool up)
    {
        INPUT i = new INPUT();
        i.type = INPUT_KEYBOARD;
        i.u.ki.wVk = 0;
        i.u.ki.wScan = ch;
        i.u.ki.dwFlags = KEYEVENTF_UNICODE | (up ? KEYEVENTF_KEYUP : 0);
        i.u.ki.time = 0;
        i.u.ki.dwExtraInfo = IntPtr.Zero;
        return i;
    }

    static void Send(INPUT[] inputs)
    {
        if (inputs.Length == 0) return;
        uint sent = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf(typeof(INPUT)));
        if (sent != inputs.Length)
            throw new InvalidOperationException("SendInput delivered " + sent + " of " + inputs.Length + " events (error " + Marshal.GetLastWin32Error() + ")");
    }

    /// <summary>Press modifiers, tap the key, release modifiers in reverse order.</summary>
    public static void Chord(ushort[] mods, ushort key)
    {
        int n = mods.Length * 2 + (key == 0 ? 0 : 2);
        INPUT[] seq = new INPUT[n];
        int p = 0;
        for (int i = 0; i < mods.Length; i++) seq[p++] = KeyInput(mods[i], false);
        if (key != 0)
        {
            seq[p++] = KeyInput(key, false);
            seq[p++] = KeyInput(key, true);
        }
        for (int i = mods.Length - 1; i >= 0; i--) seq[p++] = KeyInput(mods[i], true);
        Send(seq);
    }

    public static void TypeText(string text)
    {
        if (string.IsNullOrEmpty(text)) return;
        // Chunk so a very long prompt does not overflow the input queue.
        const int chunk = 256;
        for (int start = 0; start < text.Length; start += chunk)
        {
            int len = Math.Min(chunk, text.Length - start);
            System.Collections.Generic.List<INPUT> seq = new System.Collections.Generic.List<INPUT>(len * 2);
            for (int i = 0; i < len; i++)
            {
                char c = text[start + i];
                if (c == '\r') continue;            // CRLF collapses to the '\n' branch
                if (c == '\n')
                {
                    seq.Add(KeyInput(0x0D, false));
                    seq.Add(KeyInput(0x0D, true));
                }
                else
                {
                    seq.Add(UnicodeInput((ushort)c, false));
                    seq.Add(UnicodeInput((ushort)c, true));
                }
            }
            Send(seq.ToArray());
        }
    }

    static bool ForceForeground(IntPtr hWnd)
    {
        if (hWnd == IntPtr.Zero) return false;
        if (IsIconic(hWnd)) ShowWindow(hWnd, 9 /* SW_RESTORE */);
        if (SetForegroundWindow(hWnd)) return true;

        // Windows blocks focus steals unless the calling thread shares an input
        // queue with the current foreground window.
        uint fgPid;
        IntPtr fg = GetForegroundWindow();
        uint fgThread = GetWindowThreadProcessId(fg, out fgPid);
        uint self = GetCurrentThreadId();
        bool attached = AttachThreadInput(self, fgThread, true);
        bool ok = SetForegroundWindow(hWnd);
        if (attached) AttachThreadInput(self, fgThread, false);
        return ok;
    }

    public static bool FocusByTitle(string needle)
    {
        IntPtr found = IntPtr.Zero;
        EnumWindows(delegate (IntPtr h, IntPtr l)
        {
            if (!IsWindowVisible(h)) return true;
            StringBuilder sb = new StringBuilder(512);
            if (GetWindowTextW(h, sb, sb.Capacity) == 0) return true;
            string title = sb.ToString();
            if (title.IndexOf(needle, StringComparison.OrdinalIgnoreCase) >= 0)
            {
                found = h;
                return false;
            }
            return true;
        }, IntPtr.Zero);
        return ForceForeground(found);
    }

    public static bool FocusByProcess(string name)
    {
        Process[] procs = Process.GetProcessesByName(name);
        foreach (Process p in procs)
        {
            if (p.MainWindowHandle != IntPtr.Zero) return ForceForeground(p.MainWindowHandle);
        }
        return false;
    }

    public static string ForegroundTitle()
    {
        StringBuilder sb = new StringBuilder(512);
        GetWindowTextW(GetForegroundWindow(), sb, sb.Capacity);
        return sb.ToString();
    }
}
'@

Add-Type -TypeDefinition $source -Language CSharp | Out-Null

function Write-Result($id, $ok, $value, $err) {
    $obj = [ordered]@{ id = $id; ok = $ok }
    if ($ok) { $obj['value'] = $value } else { $obj['error'] = "$err" }
    [Console]::Out.WriteLine(($obj | ConvertTo-Json -Compress -Depth 5))
    [Console]::Out.Flush()
}

# Announce readiness so the daemon knows Add-Type finished compiling.
Write-Result 0 $true 'ready' $null

while ($true) {
    $line = [Console]::In.ReadLine()
    if ($null -eq $line) { break }
    if ($line.Trim().Length -eq 0) { continue }

    $id = 0
    try {
        $cmd = $line | ConvertFrom-Json
        if ($null -ne $cmd.id) { $id = $cmd.id }

        switch ($cmd.op) {
            'ping' { Write-Result $id $true 'pong' $null }

            'hotkey' {
                $repeat = 1
                if ($cmd.repeat -and $cmd.repeat -gt 1) { $repeat = [int]$cmd.repeat }
                for ($r = 0; $r -lt $repeat; $r++) {
                    foreach ($chord in @($cmd.chords)) {
                        $mods = @()
                        if ($null -ne $chord.mods) { $mods = @($chord.mods | ForEach-Object { [uint16]$_ }) }
                        $key = 0
                        if ($null -ne $chord.key) { $key = [uint16]$chord.key }
                        [ColtInput]::Chord([uint16[]]$mods, [uint16]$key)
                        if ($cmd.delayMs -and $cmd.delayMs -gt 0) { Start-Sleep -Milliseconds ([int]$cmd.delayMs) }
                    }
                }
                Write-Result $id $true $null $null
            }

            'text' {
                [ColtInput]::TypeText([string]$cmd.text)
                Write-Result $id $true $null $null
            }

            'clipSet' {
                Set-Clipboard -Value ([string]$cmd.text)
                Write-Result $id $true $null $null
            }

            'clipGet' {
                $v = Get-Clipboard -Raw
                if ($null -eq $v) { $v = '' }
                Write-Result $id $true $v $null
            }

            'media' {
                [ColtInput]::Chord([uint16[]]@(), [uint16]$cmd.vk)
                Write-Result $id $true $null $null
            }

            'focus' {
                $ok = [ColtInput]::FocusByTitle([string]$cmd.match)
                Write-Result $id $true $ok $null
            }

            'focusProcess' {
                $ok = [ColtInput]::FocusByProcess([string]$cmd.process)
                Write-Result $id $true $ok $null
            }

            'foreground' {
                Write-Result $id $true ([ColtInput]::ForegroundTitle()) $null
            }

            default { Write-Result $id $false $null "unknown op: $($cmd.op)" }
        }
    }
    catch {
        Write-Result $id $false $null $_.Exception.Message
    }
}
