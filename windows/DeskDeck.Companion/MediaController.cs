using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Server;
using Windows.Media.Control;
using GsmtcManager = Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager;
using GsmtcSession = Windows.Media.Control.GlobalSystemMediaTransportControlsSession;

namespace DeskDeck.Companion;

/// <summary>
/// Talks to whatever is playing through Windows' own media session API (the same one behind the
/// volume flyout's media controls). Browsers expose YouTube and YouTube Music through it, so play,
/// pause, next and previous reach the tab directly, even when the browser isn't the active window.
/// </summary>
internal sealed class MediaController : IDisposable
{
    private GsmtcManager? _mgr;
    private GsmtcSession? _session;
    private JsonObject? _media;
    private Artwork? _art;
    private readonly object _lock = new();

    public event Action? Changed;

    public async Task StartAsync()
    {
        try
        {
            _mgr = await GsmtcManager.RequestAsync();
            _mgr.CurrentSessionChanged += (_, _) => Attach();
            _mgr.SessionsChanged += (_, _) => Attach();
            Attach();
        }
        catch (Exception)
        {
            _mgr = null; // media sessions unavailable (very old Windows 10 builds): fall back to media keys
        }
    }

    public JsonObject? Media { get { lock (_lock) return _media?.DeepClone() as JsonObject; } }
    public Artwork? Art { get { lock (_lock) return _art; } }

    private void Attach()
    {
        var s = _mgr?.GetCurrentSession();
        lock (_lock)
        {
            if (!ReferenceEquals(s, _session))
            {
                if (_session != null)
                {
                    _session.MediaPropertiesChanged -= OnProps;
                    _session.PlaybackInfoChanged -= OnPlayback;
                    _session.TimelinePropertiesChanged -= OnTimeline;
                }
                _session = s;
                if (s != null)
                {
                    s.MediaPropertiesChanged += OnProps;
                    s.PlaybackInfoChanged += OnPlayback;
                    s.TimelinePropertiesChanged += OnTimeline;
                }
            }
        }
        _ = RefreshAsync(artToo: true);
    }

    private void OnProps(GsmtcSession s, MediaPropertiesChangedEventArgs e) => _ = RefreshAsync(artToo: true);
    private void OnPlayback(GsmtcSession s, PlaybackInfoChangedEventArgs e) => _ = RefreshAsync(artToo: false);
    private void OnTimeline(GsmtcSession s, TimelinePropertiesChangedEventArgs e) => _ = RefreshAsync(artToo: false);

    private async Task RefreshAsync(bool artToo)
    {
        var s = _session;
        if (s == null)
        {
            lock (_lock) { _media = null; _art = null; }
            Changed?.Invoke();
            return;
        }
        try
        {
            var props = await s.TryGetMediaPropertiesAsync();
            var pb = s.GetPlaybackInfo();
            var tl = s.GetTimelineProperties();
            var c = pb.Controls;
            var playing = pb.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
            var duration = (tl.EndTime - tl.StartTime).TotalSeconds;
            // Browsers report the position at LastUpdatedTime; move it forward to "now" while playing.
            var pos = (tl.Position - tl.StartTime).TotalSeconds;
            if (playing && tl.LastUpdatedTime > DateTimeOffset.MinValue) pos += Math.Max(0, (DateTimeOffset.Now - tl.LastUpdatedTime).TotalSeconds);
            var title = props?.Title ?? "";
            var artist = props?.Artist ?? "";
            if (artist.Length == 0) artist = props?.AlbumTitle ?? "";
            var artId = Convert.ToHexString(SHA1.HashData(Encoding.UTF8.GetBytes(s.SourceAppUserModelId + "|" + title + "|" + artist)))[..12];

            Artwork? art = null;
            if (artToo && props?.Thumbnail != null) art = await ReadArtAsync(props.Thumbnail, artId);

            var media = new JsonObject
            {
                ["title"] = title, ["artist"] = artist, ["app"] = FriendlyApp(s.SourceAppUserModelId),
                ["playing"] = playing,
                ["position"] = duration > 0 ? Math.Clamp(pos, 0, duration) : 0, ["duration"] = Math.Max(0, duration),
                ["canNext"] = c.IsNextEnabled, ["canPrevious"] = c.IsPreviousEnabled,
                ["canSeek"] = c.IsPlaybackPositionEnabled && duration > 0,
                ["artId"] = artToo ? (art != null ? artId : null) : _media?["artId"]?.GetValue<string?>(),
            };
            lock (_lock)
            {
                _media = media;
                if (artToo) _art = art;
            }
            Changed?.Invoke();
        }
        catch (Exception)
        {
            // The app closed while we were reading; the next session event refreshes it.
        }
    }

    private static async Task<Artwork?> ReadArtAsync(Windows.Storage.Streams.IRandomAccessStreamReference thumb, string id)
    {
        try
        {
            using var ras = await thumb.OpenReadAsync();
            using var src = System.IO.WindowsRuntimeStreamExtensions.AsStreamForRead(ras);
            using var img = Image.FromStream(src);
            // Square crop, 256 px, JPEG: around 15–30 KB, well under the 64 KiB frame limit.
            int side = Math.Min(img.Width, img.Height);
            using var bmp = new Bitmap(256, 256);
            using (var g = Graphics.FromImage(bmp))
            {
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.DrawImage(img, new Rectangle(0, 0, 256, 256), new Rectangle((img.Width - side) / 2, (img.Height - side) / 2, side, side), GraphicsUnit.Pixel);
            }
            var enc = ImageCodecInfo.GetImageEncoders().First(e => e.FormatID == ImageFormat.Jpeg.Guid);
            for (long q = 80; q >= 40; q -= 20)
            {
                using var ms = new MemoryStream();
                using var ps = new EncoderParameters(1);
                ps.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, q);
                bmp.Save(ms, enc, ps);
                if (ms.Length < 40_000) return new Artwork(id, ms.ToArray());
            }
        }
        catch (Exception) { }
        return null;
    }

    private static string FriendlyApp(string aumid)
    {
        var a = aumid.ToLowerInvariant();
        if (a.Contains("chrome")) return "Chrome";
        if (a.Contains("msedge") || a.Contains("edge")) return "Edge";
        if (a.Contains("firefox")) return "Firefox";
        if (a.Contains("brave")) return "Brave";
        if (a.Contains("opera")) return "Opera";
        if (a.Contains("spotify")) return "Spotify";
        if (a.Contains("zunemusic") || a.Contains("media player")) return "Media Player";
        if (a.Contains("vlc")) return "VLC";
        var last = aumid.Split('!', '\\', '/').Last();
        return last.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ? last[..^4] : last;
    }

    /// <summary>Runs a media command on the current session. Null result means no session: use media keys instead.</summary>
    public ActionResult? Run(MediaKey key)
    {
        var s = _session;
        if (s == null) return null;
        try
        {
            var c = s.GetPlaybackInfo().Controls;
            var app = FriendlyApp(s.SourceAppUserModelId);
            bool ok;
            switch (key)
            {
                case MediaKey.PlayPause: ok = s.TryTogglePlayPauseAsync().AsTask().Result; break;
                case MediaKey.Stop: ok = s.TryStopAsync().AsTask().Result || s.TryPauseAsync().AsTask().Result; break;
                case MediaKey.Next:
                    if (!c.IsNextEnabled) return ActionResult.Failed($"{app} has no next track right now (on YouTube, next works in a playlist or with autoplay on).");
                    ok = s.TrySkipNextAsync().AsTask().Result; break;
                case MediaKey.Previous:
                    if (c.IsPreviousEnabled) { ok = s.TrySkipPreviousAsync().AsTask().Result; break; }
                    // YouTube often has no "previous" outside playlists: go back to the start instead.
                    if (c.IsPlaybackPositionEnabled) { ok = s.TryChangePlaybackPositionAsync(0).AsTask().Result; if (ok) return ActionResult.Sent($"Restarted the current track in {app}."); }
                    return ActionResult.Failed($"{app} doesn't offer a previous track here.");
                default: return null; // volume keys: handled elsewhere
            }
            return ok ? ActionResult.Sent($"{key} sent to {app}.") : ActionResult.Failed($"{app} didn't accept {key}.");
        }
        catch (Exception e) { return ActionResult.Failed("Media control failed: " + e.Message); }
    }

    public ActionResult Seek(double seconds)
    {
        var s = _session;
        if (s == null) return ActionResult.Failed("Nothing is playing on the PC.");
        try
        {
            var tl = s.GetTimelineProperties();
            var ticks = (tl.StartTime + TimeSpan.FromSeconds(seconds)).Ticks;
            var ok = s.TryChangePlaybackPositionAsync(ticks).AsTask().Result;
            return ok ? ActionResult.Sent($"Jumped to {TimeSpan.FromSeconds(seconds):m\\:ss}.") : ActionResult.Failed("This player doesn't allow jumping.");
        }
        catch (Exception e) { return ActionResult.Failed("Seek failed: " + e.Message); }
    }

    public void Dispose() { _session = null; _mgr = null; }
}

/// <summary>Combines media, speaker volume and brightness into the live status the phone shows.</summary>
internal sealed class PcStatusSource : IStatusSource, IDisposable
{
    private readonly MediaController _media;
    private readonly System.Threading.Timer _poll;
    private readonly System.Threading.Timer _debounce;
    private volatile JsonObject? _volume, _brightness, _mic;
    private DateTimeOffset _lastBrightnessRead = DateTimeOffset.MinValue;
    private int _polling;

    public event Action? Changed;

    public PcStatusSource(MediaController media)
    {
        _media = media;
        _media.Changed += Kick;
        _debounce = new System.Threading.Timer(_ => Changed?.Invoke());
        _poll = new System.Threading.Timer(_ => Poll(), null, Timeout.Infinite, Timeout.Infinite);
    }

    private int _active;

    /// <summary>
    /// Volume, mic and brightness are only read while someone can see them: a phone is connected or the
    /// window is open. In the tray with no phone, nothing is polled.
    /// </summary>
    public void SetActive(bool on)
    {
        if (Interlocked.Exchange(ref _active, on ? 1 : 0) == (on ? 1 : 0)) return;
        if (on) { _lastBrightnessRead = DateTimeOffset.MinValue; _poll.Change(0, 1000); }
        else _poll.Change(Timeout.Infinite, Timeout.Infinite);
    }

    /// <summary>Coalesces bursts of changes (e.g. while a slider moves) into one update.</summary>
    public void Kick() => _debounce.Change(120, Timeout.Infinite);

    /// <summary>Volume was just set from the phone: read it back now instead of on the next poll.</summary>
    public void VolumeChangedByUs()
    {
        try
        {
            var v = AudioController.Read();
            _volume = v == null ? null : new JsonObject { ["level"] = Math.Round(v.Value.level, 3), ["muted"] = v.Value.muted };
        }
        catch (Exception) { }
        Kick();
    }

    /// <summary>The microphone was just toggled from the phone: <paramref name="muted"/> is what Windows reported back.</summary>
    public void MicChangedByUs(bool muted)
    {
        _mic = new JsonObject { ["muted"] = muted };
        Kick();
    }

    /// <summary>Brightness was just requested from the phone: show that value, and leave the slow monitor read for later.</summary>
    public void BrightnessSetByUs(int percent)
    {
        _brightness = new JsonObject { ["level"] = percent };
        _lastBrightnessRead = DateTimeOffset.Now;
        Kick();
    }

    private void Poll()
    {
        if (Interlocked.Exchange(ref _polling, 1) == 1) return;
        try
        {
            bool changed = false;
            var v = AudioController.Read();
            var vol = v == null ? null : new JsonObject { ["level"] = Math.Round(v.Value.level, 3), ["muted"] = v.Value.muted };
            if (!JsonNode.DeepEquals(vol, _volume)) { _volume = vol; changed = true; }
            // So a mic tile on the phone shows on/off, also when it was changed on the PC (Teams, keyboard key, settings).
            var m = MicController.ReadMuted();
            var mic = m == null ? null : new JsonObject { ["muted"] = m.Value };
            if (!JsonNode.DeepEquals(mic, _mic)) { _mic = mic; changed = true; }
            // DDC/CI reads are slow, so brightness is checked less often.
            if (DateTimeOffset.Now - _lastBrightnessRead > TimeSpan.FromSeconds(10))
            {
                _lastBrightnessRead = DateTimeOffset.Now;
                var b = BrightnessController.Read();
                var br = b == null ? null : new JsonObject { ["level"] = b.Value };
                if (!JsonNode.DeepEquals(br, _brightness)) { _brightness = br; changed = true; }
            }
            if (changed) Kick();
        }
        catch (Exception) { }
        finally { Volatile.Write(ref _polling, 0); }
    }

    public JsonObject Snapshot() => new()
    {
        ["media"] = _media.Media,
        ["volume"] = _volume?.DeepClone(),
        ["brightness"] = _brightness?.DeepClone(),
        ["mic"] = _mic?.DeepClone(),
    };

    public Artwork? Artwork() => _media.Art;

    public void Dispose() { _poll.Dispose(); _debounce.Dispose(); }
}
