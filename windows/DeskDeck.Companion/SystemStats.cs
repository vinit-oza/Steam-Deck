using System.Net.NetworkInformation;
using System.Runtime.InteropServices;
using System.Text.Json.Nodes;
using DeskDeck.Core.Server;
using Microsoft.Win32;

namespace DeskDeck.Companion;

/// <summary>
/// CPU, memory, GPU, disk and network numbers for the phone's stats page, read from the same Windows
/// sources Task Manager uses (system times, memory status, the "GPU Engine" performance counters, DXGI).
/// Only sampled while a phone shows the page. No admin rights, no drivers, so no temperatures.
/// </summary>
internal sealed class SystemStats : IStatsSource, IDisposable
{
    private readonly object _lock = new();
    private readonly string _cpuName;
    private readonly int _baseMhz;
    private readonly List<Adapter> _adapters;
    private IntPtr _query;
    private IntPtr _gpuEngine, _gpuMem, _cpuPerf;
    private long _idle, _kernel, _user;
    private long _rx, _tx, _netAt;
    private JsonObject? _ramInfo;
    private JsonArray _topApps = [];
    private int _tick;

    private sealed record Adapter(string Name, long Luid, long Vram);

    public SystemStats()
    {
        using var k = Registry.LocalMachine.OpenSubKey(@"HARDWARE\DESCRIPTION\System\CentralProcessor\0");
        _cpuName = (k?.GetValue("ProcessorNameString") as string)?.Trim() ?? "CPU";
        _baseMhz = k?.GetValue("~MHz") is int mhz ? mhz : 0;
        _adapters = Dxgi.Adapters();
    }

    public JsonObject Snapshot()
    {
        lock (_lock)
        {
            EnsureQuery();
            if (_query != IntPtr.Zero) PdhCollectQueryData(_query);
            var o = new JsonObject
            {
                ["cpu"] = Cpu(),
                ["ram"] = Ram(),
                ["topApps"] = TopApps(),
                ["gpus"] = Gpus(),
                ["disks"] = Disks(),
                ["net"] = Net(),
                ["uptime"] = Environment.TickCount64 / 1000,
            };
            return o;
        }
    }

    private JsonObject Cpu()
    {
        GetSystemTimes(out var idle, out var kernel, out var user);
        long di = idle - _idle, dk = kernel - _kernel, du = user - _user;
        bool first = _kernel == 0;
        _idle = idle; _kernel = kernel; _user = user;
        double load = first || dk + du == 0 ? 0 : Math.Clamp(100.0 * (dk + du - di) / (dk + du), 0, 100);
        var o = new JsonObject { ["name"] = _cpuName, ["load"] = Math.Round(load, 1), ["threads"] = Environment.ProcessorCount };
        // "% Processor Performance" is the current clock relative to the base clock (turbo goes above 100).
        if (_baseMhz > 0 && _cpuPerf != IntPtr.Zero && PdhGetFormattedCounterValue(_cpuPerf, PDH_FMT_DOUBLE, IntPtr.Zero, out var v) == 0 && v.CStatus == 0)
            o["mhz"] = (int)Math.Round(_baseMhz * v.Value / 100);
        return o;
    }

    private JsonObject Ram()
    {
        var m = new MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf<MEMORYSTATUSEX>() };
        if (!GlobalMemoryStatusEx(ref m)) return new JsonObject();
        var o = new JsonObject
        {
            ["used"] = (long)(m.ullTotalPhys - m.ullAvailPhys), ["total"] = (long)m.ullTotalPhys, ["available"] = (long)m.ullAvailPhys,
        };
        // Same "Committed" and "Cached" numbers Task Manager shows.
        var pi = new PERFORMANCE_INFORMATION { cb = (uint)Marshal.SizeOf<PERFORMANCE_INFORMATION>() };
        if (K32GetPerformanceInfo(ref pi, pi.cb))
        {
            long page = (long)pi.PageSize;
            o["committed"] = (long)pi.CommitTotal * page;
            o["commitLimit"] = (long)pi.CommitLimit * page;
            o["cached"] = (long)pi.SystemCache * page;
            o["processes"] = (int)pi.ProcessCount;
        }
        _ramInfo ??= RamHardware();
        foreach (var kv in _ramInfo) o[kv.Key] = kv.Value?.DeepClone();
        return o;
    }

    /// <summary>Memory type, speed and slots from the firmware tables (read once).</summary>
    private static JsonObject RamHardware()
    {
        var o = new JsonObject();
        try
        {
            int sticks = 0; long speed = 0; int type = 0;
            using (var q = new System.Management.ManagementObjectSearcher("SELECT ConfiguredClockSpeed, Speed, SMBIOSMemoryType FROM Win32_PhysicalMemory"))
            foreach (var mo in q.Get())
            {
                using (mo)
                {
                    sticks++;
                    var sp = Convert.ToInt64(mo["ConfiguredClockSpeed"] ?? mo["Speed"] ?? 0L);
                    if (sp > speed) speed = sp;
                    if (mo["SMBIOSMemoryType"] is { } t) type = Convert.ToInt32(t);
                }
            }
            int slots = 0;
            using (var q = new System.Management.ManagementObjectSearcher("SELECT MemoryDevices FROM Win32_PhysicalMemoryArray"))
            foreach (var mo in q.Get()) using (mo) slots += Convert.ToInt32(mo["MemoryDevices"] ?? 0);
            if (speed > 0) o["speed"] = speed;
            var name = type switch { 20 => "DDR", 21 => "DDR2", 24 => "DDR3", 26 => "DDR4", 27 => "LPDDR", 28 => "LPDDR2", 29 => "LPDDR3", 30 => "LPDDR4", 34 => "DDR5", 35 => "LPDDR5", _ => null };
            if (name != null) o["type"] = name;
            if (sticks > 0) o["sticks"] = sticks;
            if (slots >= sticks && slots > 0) o["slots"] = slots;
        }
        catch (Exception) { /* WMI unavailable: leave the hardware line out */ }
        return o;
    }

    /// <summary>Apps using the most memory, with all of an app's processes added up (refreshed every few seconds).</summary>
    private JsonArray TopApps()
    {
        if (_tick++ % 3 != 0) return (JsonArray)_topApps.DeepClone();
        var byName = new Dictionary<string, long>(StringComparer.OrdinalIgnoreCase);
        foreach (var p in System.Diagnostics.Process.GetProcesses())
        {
            using (p)
            {
                try
                {
                    if (p.Id <= 4) continue; // Idle and System
                    byName[p.ProcessName] = byName.GetValueOrDefault(p.ProcessName) + p.WorkingSet64;
                }
                catch (Exception) { }
            }
        }
        _topApps = new JsonArray(byName.Where(kv => kv.Key is not ("Memory Compression" or "Registry" or "Secure System"))
            .OrderByDescending(kv => kv.Value).Take(8)
            .Select(kv => (JsonNode)new JsonObject { ["name"] = kv.Key, ["bytes"] = kv.Value }).ToArray());
        return (JsonArray)_topApps.DeepClone();
    }

    private JsonArray Gpus()
    {
        var load = new Dictionary<long, Dictionary<string, double>>();
        foreach (var (name, value) in Array(_gpuEngine))
        {
            // pid_1234_luid_0x00000000_0x0000C2E5_phys_0_eng_0_engtype_3D
            var luid = ParseLuid(name);
            var et = name.LastIndexOf("engtype_", StringComparison.Ordinal);
            if (luid == null || et < 0) continue;
            var type = name[(et + 8)..];
            if (!load.TryGetValue(luid.Value, out var byType)) load[luid.Value] = byType = [];
            byType[type] = byType.GetValueOrDefault(type) + value;
        }
        var mem = new Dictionary<long, double>();
        foreach (var (name, value) in Array(_gpuMem))
            if (ParseLuid(name) is long l) mem[l] = mem.GetValueOrDefault(l) + value;

        var arr = new JsonArray();
        foreach (var a in _adapters)
        {
            var o = new JsonObject { ["name"] = a.Name, ["memTotal"] = a.Vram };
            if (load.TryGetValue(a.Luid, out var t)) o["load"] = Math.Round(Math.Clamp(t.Values.DefaultIfEmpty(0).Max(), 0, 100), 1);
            if (mem.TryGetValue(a.Luid, out var used)) o["memUsed"] = (long)used;
            arr.Add(o);
        }
        return arr;
    }

    private static long? ParseLuid(string instance)
    {
        var i = instance.IndexOf("luid_0x", StringComparison.Ordinal);
        if (i < 0 || instance.Length < i + 26) return null;
        try
        {
            var high = Convert.ToUInt32(instance.Substring(i + 7, 8), 16);
            var low = Convert.ToUInt32(instance.Substring(i + 18, 8), 16);
            return ((long)high << 32) | low;
        }
        catch (FormatException) { return null; }
    }

    private static JsonArray Disks()
    {
        var arr = new JsonArray();
        foreach (var d in DriveInfo.GetDrives())
        {
            try
            {
                if (d.DriveType != DriveType.Fixed || !d.IsReady) continue;
                var label = string.IsNullOrWhiteSpace(d.VolumeLabel) ? d.Name.TrimEnd('\\') : $"{d.VolumeLabel} ({d.Name.TrimEnd('\\')})";
                arr.Add(new JsonObject { ["name"] = label, ["used"] = d.TotalSize - d.TotalFreeSpace, ["total"] = d.TotalSize });
            }
            catch (IOException) { }
            if (arr.Count >= 4) break;
        }
        return arr;
    }

    private JsonObject Net()
    {
        long rx = 0, tx = 0;
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            try { var s = ni.GetIPStatistics(); rx += s.BytesReceived; tx += s.BytesSent; } catch (NetworkInformationException) { }
        }
        var now = Environment.TickCount64;
        var o = new JsonObject();
        if (_netAt != 0 && now > _netAt)
        {
            double sec = (now - _netAt) / 1000.0;
            o["down"] = (long)Math.Max(0, (rx - _rx) / sec);
            o["up"] = (long)Math.Max(0, (tx - _tx) / sec);
        }
        _rx = rx; _tx = tx; _netAt = now;
        return o;
    }

    private void EnsureQuery()
    {
        if (_query != IntPtr.Zero) return;
        if (PdhOpenQuery(null, IntPtr.Zero, out _query) != 0) { _query = IntPtr.Zero; return; }
        PdhAddEnglishCounter(_query, @"\GPU Engine(*)\Utilization Percentage", IntPtr.Zero, out _gpuEngine);
        PdhAddEnglishCounter(_query, @"\GPU Adapter Memory(*)\Dedicated Usage", IntPtr.Zero, out _gpuMem);
        PdhAddEnglishCounter(_query, @"\Processor Information(_Total)\% Processor Performance", IntPtr.Zero, out _cpuPerf);
        PdhCollectQueryData(_query); // rate counters need two samples
    }

    private static List<(string, double)> Array(IntPtr counter)
    {
        var list = new List<(string, double)>();
        if (counter == IntPtr.Zero) return list;
        uint size = 0, count = 0;
        int r = PdhGetFormattedCounterArray(counter, PDH_FMT_DOUBLE | PDH_FMT_NOCAP100, ref size, ref count, IntPtr.Zero);
        if (r != PDH_MORE_DATA || size == 0) return list;
        var buf = Marshal.AllocHGlobal((int)size);
        try
        {
            if (PdhGetFormattedCounterArray(counter, PDH_FMT_DOUBLE | PDH_FMT_NOCAP100, ref size, ref count, buf) != 0) return list;
            int stride = Marshal.SizeOf<PDH_FMT_COUNTERVALUE_ITEM>();
            for (int i = 0; i < count; i++)
            {
                var item = Marshal.PtrToStructure<PDH_FMT_COUNTERVALUE_ITEM>(buf + i * stride);
                if (item.Value.CStatus != 0) continue;
                list.Add((Marshal.PtrToStringUni(item.Name) ?? "", item.Value.Value));
            }
        }
        finally { Marshal.FreeHGlobal(buf); }
        return list;
    }

    public void Dispose()
    {
        lock (_lock) { if (_query != IntPtr.Zero) { PdhCloseQuery(_query); _query = IntPtr.Zero; } }
    }

    // ---- Win32 ----
    private const uint PDH_FMT_DOUBLE = 0x00000200, PDH_FMT_NOCAP100 = 0x00008000;
    private const int PDH_MORE_DATA = unchecked((int)0x800007D2);

    [StructLayout(LayoutKind.Sequential)]
    private struct PDH_FMT_COUNTERVALUE { public uint CStatus; public double Value; }

    [StructLayout(LayoutKind.Sequential)]
    private struct PDH_FMT_COUNTERVALUE_ITEM { public IntPtr Name; public PDH_FMT_COUNTERVALUE Value; }

    [StructLayout(LayoutKind.Sequential)]
    private struct MEMORYSTATUSEX
    {
        public uint dwLength, dwMemoryLoad;
        public ulong ullTotalPhys, ullAvailPhys, ullTotalPageFile, ullAvailPageFile, ullTotalVirtual, ullAvailVirtual, ullAvailExtendedVirtual;
    }

    [DllImport("pdh.dll", CharSet = CharSet.Unicode)] private static extern int PdhOpenQuery(string? source, IntPtr user, out IntPtr query);
    [DllImport("pdh.dll", CharSet = CharSet.Unicode)] private static extern int PdhAddEnglishCounter(IntPtr query, string path, IntPtr user, out IntPtr counter);
    [DllImport("pdh.dll")] private static extern int PdhCollectQueryData(IntPtr query);
    [DllImport("pdh.dll")] private static extern int PdhCloseQuery(IntPtr query);
    [DllImport("pdh.dll", CharSet = CharSet.Unicode)] private static extern int PdhGetFormattedCounterArray(IntPtr counter, uint format, ref uint size, ref uint count, IntPtr items);
    [DllImport("pdh.dll")] private static extern int PdhGetFormattedCounterValue(IntPtr counter, uint format, IntPtr type, out PDH_FMT_COUNTERVALUE value);
    [DllImport("kernel32.dll", SetLastError = true)] private static extern bool GetSystemTimes(out long idle, out long kernel, out long user);
    [DllImport("kernel32.dll", SetLastError = true)] private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX m);
    [DllImport("kernel32.dll", SetLastError = true)] private static extern bool K32GetPerformanceInfo(ref PERFORMANCE_INFORMATION pi, uint cb);

    [StructLayout(LayoutKind.Sequential)]
    private struct PERFORMANCE_INFORMATION
    {
        public uint cb;
        public nuint CommitTotal, CommitLimit, CommitPeak, PhysicalTotal, PhysicalAvailable, SystemCache, KernelTotal, KernelPaged, KernelNonpaged, PageSize;
        public uint HandleCount, ProcessCount, ThreadCount;
    }

    /// <summary>Graphics adapters with their names, LUIDs (to match the counters) and dedicated memory.</summary>
    private static unsafe class Dxgi
    {
        [DllImport("dxgi.dll")] private static extern int CreateDXGIFactory1(in Guid riid, out IntPtr factory);
        private static readonly Guid IID_IDXGIFactory1 = new("770aae78-f26f-4dba-a829-253c83d1b387");

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        private struct DXGI_ADAPTER_DESC1
        {
            [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string Description;
            public uint VendorId, DeviceId, SubSysId, Revision;
            public nuint DedicatedVideoMemory, DedicatedSystemMemory, SharedSystemMemory;
            public uint LuidLow; public int LuidHigh;
            public uint Flags;
        }

        public static List<Adapter> Adapters()
        {
            var list = new List<Adapter>();
            try
            {
                if (CreateDXGIFactory1(IID_IDXGIFactory1, out var factory) != 0) return list;
                try
                {
                    var fv = *(IntPtr**)factory;
                    // IDXGIFactory1::EnumAdapters1 is vtable slot 12.
                    var enumAdapters1 = (delegate* unmanaged[Stdcall]<IntPtr, uint, out IntPtr, int>)fv[12];
                    for (uint i = 0; i < 16; i++)
                    {
                        if (enumAdapters1(factory, i, out var adapter) != 0) break;
                        try
                        {
                            var av = *(IntPtr**)adapter;
                            // IDXGIAdapter1::GetDesc1 is vtable slot 10.
                            var getDesc1 = (delegate* unmanaged[Stdcall]<IntPtr, IntPtr, int>)av[10];
                            var buf = Marshal.AllocHGlobal(Marshal.SizeOf<DXGI_ADAPTER_DESC1>());
                            try
                            {
                                if (getDesc1(adapter, buf) != 0) continue;
                                var d = Marshal.PtrToStructure<DXGI_ADAPTER_DESC1>(buf);
                                if ((d.Flags & 2) != 0) continue; // software adapter (Microsoft Basic Render Driver)
                                long luid = ((long)(uint)d.LuidHigh << 32) | d.LuidLow;
                                if (list.Any(a => a.Luid == luid)) continue;
                                list.Add(new Adapter(d.Description.Trim(), luid, (long)d.DedicatedVideoMemory));
                            }
                            finally { Marshal.FreeHGlobal(buf); }
                        }
                        finally { Marshal.Release(adapter); }
                    }
                }
                finally { Marshal.Release(factory); }
            }
            catch (Exception) { /* no DXGI: GPU section stays empty */ }
            return list;
        }
    }
}
