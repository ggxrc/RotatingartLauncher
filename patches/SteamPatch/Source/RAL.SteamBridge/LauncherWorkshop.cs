using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace RAL.SteamBridge;

internal static class LauncherWorkshop
{
    private static readonly string Endpoint = Environment.GetEnvironmentVariable("RAL_TML_WORKSHOP");
    internal static bool Connected => !string.IsNullOrEmpty(Endpoint);
    internal static ulong SteamId => Connected && ulong.TryParse(Environment.GetEnvironmentVariable("RAL_STEAM_ID"), out var id) ? id : 0;

    // Android LocalServerSocket binds an abstract Linux address. No TCP or credentials.
    internal static byte[] Request(object request, int timeout = 35000)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(request);
        using var socket = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
        socket.ReceiveTimeout = timeout;
        socket.SendTimeout = 5000;
        socket.Connect(new UnixDomainSocketEndPoint("\0" + Endpoint));
        using var stream = new NetworkStream(socket);
        stream.Write(BitConverter.GetBytes(IPAddress.HostToNetworkOrder(bytes.Length)));
        stream.Write(bytes);
        if (stream.ReadByte() != 1)
            throw new IOException("Workshop request rejected by launcher");
        using var result = new MemoryStream();
        stream.CopyTo(result);
        return result.ToArray();
    }

    internal static T Read<T>(object request)
    {
        using var stream = new MemoryStream(Request(request));
        return ProtoBuf.Serializer.Deserialize<T>(stream);
    }

    internal static ulong[] Subscriptions() =>
        Encoding.UTF8.GetString(Request(new { op = "subscriptions" })).Split(',', StringSplitOptions.RemoveEmptyEntries)
            .Select(s => ulong.Parse(s)).ToArray();
}
