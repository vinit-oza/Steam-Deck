using System.Text;
using System.Text.Json.Nodes;

namespace DeskDeck.Core.Protocol;

public static class Msg
{
    public const int Version = 1;

    public static byte[] Bytes(JsonObject o) => Encoding.UTF8.GetBytes(o.ToJsonString());

    public static JsonObject Parse(byte[] b)
    {
        try
        {
            return JsonNode.Parse(b) as JsonObject ?? throw new ProtocolException("bad_json", "Expected JSON object");
        }
        catch (System.Text.Json.JsonException)
        {
            throw new ProtocolException("bad_json", "Invalid JSON");
        }
    }

    public static string Str(JsonObject o, string key) =>
        (o[key] as JsonValue)?.TryGetValue<string>(out var s) == true ? s : throw new ProtocolException("bad_msg", $"Missing field '{key}'");

    public static string? OptStr(JsonObject o, string key) =>
        (o[key] as JsonValue)?.TryGetValue<string>(out var s) == true ? s : null;

    public static byte[] B64(JsonObject o, string key)
    {
        try { return Convert.FromBase64String(Str(o, key)); }
        catch (FormatException) { throw new ProtocolException("bad_msg", $"Field '{key}' is not base64"); }
    }

    public static JsonObject Error(string code, string message) => new() { ["t"] = "error", ["code"] = code, ["message"] = message };
}
