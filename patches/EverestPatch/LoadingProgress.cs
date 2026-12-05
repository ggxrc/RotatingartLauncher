using HarmonyLib;
using System;
using System.Collections;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Threading;

namespace EverestPatch;

/// <summary>
/// Reports exact Everest mod-loading progress to the launcher overlay.
///
/// Everest loads each mod through its Loader.LoadMod(EverestModuleMetadata)
/// path; this patch hooks that method by reflection (no compile-time
/// reference to Celeste/Everest types, so it survives Everest updates) and
/// writes {"current":n,"total":m,"mod":"Name","done":bool} atomically to
/// .ral-everest-loading.json in the game directory (the process working
/// directory), where GameActivitySdl2 polls it. Every step is guarded: a
/// failure here must never break mod loading.
/// </summary>
public static class LoadingProgress
{
    private const string StatusFileName = ".ral-everest-loading.json";

    private static int _current;
    private static int _total;
    private static Assembly? _celesteAssembly;
    private static bool _applied;
    private static volatile bool _done;

    public static void Apply(Assembly celesteAssembly, Harmony harmony)
    {
        if (_applied) return;
        _applied = true;
        _celesteAssembly = celesteAssembly;
        WriteStatus("", done: false);

        var types = SafeGetTypes(celesteAssembly);
        var loadModMethods = types
            .SelectMany(t => SafeGetMethods(t))
            .Where(m => m.Name == "LoadMod"
                        && m.GetParameters().Length >= 1
                        && m.GetParameters()[0].ParameterType.Name == "EverestModuleMetadata"
                        && (m.DeclaringType?.Name.Contains("Loader") == true
                            || m.DeclaringType?.Name.Contains("Everest") == true))
            .ToList();

        foreach (var method in loadModMethods)
        {
            try
            {
                harmony.Patch(
                    method,
                    postfix: new HarmonyMethod(typeof(LoadingProgress), nameof(OnModLoaded)));
                Console.WriteLine(
                    $"[EverestPatch] Loading progress hook on {method.DeclaringType?.FullName}.LoadMod");
            }
            catch (Exception ex)
            {
                Console.WriteLine($"[EverestPatch] Loading progress hook failed: {ex.Message}");
            }
        }

        if (loadModMethods.Count == 0)
            Console.WriteLine("[EverestPatch] No Everest Loader.LoadMod found; overlay falls back to log tail.");

        // Completion signal from Everest's real entry points: mod loading
        // runs inside Loader.LoadAuto(), which Everest.Boot() calls during
        // startup (visible in Everest stack traces:
        // Everest.Boot -> Loader.LoadAuto -> Loader.LoadMod). A postfix on
        // either therefore means loading finished, unlike the earlier
        // guessed LoadMods/LoadAll names, which do not exist and never
        // fired, leaving the overlay up after the game had opened.
        foreach (var method in types
                     .SelectMany(t => SafeGetMethods(t))
                     .Where(m => (m.Name == "LoadAuto"
                                  && m.DeclaringType?.Name.Contains("Loader") == true)
                                 || (m.Name == "Boot"
                                     && m.DeclaringType?.Name == "Everest")
                                 || ((m.Name == "LoadMods" || m.Name == "LoadAllMods" || m.Name == "LoadAll")
                                     && m.DeclaringType?.Name.Contains("Loader") == true)))
        {
            try
            {
                harmony.Patch(
                    method,
                    postfix: new HarmonyMethod(typeof(LoadingProgress), nameof(OnAllModsLoaded)));
            }
            catch (Exception ex)
            {
                Console.WriteLine($"[EverestPatch] Loading completion hook failed: {ex.Message}");
            }
        }
    }

    public static void OnModLoaded(object[] __args)
    {
        // Once loading completed, later LoadMod calls (hot reload, delayed
        // mods) must not flip the status back to not-done.
        if (_done) return;
        try
        {
            var current = Interlocked.Increment(ref _current);
            if (_total < current) _total = Math.Max(_total, DiscoverTotal());
            var modName = ReadModName(__args?.FirstOrDefault());
            // Never conclude from current >= total here: the discovered
            // total can count mods that will not load (blacklisted or
            // delayed), so it may never be reached, and it can also be
            // undersized. Completion comes from LoadAuto/Boot above; the
            // overlay additionally dismisses itself on log evidence and
            // a short stall.
            WriteStatus(modName, done: false);
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Loading progress update failed: {ex.Message}");
        }
    }

    public static void OnAllModsLoaded()
    {
        try
        {
            _done = true;
            if (_total < _current) _total = _current;
            WriteStatus("", done: true);
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Loading completion update failed: {ex.Message}");
        }
    }

    private static string ReadModName(object? metadata)
    {
        if (metadata == null) return "";
        try
        {
            var name = metadata.GetType()
                .GetProperty("Name", BindingFlags.Public | BindingFlags.Instance)
                ?.GetValue(metadata) as string;
            return name ?? "";
        }
        catch
        {
            return "";
        }
    }

    /// <summary>
    /// Best-effort total: the largest static collection of
    /// EverestModuleMetadata exposed by Everest's Loader/Everest types.
    /// Returns 0 when Everest does not expose one; the overlay then shows
    /// the exact loaded count with an indeterminate bar.
    /// </summary>
    private static int DiscoverTotal()
    {
        if (_celesteAssembly == null) return 0;
        var best = 0;
        try
        {
            foreach (var type in SafeGetTypes(_celesteAssembly))
            {
                if (type.Name != "Loader" && type.Name != "Everest") continue;
                const BindingFlags flags = BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic;
                foreach (var field in type.GetFields(flags))
                    best = Math.Max(best, CountMetadata(SafeGetValue(() => field.GetValue(null))));
                foreach (var property in type.GetProperties(flags).Where(p => p.GetIndexParameters().Length == 0))
                    best = Math.Max(best, CountMetadata(SafeGetValue(() => property.GetValue(null))));
            }
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Loading total discovery failed: {ex.Message}");
        }
        return best;
    }

    private static object? SafeGetValue(Func<object?> getter)
    {
        try { return getter(); }
        catch { return null; }
    }

    private static int CountMetadata(object? value)
    {
        if (value is not IEnumerable enumerable || value is string) return 0;
        var count = 0;
        var metadataCount = 0;
        foreach (var item in enumerable)
        {
            count++;
            if (item?.GetType().Name == "EverestModuleMetadata") metadataCount++;
            if (count > 100_000) break;
        }
        return metadataCount > 0 && metadataCount == count ? count : 0;
    }

    private static void WriteStatus(string modName, bool done)
    {
        try
        {
            var json = "{\"current\":" + _current
                       + ",\"total\":" + _total
                       + ",\"mod\":\"" + EscapeJson(modName) + "\""
                       + ",\"done\":" + (done ? "true" : "false") + "}";
            var path = Path.Combine(Directory.GetCurrentDirectory(), StatusFileName);
            var tempPath = path + ".tmp";
            File.WriteAllText(tempPath, json);
            if (File.Exists(path)) File.Replace(tempPath, path, null);
            else File.Move(tempPath, path);
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Loading status write failed: {ex.Message}");
        }
    }

    private static string EscapeJson(string value) =>
        value.Replace("\\", "\\\\").Replace("\"", "\\\"")
            .Replace("\n", "\\n").Replace("\r", "\\r");

    private static Type[] SafeGetTypes(Assembly assembly)
    {
        try
        {
            return assembly.GetTypes();
        }
        catch (ReflectionTypeLoadException ex)
        {
            return ex.Types.Where(t => t != null).Cast<Type>().ToArray();
        }
        catch
        {
            return Array.Empty<Type>();
        }
    }

    private static MethodInfo[] SafeGetMethods(Type type)
    {
        try
        {
            return type.GetMethods(
                BindingFlags.Static | BindingFlags.Instance |
                BindingFlags.Public | BindingFlags.NonPublic |
                BindingFlags.DeclaredOnly);
        }
        catch
        {
            return Array.Empty<MethodInfo>();
        }
    }
}
