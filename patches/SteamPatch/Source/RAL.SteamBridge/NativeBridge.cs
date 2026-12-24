using System;
using System.Collections.Generic;
using System.Reflection;

namespace RAL.SteamBridge;

public static class NativeBridge
{
	public const uint TML_APPID = 1281930u;

	public const uint TERRARIA_APPID = 105600u;

	public const uint CELESTE_APPID = 504230u;

	/// <summary>
	/// AppID do jogo em execução: tModLoader quando o tModLoader.dll está na pasta do processo,
	/// Celeste/Everest quando há Celeste.dll, senão Terraria (build Steam vanilla, que exige
	/// SteamAPI.Init para abrir).
	/// </summary>
	public static uint AppId => ResolveAppId();

	private static uint ResolveAppId()
	{
		string baseDir = AppContext.BaseDirectory;
		if (System.IO.File.Exists(System.IO.Path.Combine(baseDir, "tModLoader.dll")))
		{
			return TML_APPID;
		}
		if (System.IO.File.Exists(System.IO.Path.Combine(baseDir, "Celeste.dll")))
		{
			return CELESTE_APPID;
		}
		return TERRARIA_APPID;
	}

	/// <summary>
	/// Ponteiro nativo (ANSI) para "english", devolvido por ISteamApps_GetCurrentGameLanguage.
	/// Celeste grava esse valor em Settings.Language na primeira execução; null quebraria o carregamento de textos.
	/// </summary>
	private static nint _englishPtr;

	private static nint EnglishPtr
	{
		get
		{
			if (_englishPtr == 0)
			{
				_englishPtr = System.Runtime.InteropServices.Marshal.StringToHGlobalAnsi("english");
			}
			return _englishPtr;
		}
	}

	public const ulong FAKE_STEAMID = 76561198000000000uL;

	private static readonly nint FAKE_INTERFACE = 1587544064;

	public static int CallCount;

	public static readonly List<string> Seen = new List<string>();

	private static readonly HashSet<string> _reported = new HashSet<string>();

	public static void Bind(Assembly swAssembly)
	{
		StructKit.Sw = swAssembly;
		Console.WriteLine($"[bridge] 已绑定 Steamworks.NET: {swAssembly.GetName().Name} {swAssembly.GetName().Version}");
	}

	public static object[] Invoke(string name, string retType, object[] args)
	{
		try
		{
			return InvokeInner(name, retType, args);
		}
		catch (Exception ex)
		{
			if (_reported.Add(name))
			{
				Console.WriteLine($"[bridge][错误] {name}: {ex.GetType().Name}: {ex.Message}\n{ex.StackTrace}");
			}
			return null;
		}
	}

	private static object[] InvokeInner(string name, string retType, object[] args)
	{
		CallCount++;
		if (Seen.Count < 400 && !Seen.Contains(name))
		{
			Seen.Add(name);
		}
		if (name.StartsWith("SteamAPI_ManualDispatch_"))
		{
			switch (name)
			{
			case "SteamAPI_ManualDispatch_RunFrame":
				return Dispatch.RunFrame(args);
			case "SteamAPI_ManualDispatch_GetNextCallback":
				return Dispatch.GetNextCallback(args);
			case "SteamAPI_ManualDispatch_GetAPICallResult":
				return Dispatch.GetAPICallResult(args);
			case "SteamAPI_ManualDispatch_FreeLastCallback":
				return Dispatch.FreeLastCallback(args);
			}
		}
		if (name.StartsWith("ISteamUGC_"))
		{
			return UgcStore.Handle(name, retType, args);
		}
		switch (name)
		{
		case "SteamInternal_SteamAPI_Init":
            UgcStore.LoadSubscriptions();
			Console.WriteLine("[bridge] SteamInternal_SteamAPI_Init -> OK");
			return new object[1] { 0 };
		case "SteamInternal_GameServer_Init_V2":
			Console.WriteLine("[bridge] SteamInternal_GameServer_Init_V2 -> OK");
			return new object[1] { 0 };
		case "SteamAPI_Init":
		case "SteamAPI_InitSafe":
            UgcStore.LoadSubscriptions();
            return new object[] { true };
		case "SteamGameServer_Init":
			// Steamworks.NET antigo (Terraria vanilla) inicializa por estas entradas e espera bool
			Console.WriteLine("[bridge] " + name + " -> true");
			return new object[1] { true };
		case "SteamAPI_RestartAppIfNecessary":
			return new object[1] { false };
		case "SteamAPI_Shutdown":
			Console.WriteLine("[bridge] SteamAPI_Shutdown");
			return null;
		case "SteamAPI_RunCallbacks":
			return null;
		case "SteamInternal_CreateInterface":
		case "SteamInternal_FindOrCreateUserInterface":
		case "SteamInternal_FindOrCreateGameServerInterface":
			return new object[1] { FAKE_INTERFACE };
		case "SteamAPI_GetHSteamPipe":
		case "SteamAPI_GetHSteamUser":
			return new object[1] { 1 };
		case "SteamGameServer_GetHSteamPipe":
		case "SteamGameServer_GetHSteamUser":
			return new object[1] { 2 };
		case "ISteamUtils_GetAppID":
			return new object[1] { AppId };
		case "ISteamUtils_IsSteamRunningOnSteamDeck":
			return new object[1] { false };
		case "ISteamApps_GetAppOwner":
            return new object[] { LauncherWorkshop.SteamId };
        case "ISteamApps_GetAppInstallDir":
        {
            if (LauncherWorkshop.SteamId == 0) return new object[] { 0u };
            var path = StructKit.AsUInt(args[1]) switch {
                TERRARIA_APPID => System.IO.Path.GetFullPath(System.IO.Path.Combine(Downloader.InstallDir, "..", "Terraria")),
                TML_APPID => Downloader.InstallDir,
                _ => ""
            };
            var size = (uint)System.Text.Encoding.UTF8.GetByteCount(path);
            if (size >= StructKit.AsUInt(args[3])) return new object[] { 0u };
            StructKit.WriteUtf8ToPtr((nint)args[2], StructKit.AsUInt(args[3]), path);
            return new object[] { size };
        }
        case "ISteamUser_GetSteamID":
			return new object[1] { LauncherWorkshop.SteamId != 0 ? LauncherWorkshop.SteamId : FAKE_STEAMID };
        case "ISteamUser_BLoggedOn":
            return new object[] { LauncherWorkshop.SteamId != 0 };
		case "ISteamApps_BIsSubscribedApp":
		case "ISteamApps_BIsSubscribed":
		case "ISteamApps_BIsAppInstalled":
            if (LauncherWorkshop.Connected)
                return new object[] { LauncherWorkshop.SteamId != 0 &&
                    (args.Length == 1 || StructKit.AsUInt(args[1]) is TML_APPID or TERRARIA_APPID) };
			return new object[1] { true };
		case "ISteamApps_GetAppBuildId":
			return new object[1] { 0 };
		case "ISteamApps_GetCurrentGameLanguage":
		case "ISteamApps_GetAvailableGameLanguages":
			return new object[1] { EnglishPtr };
		case "ISteamRemoteStorage_IsCloudEnabledForAccount":
		case "ISteamRemoteStorage_IsCloudEnabledForApp":
			return new object[1] { false };
		case "SteamAPI_IsSteamRunning":
			return new object[1] { true };
		case "ISteamGameServer_LogOnAnonymous":
			Console.WriteLine("[bridge] ISteamGameServer_LogOnAnonymous -> 匿名会话");
			return null;
		case "ISteamGameServer_SetProduct":
		case "ISteamGameServer_SetModDir":
		case "ISteamGameServer_SetDedicatedServer":
		case "ISteamGameServer_SetGameDescription":
			return null;
		default:
			// Acessores antigos sem prefixo (SteamClient(), SteamUser()...) também precisam de ponteiro não nulo
			bool legacyAccessor = retType == "System.IntPtr" && name.StartsWith("Steam") && !name.Contains('_');
			if (legacyAccessor || name.Contains("GetISteam") || name.Contains("CreateInterface") || name.StartsWith("SteamAPI_Steam"))
			{
				return new object[1] { FAKE_INTERFACE };
			}
			return null;
		}
	}
}
