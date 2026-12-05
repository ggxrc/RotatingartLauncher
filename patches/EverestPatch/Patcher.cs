using HarmonyLib;
using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.Loader;

namespace EverestPatch;

/// <summary>
/// Everest 补丁程序集
/// </summary>
public static class Patcher
{
    private static Harmony? _harmony;

    /// <summary>
    /// 补丁初始化方法
    /// 会在游戏程序集加载前被自动调用
    /// </summary>
    public static int Initialize(IntPtr arg, int sizeBytes)
    {
        try
        {
            Console.WriteLine("========================================");
            Console.WriteLine("[EverestPatch] Initializing Android fix patch...");
            Console.WriteLine("========================================");


            // 应用 Harmony 补丁
            ApplyHarmonyPatches();

            Console.WriteLine("[EverestPatch] Patch initialized successfully");
            Console.WriteLine("========================================");

            return 0; // 成功
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] ERROR: {ex.Message}");
            Console.WriteLine($"[EverestPatch] Stack: {ex.StackTrace}");
            return -1; // 失败
        }
    }

   

    /// <summary>
    /// 应用 Harmony 补丁
    /// </summary>
    private static void ApplyHarmonyPatches()
    {
        try
        {
            _harmony = new Harmony("com.ralaunch.everest.patch");
            
            // 从已加载的程序集中查找 celeste
            var loadedAssemblies = AppDomain.CurrentDomain.GetAssemblies();
            var miniInstallerAssembly = loadedAssemblies.FirstOrDefault(a => a.GetName().Name == "Celeste");

            if (miniInstallerAssembly != null)
            {
            
                ApplyPatchesInternal(miniInstallerAssembly);
                
            }
            else
            {
               
                AppDomain.CurrentDomain.AssemblyLoad += OnAssemblyLoaded;
            }
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Failed to apply Harmony patches: {ex.Message}");
            throw;
        }
    }

    /// <summary>
    /// 当程序集加载时触发
    /// </summary>
    private static void OnAssemblyLoaded(object? sender, AssemblyLoadEventArgs args)
    {
        try
        {
            var assemblyName = args.LoadedAssembly.GetName().Name;

            // 检查是否是 Celeste 程序集
            if (assemblyName == "Celeste")
            {
                ApplyPatchesInternal(args.LoadedAssembly);
                
                // 移除事件监听器，避免重复处理
                AppDomain.CurrentDomain.AssemblyLoad -= OnAssemblyLoaded;
            }
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[EverestPatch] Error in OnAssemblyLoaded: {ex.Message}");
            Console.WriteLine($"[EverestPatch] Stack: {ex.StackTrace}");
        }
    }
    
    /// <summary>
    /// 内部补丁应用方法
    /// </summary>
    private static void ApplyPatchesInternal(Assembly assembly)
    {
        CelesteModBOOTSetupNativeLibPathsHarmonyPatch(assembly);
        CelesteAudioInitHarmonyPatch(assembly);
        LoadingProgress.Apply(assembly, _harmony!);
    }

    /// <summary>
    /// SDL 导出的 JNI 辅助函数：若当前线程尚未附加到 JVM，则附加（线程退出时由 SDL 自动分离）。
    /// SDL helper that returns the JNIEnv of the calling thread, attaching the thread to the JVM
    /// first when needed (and detaching it automatically when the thread exits).
    /// </summary>
    [DllImport("SDL2", EntryPoint = "SDL_AndroidGetJNIEnv")]
    private static extern IntPtr SDL_AndroidGetJNIEnv();

    /// <summary>
    /// 给 Celeste.Audio.Init 打补丁：FMOD (Android) 初始化时会通过 JNI 获取 JNIEnv，
    /// 而 Celeste 在 GameLoader 工作线程（.NET 创建的原生线程，未附加到 JVM）里调用 Audio.Init，
    /// 导致 FMOD_JNI_GetEnv 失败、Studio.System.initialize 返回 ERR_INTERNAL。
    /// 在 Init 之前把当前线程附加到 JVM 即可。
    ///
    /// Patches Celeste.Audio.Init: on Android FMOD fetches the JNIEnv while initializing, but Celeste calls
    /// Audio.Init from its loader worker thread (a native thread created by .NET that is not attached to
    /// the JVM), so FMOD_JNI_GetEnv fails and Studio.System.initialize returns ERR_INTERNAL.
    /// Attaching the calling thread to the JVM right before Init fixes it.
    /// </summary>
    public static void CelesteAudioInitHarmonyPatch(Assembly assembly)
    {
        var audioType = assembly.GetType("Celeste.Audio");
        if (audioType == null)
        {
            Console.WriteLine("[EverestPatch] Celeste.Audio type not found");
            return;
        }

        var originalMethod = audioType.GetMethod(
            "Init",
            BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic,
            null,
            Type.EmptyTypes,
            null);

        if (originalMethod == null)
        {
            Console.WriteLine("[EverestPatch] Celeste.Audio.Init method not found");
            return;
        }

        _harmony!.Patch(originalMethod, prefix: new HarmonyMethod(typeof(Patcher), nameof(CelesteAudioInit_Prefix)));

        Console.WriteLine("[EverestPatch] Celeste.Audio.Init patch applied successfully!");
    }

    public static void CelesteAudioInit_Prefix()
    {
        try
        {
            IntPtr env = SDL_AndroidGetJNIEnv();
            Console.WriteLine(env != IntPtr.Zero
                ? "[EverestPatch] Attached Celeste.Audio.Init thread to the JVM (FMOD needs a JNIEnv)."
                : "[EverestPatch] SDL_AndroidGetJNIEnv returned null; FMOD initialization may fail.");
        }
        catch (Exception ex)
        {
            // Never block audio initialization because of the attach helper (e.g. non-Android hosts).
            Console.WriteLine($"[EverestPatch] Failed to attach thread to the JVM: {ex.Message}");
        }
    }

    public static void CelesteModBOOTSetupNativeLibPathsHarmonyPatch(Assembly assembly)
    {
        var bootType = assembly.GetType("Celeste.Mod.BOOT");
        
        if (bootType == null)
        {
            Console.WriteLine("[EverestPatch] Celeste.Mod.BOOT type not found");
            return;
        }
        
        // Get the MethodInfo for the method you want to patch
        var originalMethod = bootType.GetMethod("SetupNativeLibPaths", BindingFlags.Static | BindingFlags.NonPublic);
        
        if (originalMethod == null)
        {
            Console.WriteLine("[EverestPatch] BOOT.SetupNativeLibPaths method not found");
            return;
        }
        
        // Harmony instance lazy loading
        Harmony harmony = _harmony!;

        // Create the HarmonyMethod for the prefix
        HarmonyMethod prefix = new HarmonyMethod(typeof(Patcher), nameof(CelesteModBOOTSetupNativeLibPaths_Prefix));

        // Apply the patch
        harmony.Patch(originalMethod, prefix: prefix);

        Console.WriteLine("[EverestPatch] BOOT.SetupNativeLibPaths patch applied successfully!");
    }

    public static bool CelesteModBOOTSetupNativeLibPaths_Prefix()
    {
        Console.WriteLine("[EverestPatch] BOOT.SetupNativeLibPaths method is now a no-op.");
        return false; // Skip the original method
    }
}