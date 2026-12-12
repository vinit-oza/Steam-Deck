using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Storage;

namespace DeskDeck.Companion;

/// <summary>
/// Performs actions as the signed-in user with normal rights. Keyboard input goes to whatever window
/// is active, through SendInput, so Windows' own rules (UIPI, secure desktop, lock screen) still apply.
/// Results describe what Windows accepted, not what the target app did.
/// </summary>
internal sealed class WindowsExecutor(IDeckStore store, MediaController? media = null, PcStatusSource? status = null) : IActionExecutor
{
    public ActionResult Execute(DeckAction action) => action switch
    {
        HotkeyAction h => SendCombo(h.Combo),
        // Prefer the media session (reaches YouTube in a background browser tab); fall back to media keys.
        MediaAction m => media?.Run(m.Key) ?? SendMedia(m.Key),
        SeekAction k => media?.Seek(k.Seconds) ?? ActionResult.Failed("Nothing is playing on the PC."),
        VolumeSetAction v => SetVolume(v.Level),
        BrightnessSetAction b => SetBrightness(b.Percent),
        LaunchAction l => Launch(l.AppId),
        OpenUrlAction u => OpenUrl(u.Url),
        MicToggleAction => ToggleMic(status),
        _ => ActionResult.Failed("Unsupported action"),
    };

    private static ActionResult SendCombo(KeyCombo combo)
    {
        var fg = Foreground.Current();
        if (fg.Elevated == true && !Foreground.SelfElevated)
            return ActionResult.Blocked($"{fg.Describe()} runs as administrator, so Windows blocks keys from DeskDeck. Not sent.");

        var inputs = new List<Native.INPUT>();
        var mods = new List<(ushort vk, bool ext)>();
        if (combo.Mods.HasFlag(Modifiers.Ctrl)) mods.Add((KeyCombo.VK_CONTROL, false));
        if (combo.Mods.HasFlag(Modifiers.Alt)) mods.Add((KeyCombo.VK_MENU, false));
        if (combo.Mods.HasFlag(Modifiers.Shift)) mods.Add((KeyCombo.VK_SHIFT, false));
        if (combo.Mods.HasFlag(Modifiers.Win)) mods.Add((KeyCombo.VK_LWIN, true));
        foreach (var m in mods) inputs.Add(Native.Key(m.vk, m.ext, up: false));
        inputs.Add(Native.Key(combo.Vk, combo.Extended, up: false));
        inputs.Add(Native.Key(combo.Vk, combo.Extended, up: true));
        for (int i = mods.Count - 1; i >= 0; i--) inputs.Add(Native.Key(mods[i].vk, mods[i].ext, up: true));

        var err = Native.Send(inputs);
        if (err != null) return ActionResult.Failed($"Windows didn't accept the keys ({err}). The PC may be locked or showing a secure screen.");
        var where = fg.Hwnd == IntPtr.Zero ? "Windows (no active window)" : fg.Describe();
        var note = fg.Elevated == null && !Foreground.SelfElevated ? " If that app runs as administrator, Windows may ignore it." : "";
        return ActionResult.Sent($"Sent {combo} to {where}.{note}");
    }

    private static ActionResult SendMedia(MediaKey key)
    {
        var vk = ActionParser.MediaVk(key);
        var err = Native.Send([Native.Key(vk, true, false), Native.Key(vk, true, true)]);
        if (err != null) return ActionResult.Failed($"Windows didn't accept the media key ({err}).");
        return ActionResult.Sent($"Sent media key {key} to Windows.");
    }

    private ActionResult SetVolume(float level)
    {
        var err = AudioController.SetLevel(level);
        // Report the new level right away, so the phone's slider doesn't jump back to the old one.
        status?.VolumeChangedByUs();
        return err == null ? ActionResult.Sent($"PC volume set to {Math.Round(level * 100)}%.") : ActionResult.Failed(err);
    }

    private int _brightnessWanted = -1;
    private int _brightnessBusy;
    private bool? _brightnessWorks;

    /// <summary>
    /// Monitors take a tenth of a second or more per brightness change (DDC/CI), so while a slider moves only
    /// the newest value is applied, on a background thread; older ones are skipped instead of piling up.
    /// </summary>
    private ActionResult SetBrightness(int percent)
    {
        percent = Math.Clamp(percent, 0, 100);
        if (_brightnessWorks == null)
        {
            var n = BrightnessController.Set(percent);
            _brightnessWorks = n > 0;
            if (n > 0) status?.BrightnessSetByUs(percent);
        }
        else if (_brightnessWorks == true)
        {
            Volatile.Write(ref _brightnessWanted, percent);
            status?.BrightnessSetByUs(percent);
            if (Interlocked.Exchange(ref _brightnessBusy, 1) == 0) _ = Task.Run(ApplyBrightness);
        }
        return _brightnessWorks == true
            ? ActionResult.Sent($"Brightness change to {percent}% sent to the display.")
            : ActionResult.Failed("No display on this PC lets Windows change its brightness. External monitors need DDC/CI turned on in their own menu.");
    }

    private void ApplyBrightness()
    {
        try
        {
            while (true)
            {
                var want = Interlocked.Exchange(ref _brightnessWanted, -1);
                if (want < 0) break;
                if (BrightnessController.Set(want) == 0) _brightnessWorks = null; // display went away; check again next time
            }
        }
        finally
        {
            Volatile.Write(ref _brightnessBusy, 0);
            // A value may have arrived just as the loop ended.
            if (Volatile.Read(ref _brightnessWanted) >= 0 && Interlocked.Exchange(ref _brightnessBusy, 1) == 0) _ = Task.Run(ApplyBrightness);
        }
    }

    private static ActionResult OpenUrl(Uri url)
    {
        // UrlRules already guarantees an http(s) address; the default browser opens it.
        try
        {
            using var p = Process.Start(new ProcessStartInfo(url.AbsoluteUri) { UseShellExecute = true });
            return ActionResult.Started($"Opened {url.Host} in the PC's browser.");
        }
        catch (Win32Exception e)
        {
            return ActionResult.Failed($"Windows couldn't open {url.Host}: {e.Message}");
        }
    }

    private static ActionResult ToggleMic(PcStatusSource? status)
    {
        var (muted, error) = MicController.Toggle();
        if (error != null) return ActionResult.Failed(error);
        if (muted != null) status?.MicChangedByUs(muted.Value);
        return muted == true
            ? new ActionResult("sent", "PC microphone is now MUTED (checked with Windows).")
            : new ActionResult("sent", "PC microphone is now ON (checked with Windows).");
    }

    private ActionResult Launch(string appId)
    {
        var app = store.FindApp(appId);
        if (app == null) return ActionResult.Failed("That app isn't in this PC's allowed list anymore. Pick another in Edit mode.");
        if (!File.Exists(app.Path)) return ActionResult.Failed($"{app.Name} wasn't found at {app.Path}.");
        try
        {
            using var p = Process.Start(new ProcessStartInfo(app.Path)
            {
                UseShellExecute = true,
                WorkingDirectory = Path.GetDirectoryName(app.Path) ?? "",
            });
            return ActionResult.Started($"Windows started {app.Name}.");
        }
        catch (Win32Exception e)
        {
            return ActionResult.Failed($"Windows couldn't start {app.Name}: {e.Message}");
        }
    }

    private sealed record Foreground(IntPtr Hwnd, string Title, string Process, bool? Elevated)
    {
        public static readonly bool SelfElevated = IsElevated(Environment.ProcessId) == true;

        public string Describe()
        {
            var t = Title.Length > 50 ? Title[..50] + "…" : Title;
            return string.IsNullOrWhiteSpace(t) ? Process : $"{Process} ({t})";
        }

        public static Foreground Current()
        {
            var h = Native.GetForegroundWindow();
            if (h == IntPtr.Zero) return new(h, "", "", null);
            var sb = new StringBuilder(256);
            Native.GetWindowText(h, sb, sb.Capacity);
            Native.GetWindowThreadProcessId(h, out uint pid);
            string name;
            try { using var p = System.Diagnostics.Process.GetProcessById((int)pid); name = p.ProcessName; }
            catch { name = "the active app"; }
            return new(h, sb.ToString(), name, IsElevated((int)pid));
        }

        private static bool? IsElevated(int pid)
        {
            var hp = Native.OpenProcess(0x1000 /* QUERY_LIMITED_INFORMATION */, false, (uint)pid);
            if (hp == IntPtr.Zero) return null;
            try
            {
                if (!Native.OpenProcessToken(hp, 0x0008 /* TOKEN_QUERY */, out var tok)) return null;
                try
                {
                    return Native.GetTokenInformation(tok, 20 /* TokenElevation */, out int elevated, 4, out _) ? elevated != 0 : null;
                }
                finally { Native.CloseHandle(tok); }
            }
            finally { Native.CloseHandle(hp); }
        }
    }
}

internal static class Native
{
    private const uint INPUT_KEYBOARD = 1, KEYEVENTF_EXTENDEDKEY = 1, KEYEVENTF_KEYUP = 2;

    [StructLayout(LayoutKind.Sequential)]
    public struct INPUT { public uint type; public InputUnion U; }

    [StructLayout(LayoutKind.Explicit)]
    public struct InputUnion { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }

    [StructLayout(LayoutKind.Sequential)]
    public struct MOUSEINPUT { public int dx, dy; public uint mouseData, dwFlags, time; public IntPtr dwExtraInfo; }

    [StructLayout(LayoutKind.Sequential)]
    public struct KEYBDINPUT { public ushort wVk, wScan; public uint dwFlags, time; public IntPtr dwExtraInfo; }

    public static INPUT Key(ushort vk, bool extended, bool up) => new()
    {
        type = INPUT_KEYBOARD,
        U = new InputUnion
        {
            ki = new KEYBDINPUT
            {
                wVk = vk,
                wScan = (ushort)MapVirtualKey(vk, 0),
                dwFlags = (extended ? KEYEVENTF_EXTENDEDKEY : 0) | (up ? KEYEVENTF_KEYUP : 0),
            },
        },
    };

    /// <returns>null on success, otherwise an error description.</returns>
    public static string? Send(IList<INPUT> inputs)
    {
        var arr = inputs.ToArray();
        uint n = SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
        if (n == arr.Length) return null;
        int err = Marshal.GetLastWin32Error();
        return err == 0 ? $"{n} of {arr.Length} events accepted" : new Win32Exception(err).Message;
    }

    [DllImport("user32.dll", SetLastError = true)] private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);
    [DllImport("user32.dll")] private static extern uint MapVirtualKey(uint uCode, uint uMapType);
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int GetWindowText(IntPtr hWnd, StringBuilder text, int count);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
    [DllImport("kernel32.dll", SetLastError = true)] public static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);
    [DllImport("advapi32.dll", SetLastError = true)] public static extern bool OpenProcessToken(IntPtr process, uint access, out IntPtr token);
    [DllImport("advapi32.dll", SetLastError = true)] public static extern bool GetTokenInformation(IntPtr token, int cls, out int info, int len, out int retLen);
    [DllImport("kernel32.dll")] public static extern bool CloseHandle(IntPtr h);
}
