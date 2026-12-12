using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace DeskDeck.Companion;

/// <summary>Which of this PC's network adapters reaches a phone, and its link speed ("Ethernet cable · link 1 Gbps").</summary>
internal static class NetLink
{
    private static readonly Dictionary<IPAddress, (DateTime at, string? text)> Cache = [];

    public static string? Describe(string remote)
    {
        if (!IPEndPoint.TryParse(remote, out var ep)) return null;
        var ip = ep.Address.IsIPv4MappedToIPv6 ? ep.Address.MapToIPv4() : ep.Address;
        if (IPAddress.IsLoopback(ip)) return null; // USB cable (adb) and tests
        lock (Cache)
        {
            if (Cache.TryGetValue(ip, out var c) && DateTime.UtcNow - c.at < TimeSpan.FromSeconds(10)) return c.text;
            var text = Find(ip);
            Cache[ip] = (DateTime.UtcNow, text);
            return text;
        }
    }

    private static string? Find(IPAddress ip)
    {
        try
        {
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != ip.AddressFamily || !SameSubnet(ua.Address, ip, ua.PrefixLength)) continue;
                    var kind = ni.NetworkInterfaceType switch
                    {
                        NetworkInterfaceType.Wireless80211 => "Wi-Fi",
                        NetworkInterfaceType.Ethernet or NetworkInterfaceType.GigabitEthernet or NetworkInterfaceType.FastEthernetT or NetworkInterfaceType.FastEthernetFx => "Ethernet cable",
                        _ => ni.Name,
                    };
                    var bps = ni.Speed;
                    var speed = bps <= 0 ? null : bps >= 1_000_000_000 ? $"{bps / 1e9:0.#} Gbps" : $"{bps / 1e6:0} Mbps";
                    return speed == null ? kind : $"{kind} (link {speed})";
                }
            }
        }
        catch (NetworkInformationException) { }
        return null;
    }

    private static bool SameSubnet(IPAddress a, IPAddress b, int prefix)
    {
        var x = a.GetAddressBytes();
        var y = b.GetAddressBytes();
        if (x.Length != y.Length || prefix <= 0) return false;
        for (int i = 0; i < x.Length && prefix > 0; i++, prefix -= 8)
        {
            int mask = prefix >= 8 ? 0xFF : (0xFF << (8 - prefix)) & 0xFF;
            if ((x[i] & mask) != (y[i] & mask)) return false;
        }
        return true;
    }
}
