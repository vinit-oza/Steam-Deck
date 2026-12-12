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
await using var server = new DeckServer(store, exec, pairing, l => Console.WriteLine("LOG " + l), IPAddress.Loopback, port, status);
server.LayoutChanged += id => File.WriteAllText(Path.Combine(dir, "layout.json"), server.GetLayout(id)?.ToJsonString() ?? "");
server.EditResult += (id, ok, err) => File.AppendAllText(Path.Combine(dir, "edits.log"), (ok ? "ok" : "error " + err) + "\n");
server.Start();
File.WriteAllText(codeFile, pairing.Start());
Console.WriteLine($"READY {server.BoundPort}");
// Commands on stdin: "pair" opens a new pairing code, "kick" drops live connections, "revoke" removes all devices, "quit" exits.
string? line;
while ((line = Console.ReadLine()) != null)
{
    switch (line.Trim())
    {
        case "pair": File.WriteAllText(codeFile, pairing.Start()); break;
        case "media":
            status.Set("volume", new System.Text.Json.Nodes.JsonObject { ["level"] = 0.42, ["muted"] = false });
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
        case "revoke": foreach (var d in store.Devices) store.RemoveDevice(d.Id); Console.WriteLine("REVOKED"); break;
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
