using System;
using System.Collections.Generic;
using System.Reflection;

namespace RAL.SteamBridge;

public static class NativeBridge
{
	public const uint TML_APPID = 1281930u;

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
			Console.WriteLine("[bridge] SteamInternal_SteamAPI_Init -> OK");
			return new object[1] { 0 };
		case "SteamInternal_GameServer_Init_V2":
			Console.WriteLine("[bridge] SteamInternal_GameServer_Init_V2 -> OK");
			return new object[1] { 0 };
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
			return new object[1] { 1281930u };
		case "ISteamUtils_IsSteamRunningOnSteamDeck":
			return new object[1] { false };
		case "ISteamUser_GetSteamID":
			return new object[1] { 76561198000000000uL };
		case "ISteamApps_BIsSubscribedApp":
		case "ISteamApps_BIsSubscribed":
		case "ISteamApps_BIsAppInstalled":
			return new object[1] { true };
		case "ISteamApps_GetAppBuildId":
			return new object[1] { 0 };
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
			if (name.Contains("GetISteam") || name.Contains("CreateInterface") || name.StartsWith("SteamAPI_Steam"))
			{
				return new object[1] { FAKE_INTERFACE };
			}
			return null;
		}
	}

	private static object[] Ugc(string name, string retType, object[] args)
	{
		switch (name)
		{
		case "ISteamUGC_CreateQueryAllUGCRequestPage":
		case "ISteamUGC_CreateQueryAllUGCRequestCursor":
			Console.WriteLine("[bridge] " + name + " -> handle");
			return new object[1] { 4097uL };
		case "ISteamUGC_SendQueryUGCRequest":
			Console.WriteLine("[bridge] ISteamUGC_SendQueryUGCRequest -> SteamAPICall_t");
			return new object[1] { 8194uL };
		case "ISteamUGC_ReleaseQueryUGCRequest":
			return new object[1] { true };
		case "ISteamUGC_GetItemState":
			return new object[1] { 0u };
		case "ISteamUGC_DownloadItem":
			Console.WriteLine("[bridge] ISteamUGC_DownloadItem -> 由 SteamKit2 接手（待接）");
			return new object[1] { true };
		case "ISteamUGC_GetItemInstallInfo":
			return new object[1] { false };
		case "ISteamUGC_GetQueryUGCResult":
			return new object[1] { true };
		case "ISteamUGC_GetWorkshopEULAStatus":
			return new object[1] { 12291uL };
		default:
			return null;
		}
	}
}
