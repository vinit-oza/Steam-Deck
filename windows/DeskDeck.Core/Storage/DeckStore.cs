using System.Text.Json;
using System.Text.Json.Serialization;

namespace DeskDeck.Core.Storage;

public sealed record PairedDevice(string Id, string Name, byte[] Psk, DateTimeOffset PairedAt);

public sealed record AllowedApp(string Id, string Name, string Path);

/// <summary>Protects secrets at rest. On Windows this is DPAPI (current user).</summary>
public interface ISecretProtector
{
    byte[] Protect(byte[] data);
    byte[] Unprotect(byte[] data);
}

/// <summary>Only for tests and the Linux test host. Never used by the Windows companion.</summary>
public sealed class PlainProtector : ISecretProtector
{
    public byte[] Protect(byte[] data) => data;
    public byte[] Unprotect(byte[] data) => data;
}

public interface IDeckStore
{
    string PcId { get; }
    string PcName { get; }
    int Port { get; }
    IReadOnlyList<PairedDevice> Devices { get; }
    IReadOnlyList<AllowedApp> Apps { get; }
    PairedDevice? FindDevice(string id);
    void AddDevice(PairedDevice d);
    bool RemoveDevice(string id);
    AllowedApp AddApp(string name, string path);
    bool RemoveApp(string id);
    AllowedApp? FindApp(string id);
    event Action? Changed;
}

/// <summary>JSON file store. Pairing secrets are stored only in protected form.</summary>
public sealed class JsonDeckStore : IDeckStore
{
    private sealed class DeviceDto { public string Id { get; set; } = ""; public string Name { get; set; } = ""; public string ProtectedPsk { get; set; } = ""; public DateTimeOffset PairedAt { get; set; } }
    private sealed class FileDto
    {
        public int Version { get; set; } = 1;
        public string PcId { get; set; } = "";
        public int Port { get; set; } = DefaultPort;
        public List<DeviceDto> Devices { get; set; } = [];
        public List<AllowedApp> Apps { get; set; } = [];
        public Dictionary<string, bool> Flags { get; set; } = [];
    }

    public const int DefaultPort = 47821;
    private static readonly JsonSerializerOptions Json = new() { WriteIndented = true, DefaultIgnoreCondition = JsonIgnoreCondition.Never };
    private readonly string _path;
    private readonly ISecretProtector _protector;
    private readonly object _lock = new();
    private FileDto _data;
    private List<PairedDevice> _devices;

    public JsonDeckStore(string path, ISecretProtector protector, string pcName)
    {
        _path = path;
        _protector = protector;
        PcName = pcName;
        _data = Load();
        if (string.IsNullOrEmpty(_data.PcId)) { _data.PcId = Guid.NewGuid().ToString("N"); Save(); }
        _devices = [];
        foreach (var d in _data.Devices)
        {
            try { _devices.Add(new PairedDevice(d.Id, d.Name, _protector.Unprotect(Convert.FromBase64String(d.ProtectedPsk)), d.PairedAt)); }
            catch { /* unreadable secret (e.g. copied from another Windows user): device must pair again */ }
        }
    }

    public event Action? Changed;
    public string PcId => _data.PcId;
    public string PcName { get; }
    public int Port => _data.Port;
    public IReadOnlyList<PairedDevice> Devices { get { lock (_lock) return _devices.ToList(); } }
    public IReadOnlyList<AllowedApp> Apps { get { lock (_lock) return _data.Apps.ToList(); } }

    public PairedDevice? FindDevice(string id) { lock (_lock) return _devices.FirstOrDefault(d => d.Id == id); }
    public AllowedApp? FindApp(string id) { lock (_lock) return _data.Apps.FirstOrDefault(a => a.Id == id); }

    /// <summary>Simple on/off preferences (USB, Bluetooth, close-to-tray…).</summary>
    public bool GetFlag(string name, bool fallback) { lock (_lock) return _data.Flags.TryGetValue(name, out var v) ? v : fallback; }

    public void SetFlag(string name, bool value)
    {
        lock (_lock) { _data.Flags[name] = value; Save(); }
    }

    public void AddDevice(PairedDevice d)
    {
        lock (_lock)
        {
            _devices.Add(d);
            _data.Devices.Add(new DeviceDto { Id = d.Id, Name = d.Name, PairedAt = d.PairedAt, ProtectedPsk = Convert.ToBase64String(_protector.Protect(d.Psk)) });
            Save();
        }
        Changed?.Invoke();
    }

    public bool RemoveDevice(string id)
    {
        bool removed;
        lock (_lock)
        {
            removed = _devices.RemoveAll(d => d.Id == id) > 0;
            _data.Devices.RemoveAll(d => d.Id == id);
            Save();
        }
        if (removed) Changed?.Invoke();
        return removed;
    }

    public AllowedApp AddApp(string name, string path)
    {
        var app = new AllowedApp(Guid.NewGuid().ToString("N")[..12], name, path);
        lock (_lock) { _data.Apps.Add(app); Save(); }
        Changed?.Invoke();
        return app;
    }

    public bool RemoveApp(string id)
    {
        bool removed;
        lock (_lock) { removed = _data.Apps.RemoveAll(a => a.Id == id) > 0; Save(); }
        if (removed) Changed?.Invoke();
        return removed;
    }

    private FileDto Load()
    {
        try
        {
            if (File.Exists(_path)) return JsonSerializer.Deserialize<FileDto>(File.ReadAllText(_path), Json) ?? new FileDto();
        }
        catch (JsonException) { /* corrupt file: start fresh, phones must pair again */ }
        return new FileDto();
    }

    private void Save()
    {
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(_path))!);
        var tmp = _path + ".tmp";
        File.WriteAllText(tmp, JsonSerializer.Serialize(_data, Json));
        File.Move(tmp, _path, overwrite: true);
    }
}
