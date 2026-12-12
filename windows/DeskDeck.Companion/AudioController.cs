using System.Runtime.InteropServices;
using static DeskDeck.Companion.MicController;

namespace DeskDeck.Companion;

/// <summary>Reads and sets the Windows default speaker volume (Core Audio master volume).</summary>
internal static class AudioController
{
    private const int eRender = 0, eMultimedia = 1, CLSCTX_ALL = 23;

    public static (float level, bool muted)? Read() => With(v =>
    {
        v.GetMasterVolumeLevelScalar(out var l);
        v.GetMute(out var m);
        return ((float, bool)?)(l, m);
    });

    public static string? SetLevel(float level)
    {
        var r = With(v =>
        {
            var ctx = Guid.Empty;
            var hr = v.SetMasterVolumeLevelScalar(Math.Clamp(level, 0f, 1f), ref ctx);
            if (hr >= 0 && level > 0) v.SetMute(false, ref ctx); // raising the volume also unmutes, like the Windows slider
            return (string?)(hr < 0 ? $"Windows audio error 0x{hr:X8}." : "");
        });
        return r == "" ? null : r ?? "No speakers found on this PC.";
    }

    private static T? With<T>(Func<IAudioEndpointVolume, T> f)
    {
        IMMDeviceEnumerator? en = null;
        try
        {
            en = (IMMDeviceEnumerator)new MMDeviceEnumeratorCom();
            if (en.GetDefaultAudioEndpoint(eRender, eMultimedia, out var dev) != 0 || dev == null) return default;
            try
            {
                var iid = typeof(IAudioEndpointVolume).GUID;
                if (dev.Activate(ref iid, CLSCTX_ALL, IntPtr.Zero, out var obj) < 0) return default;
                var vol = (IAudioEndpointVolume)obj;
                try { return f(vol); } finally { Marshal.ReleaseComObject(vol); }
            }
            finally { Marshal.ReleaseComObject(dev); }
        }
        catch (COMException) { return default; }
        finally { if (en != null) Marshal.ReleaseComObject(en); }
    }
}
