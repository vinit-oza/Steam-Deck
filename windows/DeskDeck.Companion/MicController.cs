using System.Runtime.InteropServices;

namespace DeskDeck.Companion;

/// <summary>
/// Mutes/unmutes the Windows default recording device through the Core Audio API, so it works
/// for every app (Teams, Zoom, Discord, browser) rather than depending on one app's hotkey.
/// After changing it, the state is read back from Windows so the phone gets the real result.
/// </summary>
internal static class MicController
{
    private const int eCapture = 1, eConsole = 0, eCommunications = 2, CLSCTX_ALL = 23;

    /// <returns>(muted state read back from Windows, devices changed) or an error message.</returns>
    public static (bool? muted, string? error) Toggle()
    {
        IMMDeviceEnumerator? en = null;
        try
        {
            en = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
            var comms = GetVolume(en, eCommunications);
            if (comms == null) return (null, "No microphone found on this PC.");
            Check(comms.GetMute(out bool current));
            bool target = !current;
            var ctx = Guid.Empty;
            Check(comms.SetMute(target, ref ctx));
            // Also keep the default (console) microphone in step if it's a different device.
            var console = GetVolume(en, eConsole);
            if (console != null) { console.SetMute(target, ref ctx); Marshal.ReleaseComObject(console); }
            Check(comms.GetMute(out bool after));
            Marshal.ReleaseComObject(comms);
            return (after, null);
        }
        catch (COMException e)
        {
            return (null, $"Windows audio error 0x{e.HResult:X8}.");
        }
        finally
        {
            if (en != null) Marshal.ReleaseComObject(en);
        }
    }

    /// <summary>Whether the default communications microphone is muted; null if there's none or Windows won't say.</summary>
    public static bool? ReadMuted()
    {
        IMMDeviceEnumerator? en = null;
        try
        {
            en = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
            var comms = GetVolume(en, eCommunications);
            if (comms == null) return null;
            try { return comms.GetMute(out bool m) >= 0 ? m : null; }
            finally { Marshal.ReleaseComObject(comms); }
        }
        catch (COMException) { return null; }
        finally { if (en != null) Marshal.ReleaseComObject(en); }
    }

    private static IAudioEndpointVolume? GetVolume(IMMDeviceEnumerator en, int role)
    {
        if (en.GetDefaultAudioEndpoint(eCapture, role, out var dev) != 0 || dev == null) return null;
        try
        {
            var iid = typeof(IAudioEndpointVolume).GUID;
            Check(dev.Activate(ref iid, CLSCTX_ALL, IntPtr.Zero, out var obj));
            return (IAudioEndpointVolume)obj;
        }
        finally { Marshal.ReleaseComObject(dev); }
    }

    private static void Check(int hr) { if (hr < 0) Marshal.ThrowExceptionForHR(hr); }

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    internal class MMDeviceEnumeratorCom { }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IMMDeviceEnumerator
    {
        [PreserveSig] int EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr devices);
        [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice? endpoint);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IMMDevice
    {
        [PreserveSig] int Activate(ref Guid iid, int clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object iface);
    }

    [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    internal interface IAudioEndpointVolume
    {
        [PreserveSig] int RegisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int UnregisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int GetChannelCount(out uint count);
        [PreserveSig] int SetMasterVolumeLevel(float levelDb, ref Guid ctx);
        [PreserveSig] int SetMasterVolumeLevelScalar(float level, ref Guid ctx);
        [PreserveSig] int GetMasterVolumeLevel(out float levelDb);
        [PreserveSig] int GetMasterVolumeLevelScalar(out float level);
        [PreserveSig] int SetChannelVolumeLevel(uint channel, float levelDb, ref Guid ctx);
        [PreserveSig] int SetChannelVolumeLevelScalar(uint channel, float level, ref Guid ctx);
        [PreserveSig] int GetChannelVolumeLevel(uint channel, out float levelDb);
        [PreserveSig] int GetChannelVolumeLevelScalar(uint channel, out float level);
        [PreserveSig] int SetMute([MarshalAs(UnmanagedType.Bool)] bool mute, ref Guid ctx);
        [PreserveSig] int GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
    }
}
