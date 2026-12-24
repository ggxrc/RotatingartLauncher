using System.Net;
using System.Net.Sockets;
using System.Runtime.Loader;
using System.Text.Json;

internal static class WorkshopTest
{
    internal static void Run(string assembly, string lib)
    {
        AssemblyLoadContext.Default.Resolving += (ctx, name) => {
            var path = Path.GetFullPath(Path.Combine(lib, name.Name + ".dll"));
            return File.Exists(path) ? ctx.LoadFromAssemblyPath(path) : null;
        };
        var name = "ral-test-" + Guid.NewGuid();
        using var socket = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
        socket.Bind(new UnixDomainSocketEndPoint("\0" + name));
        socket.Listen(1);
        Environment.SetEnvironmentVariable("RAL_TML_WORKSHOP", name);
        var server = Task.Run(() => {
            using var client = socket.Accept();
            using var stream = new NetworkStream(client);
            using var reader = new BinaryReader(stream);
            var length = IPAddress.NetworkToHostOrder(reader.ReadInt32());
            if (length is < 1 or > 16384) throw new Exception("Invalid frame");
            using var doc = JsonDocument.Parse(reader.ReadBytes(length));
            var request = doc.RootElement;
            if (request.GetProperty("sort").GetInt32() != 12 ||
                request.GetProperty("search").GetString() != "ação" ||
                request.GetProperty("tags")[0].GetString() != "Library")
                throw new Exception("Query filters lost");
            // Success followed by QueryFiles protobuf with total=1 and one item.
            stream.Write(new byte[] { 1, 8, 1, 18, 0 });
        });
        var bridge = AssemblyLoadContext.Default.LoadFromAssemblyPath(Path.GetFullPath(assembly));
        var query = bridge.GetType("RAL.SteamBridge.Sk2", true)!.GetMethod("Query")!;
        var result = query.Invoke(null, new object[] { 1u, "ação", 50u, 11u, "", new[] { "Library" }, "", 7 })!;
        server.GetAwaiter().GetResult();
        var items = (System.Collections.IList)result.GetType().GetField("Items")!.GetValue(result)!;
        if (items.Count != 1) throw new Exception("Invalid Workshop response");
        Console.WriteLine("PASS Workshop socket, search filters and Steam protobuf");
    }
}
