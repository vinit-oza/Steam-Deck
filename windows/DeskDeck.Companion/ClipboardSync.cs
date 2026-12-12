using System.Runtime.InteropServices;
using DeskDeck.Core.Server;

namespace DeskDeck.Companion;

/// <summary>
/// Shares plain text between the Windows clipboard and phones that turned clipboard sync on.
/// Listens with AddClipboardFormatListener (no polling) and only reads the clipboard when a phone wants it.
/// Content that password managers mark as private (ExcludeClipboardContentFromMonitorProcessing) is never sent.
/// </summary>
internal sealed class ClipboardSync : NativeWindow, IDisposable
{
    private const int WM_CLIPBOARDUPDATE = 0x031D;
    private readonly DeckServer _server;
    private readonly Func<bool> _allowed;
    private readonly Action<string> _log;
    private string? _lastFromPhone;
    private string? _lastSent;

    public ClipboardSync(DeckServer server, Func<bool> allowed, Action<string> log)
    {
        _server = server;
        _allowed = allowed;
        _log = log;
        CreateHandle(new CreateParams { Parent = new IntPtr(-3) }); // HWND_MESSAGE: an invisible message-only window
        AddClipboardFormatListener(Handle);
        _server.ClipboardReceived += OnPhoneClipboard;
    }

    /// <summary>Must run on the UI thread (the clipboard needs an STA thread).</summary>
    public void SetFromPhone(string deviceName, string text)
    {
        if (!_allowed()) return;
        _lastFromPhone = text;
        for (int i = 0; i < 5; i++)
        {
            try { Clipboard.SetText(text); _log($"Clipboard from {deviceName} ({text.Length} characters)"); return; }
            catch (ExternalException) { Thread.Sleep(40); } // another app has the clipboard open
        }
        _log("Couldn't set the clipboard: another app is holding it");
    }

    public Action<string, string>? Post { get; set; }

    private void OnPhoneClipboard(string deviceId, string name, string text) => Post?.Invoke(name, text);

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_CLIPBOARDUPDATE) OnClipboardChanged();
        base.WndProc(ref m);
    }

    private void OnClipboardChanged()
    {
        if (!_allowed() || !_server.AnyClipboardSubscribers) return;
        string? text = null;
        try
        {
            var data = Clipboard.GetDataObject();
            if (data == null || data.GetDataPresent("ExcludeClipboardContentFromMonitorProcessing") || data.GetDataPresent("Clipboard Viewer Ignore")) return;
            if (Clipboard.ContainsText()) text = Clipboard.GetText();
        }
        catch (ExternalException) { return; }
        if (string.IsNullOrEmpty(text) || text == _lastFromPhone || text == _lastSent) return;
        _lastSent = text;
        _ = SendAsync(text);
    }

    private async Task SendAsync(string text)
    {
        var n = await _server.SendClipboardAsync(text).ConfigureAwait(false);
        if (n == 0 && System.Text.Encoding.UTF8.GetByteCount(text) > DeckServer.MaxClipboardBytes) _log("Copied text is too large to sync (over 48 KB)");
    }

    public void Dispose()
    {
        _server.ClipboardReceived -= OnPhoneClipboard;
        if (Handle != IntPtr.Zero) { RemoveClipboardFormatListener(Handle); DestroyHandle(); }
    }

    [DllImport("user32.dll", SetLastError = true)] private static extern bool AddClipboardFormatListener(IntPtr hwnd);
    [DllImport("user32.dll", SetLastError = true)] private static extern bool RemoveClipboardFormatListener(IntPtr hwnd);
}
