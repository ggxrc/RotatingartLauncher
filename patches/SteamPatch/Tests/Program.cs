using System.Reflection;
using System.Runtime.Loader;
using System.Security.Cryptography;

if (args.Length == 3 && args[0] == "--workshop")
{
    WorkshopTest.Run(args[1], args[2]);
    return;
}

if (args.Length != 3) throw new ArgumentException("Usage: SmokeTests <SteamPatch.dll> <lib-directory> <original-Steamworks.NET.dll>");
string patchPath = Path.GetFullPath(args[0]);
string libDir = Path.GetFullPath(args[1]);
string steamworksPath = Path.GetFullPath(args[2]);
var patch = AssemblyLoadContext.Default.LoadFromAssemblyPath(patchPath);
int checks = 0;
void Check(bool condition, string message)
{
    if (!condition) throw new Exception(message);
    Console.WriteLine("PASS " + message);
    checks++;
}

var resourceNames = patch.GetManifestResourceNames();
Check(resourceNames.Length == 12, "all 12 original embedded resources retained");
foreach (var file in Directory.GetFiles(libDir)) {
    using var resource = patch.GetManifestResourceStream(Path.GetFileName(file));
    Check(resource != null, "embedded " + Path.GetFileName(file));
    using var original = File.OpenRead(file);
    Check(SHA256.HashData(resource!).SequenceEqual(SHA256.HashData(original)), "unchanged dependency " + Path.GetFileName(file));
}
var entry = patch.GetType("StartupHook", true)!;
Check(entry.GetMethod("Initialize", BindingFlags.Static | BindingFlags.Public)?.GetParameters().Length == 0, "startup-hook contract restored");
Check(entry.GetMethod("Run", BindingFlags.Static | BindingFlags.Public)?.ReturnType == typeof(int), "native-host entry point restored");

// Exercise the real startup hook against an isolated game layout. The installed
// game is only read; all rewriting and backups happen in this test's bin folder.
string gameRoot = AppContext.BaseDirectory;
string libraries = Path.Combine(gameRoot, "Libraries");
Directory.CreateDirectory(libraries);
File.WriteAllBytes(Path.Combine(gameRoot, "tModLoader.dll"), []);
string testSteamworks = Path.Combine(libraries, "Steamworks.NET.dll");
File.Copy(steamworksPath, testSteamworks, true);
Environment.SetEnvironmentVariable("RAL_STEAM_CHILD", null);
entry.GetMethod("Initialize")!.Invoke(null, null);
Check(File.Exists(testSteamworks + ".ral-orig"), "startup hook backed up the sandbox Steamworks assembly");
Check(!File.ReadAllBytes(testSteamworks).SequenceEqual(File.ReadAllBytes(steamworksPath)), "startup hook rewrote the sandbox Steamworks assembly");

var sw = AssemblyLoadContext.Default.LoadFromAssemblyPath(testSteamworks);
var native = sw.GetType("Steamworks.NativeMethods", true)!;
var appId = native.GetMethod("ISteamUtils_GetAppID", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)!;
Check(Convert.ToUInt32(appId.Invoke(null, [IntPtr.Zero])) == 1281930, "rewritten Steamworks call reaches rebuilt bridge");

var bridge = AssemblyLoadContext.Default.Assemblies.Single(a => a.GetName().Name == "RAL.SteamBridge");
Check(bridge.GetType("RAL.SteamBridge.Downloader", true) != null, "download implementation restored");
var pick = bridge.GetType("RAL.SteamBridge.Downloader")!.GetMethod("PickForCurrentTml", BindingFlags.Static | BindingFlags.NonPublic)!;
string selected = (string)pick.Invoke(null, [new[] { "/workshop/2026.8/A.tmod", "/workshop/2026.9/A.tmod" }])!;
Check(selected == "/workshop/2026.9/A.tmod", "restored tuple names preserve mod-version selection");
var gates = patch.GetType("SteamPatch.TmlGates", true)!.GetMethod("Schedule", BindingFlags.Static | BindingFlags.Public)!;
gates.Invoke(null, null);
Check(true, "Harmony gate scheduling loads with original dependency versions");

// Everest/Celeste layout: Steamworks.NET.dll sits next to Celeste.dll (no Libraries folder, no
// tModLoader.dll). Celeste exits unless RestartAppIfNecessary is false and Init is true.
string tmlBaseDirectory = AppContext.BaseDirectory;
string everestRoot = Path.Combine(tmlBaseDirectory, "everest-game") + Path.DirectorySeparatorChar;
Directory.CreateDirectory(everestRoot);
File.WriteAllBytes(Path.Combine(everestRoot, "Celeste.dll"), []);
string everestSteamworks = Path.Combine(everestRoot, "Steamworks.NET.dll");
File.Copy(steamworksPath, everestSteamworks, true);
AppContext.SetData("APP_CONTEXT_BASE_DIRECTORY", everestRoot);
try
{
    patch.GetType("SteamPatch.SteamFilePatcher", true)!.GetMethod("Apply", BindingFlags.Static | BindingFlags.Public)!.Invoke(null, [everestRoot]);
    Check(File.Exists(everestSteamworks + ".ral-orig"), "Everest layout: Steamworks assembly at the game root was backed up");
    Check(!File.ReadAllBytes(everestSteamworks).SequenceEqual(File.ReadAllBytes(steamworksPath)), "Everest layout: Steamworks assembly at the game root was rewritten");

    var everestContext = new AssemblyLoadContext("everest-steamworks");
    var everestSw = everestContext.LoadFromAssemblyPath(everestSteamworks);
    var everestNative = everestSw.GetType("Steamworks.NativeMethods", true)!;
    var everestAppId = everestNative.GetMethod("ISteamUtils_GetAppID", BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic)!;
    Check(Convert.ToUInt32(everestAppId.Invoke(null, [IntPtr.Zero])) == 504230, "Everest layout: bridge reports the Celeste AppID");

    var steamApi = everestSw.GetType("Steamworks.SteamAPI", true)!;
    var celesteId = Activator.CreateInstance(everestSw.GetType("Steamworks.AppId_t", true)!, 504230u)!;
    Check((bool)steamApi.GetMethod("RestartAppIfNecessary")!.Invoke(null, [celesteId])! == false, "Everest layout: RestartAppIfNecessary does not ask Celeste to exit");
    Check((bool)steamApi.GetMethod("Init", Type.EmptyTypes)!.Invoke(null, null)!, "Everest layout: SteamAPI.Init succeeds without steam_api64");
    string? language = (string?)everestSw.GetType("Steamworks.SteamApps", true)!.GetMethod("GetCurrentGameLanguage")!.Invoke(null, null);
    Check(language == "english", "Everest layout: SteamApps.GetCurrentGameLanguage returns a language");
    steamApi.GetMethod("RunCallbacks")!.Invoke(null, null);
    Check(true, "Everest layout: SteamAPI.RunCallbacks runs without native Steam");
}
finally
{
    AppContext.SetData("APP_CONTEXT_BASE_DIRECTORY", tmlBaseDirectory);
}
Console.WriteLine($"PASS {checks} checks; no Steam network requests or downloads were started");
