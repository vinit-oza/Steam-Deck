using System.Management;
using System.Runtime.InteropServices;

namespace DeskDeck.Companion;

/// <summary>
/// Screen brightness. Laptop/tablet built-in screens use Windows' WMI brightness API; external monitors
/// use DDC/CI, which only works if the monitor supports it and has it turned on in its own menu.
/// </summary>
internal static class BrightnessController
{
    /// <summary>Current brightness (0–100) of the first display that reports it, or null if none can.</summary>
    public static int? Read()
    {
        try
        {
            using var s = new ManagementObjectSearcher(@"root\WMI", "SELECT CurrentBrightness FROM WmiMonitorBrightness");
            foreach (ManagementObject o in s.Get()) using (o) return Convert.ToInt32(o["CurrentBrightness"]);
        }
        catch (Exception) { /* no built-in display */ }
        int? found = null;
        ForEachPhysicalMonitor(h =>
        {
            if (found == null && GetMonitorBrightness(h, out var min, out var cur, out var max) && max > min)
                found = (int)Math.Round(100.0 * (cur - min) / (max - min));
        });
        return found;
    }

    /// <returns>How many displays accepted the change.</returns>
    public static int Set(int percent)
    {
        percent = Math.Clamp(percent, 0, 100);
        int changed = 0;
        try
        {
            using var s = new ManagementObjectSearcher(@"root\WMI", "SELECT * FROM WmiMonitorBrightnessMethods");
            foreach (ManagementObject o in s.Get())
                using (o) { o.InvokeMethod("WmiSetBrightness", [1u, (byte)percent]); changed++; }
        }
        catch (Exception) { /* no built-in display */ }
        ForEachPhysicalMonitor(h =>
        {
            if (GetMonitorBrightness(h, out var min, out _, out var max) && max > min
                && SetMonitorBrightness(h, (uint)(min + (max - min) * percent / 100.0))) changed++;
        });
        return changed;
    }

    private static void ForEachPhysicalMonitor(Action<IntPtr> f)
    {
        var monitors = new List<IntPtr>();
        EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, (h, _, _, _) => { monitors.Add(h); return true; }, IntPtr.Zero);
        foreach (var hmon in monitors)
        {
            if (!GetNumberOfPhysicalMonitorsFromHMONITOR(hmon, out var n) || n == 0) continue;
            var arr = new PHYSICAL_MONITOR[n];
            if (!GetPhysicalMonitorsFromHMONITOR(hmon, n, arr)) continue;
            try { foreach (var pm in arr) f(pm.hPhysicalMonitor); }
            finally { DestroyPhysicalMonitors(n, arr); }
        }
    }

    private delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdc, IntPtr rect, IntPtr data);

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct PHYSICAL_MONITOR
    {
        public IntPtr hPhysicalMonitor;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string szPhysicalMonitorDescription;
    }

    [DllImport("user32.dll")] private static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr clip, MonitorEnumProc proc, IntPtr data);
    [DllImport("dxva2.dll", SetLastError = true)] private static extern bool GetNumberOfPhysicalMonitorsFromHMONITOR(IntPtr hMonitor, out uint count);
    [DllImport("dxva2.dll", SetLastError = true)] private static extern bool GetPhysicalMonitorsFromHMONITOR(IntPtr hMonitor, uint count, [Out] PHYSICAL_MONITOR[] monitors);
    [DllImport("dxva2.dll", SetLastError = true)] private static extern bool DestroyPhysicalMonitors(uint count, PHYSICAL_MONITOR[] monitors);
    [DllImport("dxva2.dll", SetLastError = true)] private static extern bool GetMonitorBrightness(IntPtr h, out uint min, out uint cur, out uint max);
    [DllImport("dxva2.dll", SetLastError = true)] private static extern bool SetMonitorBrightness(IntPtr h, uint value);
}
