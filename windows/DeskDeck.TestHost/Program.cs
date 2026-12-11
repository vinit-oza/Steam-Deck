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
await using var server = new DeckServer(store, exec, pairing, l => Console.WriteLine("LOG " + l), IPAddress.Loopback, port);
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
        case "kick": foreach (var c in server.Connections) server.Disconnect(c.DeviceId); Console.WriteLine("KICKED"); break;
        case "revoke": foreach (var d in store.Devices) store.RemoveDevice(d.Id); Console.WriteLine("REVOKED"); break;
        case "quit": return;
    }
}
await Task.Delay(Timeout.Infinite);

sealed class LoggingExecutor(string logFile) : IActionExecutor
{
    public ActionResult Execute(DeckAction action)
    {
        var desc = action switch { HotkeyAction h => "hotkey " + h.Combo, MediaAction m => "media " + m.Key, LaunchAction l => "launch " + l.AppId, OpenUrlAction u => "url " + u.Url.AbsoluteUri, MicToggleAction => "mic toggle", _ => action.ToString() };
        Console.WriteLine("ACTION " + desc);
        File.AppendAllText(logFile, desc + "\n");
        return ActionResult.Sent("(test host) " + desc);
    }
}
