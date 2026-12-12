using System.Net;
using DeskDeck.Core.Actions;
using DeskDeck.Core.Pairing;
using DeskDeck.Core.Server;
using DeskDeck.Core.Storage;

// Usage: DeskDeck.TestHost <port> <codeFile> <dataDir>
// Writes the pairing code to codeFile, logs every recorded action to stdout as "ACTION <description>".
int port = int.Parse(args[0]);
var codeFile = args[1];
var dir = args[2];
Directory.CreateDirectory(dir);
var store = new JsonDeckStore(Path.Combine(dir, "config.json"), new PlainProtector(), "TEST-HOST");
store.AddApp("Notepad", "/nonexistent/notepad.exe");
var exec = new LoggingExecutor(Path.Combine(dir, "actions.log"));
var pairing = new PairingManager();
var status = new ManualStatusSource();
var stats = new ManualStatsSource
{
    Value = new System.Text.Json.Nodes.JsonObject
    {
        ["cpu"] = new System.Text.Json.Nodes.JsonObject { ["name"] = "Test CPU", ["load"] = 23.5, ["threads"] = 16, ["mhz"] = 4200 },
        ["ram"] = new System.Text.Json.Nodes.JsonObject
        {
            ["used"] = 8L << 30, ["total"] = 16L << 30, ["available"] = 8L << 30, ["cached"] = 3L << 30, ["committed"] = 10L << 30,
            ["commitLimit"] = 20L << 30, ["processes"] = 211, ["type"] = "DDR4", ["speed"] = 3200, ["sticks"] = 2, ["slots"] = 4,
        },
        ["topApps"] = new System.Text.Json.Nodes.JsonArray(
            new System.Text.Json.Nodes.JsonObject { ["name"] = "chrome", ["bytes"] = 2L << 30 },
            new System.Text.Json.Nodes.JsonObject { ["name"] = "Code", ["bytes"] = 1L << 30 }),
        ["gpus"] = new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject { ["name"] = "Test GPU", ["load"] = 41.0, ["memUsed"] = 2L << 30, ["memTotal"] = 8L << 30 }),
        ["disks"] = new System.Text.Json.Nodes.JsonArray(new System.Text.Json.Nodes.JsonObject { ["name"] = "C:", ["used"] = 300L << 30, ["total"] = 1000L << 30 }),
        ["net"] = new System.Text.Json.Nodes.JsonObject { ["down"] = 1_250_000, ["up"] = 50_000 },
        ["uptime"] = 3600,
    },
};
var incoming = Path.Combine(dir, "incoming");
await using var server = new DeckServer(store, exec, pairing, l => Console.WriteLine("LOG " + l), IPAddress.Loopback, port, status,
    stats, new TransferOptions { IncomingDir = incoming, MinFreeBytes = 0 });
server.ClipboardReceived += (_, _, text) => File.AppendAllText(Path.Combine(dir, "clips.log"), text + "\n");
var seen = new System.Collections.Concurrent.ConcurrentDictionary<string, string>();
// transfers.log: "<in|out> <state> <bytes> <bytes/s> <lanes> <id> <detail>", one line per state change.
server.TransferChanged += u =>
{
    if (seen.TryGetValue(u.Id, out var last) && last == u.State) return;
    seen[u.Id] = u.State;
    lock (seen) File.AppendAllText(Path.Combine(dir, "transfers.log"), $"{(u.Incoming ? "in" : "out")} {u.State} {u.Bytes} {u.BytesPerSecond:0} {u.Lanes} {u.Id} {u.Detail}\n");
};
server.LayoutChanged += id => File.WriteAllText(Path.Combine(dir, "layout.json"), server.GetLayout(id)?.ToJsonString() ?? "");
server.EditResult += (id, ok, err, op) => File.AppendAllText(Path.Combine(dir, "edits.log"), (ok ? "ok" : "error " + err) + "\n");
// Same as the Windows tray app: once the last transfer ends, collect and give the memory back.
server.TransfersIdle += () => GC.Collect(2, GCCollectionMode.Aggressive, blocking: true, compacting: true);
server.Start();
File.WriteAllText(codeFile, pairing.Start());
Console.WriteLine($"READY {server.BoundPort}");
// Commands on stdin: "pair" opens a new pairing code, "kick" drops live connections, "revoke" removes all devices, "quit" exits.
string? line;
while ((line = Console.ReadLine()) != null)
{
    var cmd = line.Trim();
    if (cmd.StartsWith("clip "))
    {
        Console.WriteLine("CLIP " + await server.SendClipboardAsync(cmd[5..]));
        continue;
    }
    if (cmd.StartsWith("xfer "))
    {
        var parts = cmd.Split(' ');
        Console.WriteLine("XFER " + server.ControlTransfer(parts[2], parts[1]));
        continue;
    }
    if (cmd.StartsWith("offer "))
    {
        foreach (var c in server.Connections) server.OfferFiles(c.DeviceId, cmd[6..].Split('|'), out _);
        Console.WriteLine("OFFERED");
        continue;
    }
    switch (cmd)
    {
        case "pair": File.WriteAllText(codeFile, pairing.Start()); break;
        case "media":
            status.Set("volume", new System.Text.Json.Nodes.JsonObject { ["level"] = 0.42, ["muted"] = false });
            status.Set("mic", new System.Text.Json.Nodes.JsonObject { ["muted"] = true });
            status.Set("media", new System.Text.Json.Nodes.JsonObject
            {
                ["title"] = "Taare", ["artist"] = "Test Artist", ["app"] = "Chrome", ["playing"] = true,
                ["position"] = 12.5, ["duration"] = 200.0, ["canNext"] = true, ["canPrevious"] = false, ["artId"] = "art1",
            }, new Artwork("art1", [0xFF, 0xD8, 0xFF, 0xD9]));
            Console.WriteLine("MEDIA");
            break;
        case "kick": foreach (var c in server.Connections) server.Disconnect(c.DeviceId); Console.WriteLine("KICKED"); break;
        case "settile":
            foreach (var c in server.Connections)
                await server.SendTileEditAsync(c.DeviceId, 0, 0, new System.Text.Json.Nodes.JsonObject
                {
                    ["id"] = "from-pc", ["label"] = "Set from PC", ["icon"] = "keyboard", ["color"] = "GREEN",
                    ["action"] = new System.Text.Json.Nodes.JsonObject { ["type"] = "pc_hotkey", ["combo"] = "Ctrl+Alt+F9" },
                });
            Console.WriteLine("SETTILE");
            break;
        case "settilebad":
            foreach (var c in server.Connections)
                await server.SendTileEditAsync(c.DeviceId, 0, 1, new System.Text.Json.Nodes.JsonObject
                {
                    ["id"] = "x", ["label"] = "Lock", ["icon"] = "lock", ["color"] = "ROSE",
                    ["action"] = new System.Text.Json.Nodes.JsonObject { ["type"] = "pc_hotkey", ["combo"] = "Win+L" },
                });
            Console.WriteLine("SETTILEBAD");
            break;
        case "movetile":
        case "movetilestale":
            foreach (var c in server.Connections)
            {
                var lay = server.GetLayout(c.DeviceId);
                var tiles = (lay?["pages"] as System.Text.Json.Nodes.JsonArray)?[0]?["tiles"] as System.Text.Json.Nodes.JsonArray;
                string? id0 = tiles?[0]?["id"]?.GetValue<string>(), id1 = tiles?[1]?["id"]?.GetValue<string>();
                // The stale variant claims the tiles are the other way round, as an out-of-date window would.
                if (line == "movetilestale") (id0, id1) = (id1, id0);
                await server.SendTileMoveAsync(c.DeviceId, 0, 0, id0, 0, 1, id1);
            }
            Console.WriteLine("MOVETILE");
            break;
        case "revoke": foreach (var d in store.Devices) store.RemoveDevice(d.Id); Console.WriteLine("REVOKED"); break;
        case "mem":
        {
            var gi = GC.GetGCMemoryInfo();
            Console.WriteLine($"MEM heap={GC.GetTotalMemory(false) / 1024}KB gc_committed={gi.TotalCommittedBytes / 1024}KB");
            break;
        }
        case "quit": return;
    }
}
await Task.Delay(Timeout.Infinite);

sealed class LoggingExecutor(string logFile) : IActionExecutor
{
    public ActionResult Execute(DeckAction action)
    {
        var desc = action switch { HotkeyAction h => "hotkey " + h.Combo, MediaAction m => "media " + m.Key, LaunchAction l => "launch " + l.AppId, OpenUrlAction u => "url " + u.Url.AbsoluteUri, MicToggleAction => "mic toggle", VolumeSetAction v => $"volume {v.Level:0.00}", BrightnessSetAction b => $"brightness {b.Percent}", SeekAction k => $"seek {k.Seconds:0}", _ => action.ToString() };
        Console.WriteLine("ACTION " + desc);
        File.AppendAllText(logFile, desc + "\n");
        return ActionResult.Sent("(test host) " + desc);
    }
}
