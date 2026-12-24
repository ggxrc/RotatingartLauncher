using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading.Tasks;

namespace RAL.SteamBridge;

public static class UgcStore
{
	public const uint TML_APPID = 1281930u;

	private static readonly ConcurrentDictionary<ulong, WsItem> Items = new ConcurrentDictionary<ulong, WsItem>();

	private static readonly ConcurrentDictionary<ulong, List<WsItem>> QueryResults = new ConcurrentDictionary<ulong, List<WsItem>>();

	private static readonly ConcurrentDictionary<ulong, string> QuerySearch = new ConcurrentDictionary<ulong, string>();

	private static readonly ConcurrentDictionary<ulong, uint> QueryPage = new ConcurrentDictionary<ulong, uint>();

	private static readonly ConcurrentDictionary<ulong, string> QueryCursor = new ConcurrentDictionary<ulong, string>();

	private static readonly ConcurrentDictionary<ulong, int> Downloaded = new ConcurrentDictionary<ulong, int>();

	public static readonly ConcurrentDictionary<ulong, long> KnownSizes = new ConcurrentDictionary<ulong, long>();

	private static ulong _nextQuery = 4096uL;

	private static readonly ConcurrentDictionary<ulong, bool> QueryIsDetails = new ConcurrentDictionary<ulong, bool>();

	private static readonly ConcurrentDictionary<ulong, List<ulong>> QueryIds = new ConcurrentDictionary<ulong, List<ulong>>();

	public static void Seed()
	{
		Items.Clear();
		Add(new WsItem
		{
			PubId = 2824688266uL,
			Title = "Calamity Mod Music",
			Owner = 76561198000000002uL,
			Description = "Calamity 的音乐包",
			TimeUpdated = 1760000000u,
			VotesUp = 12345u,
			VotesDown = 67u,
			Subs = 987654u,
			Favs = 45678u,
			FileName = "CalamityModMusic.tmod",
			Metadata = "name=CalamityModMusic\nauthor=Fabsol\nmodside=Both\nmodloaderversion=tModLoader v2025.4\nversion=2.0.2.1\nmodreferences=CalamityMod\nversionsummary=2025.4:2.0.2.1"
		});
		Add(new WsItem
		{
			PubId = 2824688800uL,
			Title = "Calamity Mod",
			Owner = 76561198000000003uL,
			Description = "泰拉瑞亚最大的内容 mod",
			TimeUpdated = 1760500000u,
			VotesUp = 54321u,
			VotesDown = 210u,
			Subs = 3210000u,
			Favs = 210000u,
			FileName = "CalamityMod.tmod",
			Metadata = "name=CalamityMod\nauthor=Fabsol\nmodside=Both\nmodloaderversion=tModLoader v2025.4\nversion=2.1.2.4\nmodreferences=\nversionsummary=2025.4:2.1.2.4"
		});
		Console.WriteLine($"[ugc] 假数据仓库就绪：{Items.Count} 个物品");
	}

	private static void Add(WsItem it)
	{
		it.KvTags.Add(("name", it.Metadata.Split('\n')[0].Split('=')[1]));
		it.KvTags.Add(("modside", "Both"));
		Items[it.PubId] = it;
	}

    private sealed class Filters
    {
        internal uint Sort;
        internal int Days = 7;
        internal string Name = "";
        internal List<string> Tags = new();
    }

    private static readonly ConcurrentDictionary<ulong, Filters> Options = new();
    private static readonly ConcurrentDictionary<ulong, byte> Subscribed = new();

    private static readonly Lazy<Task<ulong[]>> InitialSubscriptions = new(() => Task.Run(SubscriptionIds));
    internal static void LoadSubscriptions()
    {
        if (LauncherWorkshop.Connected) _ = InitialSubscriptions.Value;
    }

    private static ulong[] SubscriptionIds()
    {
        if (LauncherWorkshop.Connected)
        {
            var ids = LauncherWorkshop.Subscriptions();
            Subscribed.Clear();
            foreach (var id in ids) Subscribed[id] = 1;
            return ids;
        }
        return Directory.Exists(Downloader.ContentDir)
            ? Directory.GetDirectories(Downloader.ContentDir)
                .Select(path => ulong.TryParse(Path.GetFileName(path), out var id) ? id : 0UL)
                .Where(id => id != 0).ToArray()
            : Array.Empty<ulong>();
    }

	public static object[] Handle(string name, string retType, object[] args)
	{
		switch (name)
		{
		case "ISteamUGC_CreateQueryAllUGCRequestPage":
		case "ISteamUGC_CreateQueryAllUGCRequestCursor":
		{
			ulong num3 = ++_nextQuery;
			QueryResults[num3] = new List<WsItem>();
            Options[num3] = new Filters { Sort = StructKit.AsUInt(args[1]) };
			if (name.EndsWith("Page"))
			{
				QueryPage[num3] = StructKit.AsUInt(args[5]);
			}
			else
			{
				QueryPage[num3] = 1u;
				QueryCursor[num3] = StructKit.AsString(args[5]);
			}
			Console.WriteLine($"[ugc] {name} -> handle=0x{num3:X} ({QueryResults[num3].Count} 条)");
			return new object[1] { num3 };
		}
		case "ISteamUGC_CreateQueryUGCDetailsRequest":
		{
			ulong num7 = ++_nextQuery;
			Array array3 = args[1] as Array;
			List<ulong> list3 = new List<ulong>();
			if (array3 != null)
			{
				for (int num8 = 0; num8 < array3.Length; num8++)
				{
					object value8 = array3.GetValue(num8);
					if (value8 != null)
					{
						list3.Add(StructKit.AsULong(value8));
					}
				}
			}
			QueryIsDetails[num7] = true;
			QueryIds[num7] = list3;
			QueryResults[num7] = new List<WsItem>();
			QueryPage[num7] = 1u;
			Console.WriteLine($"[ugc] CreateQueryUGCDetailsRequest({list3.Count} 个 id) -> handle=0x{num7:X}");
			return new object[1] { num7 };
		}
		case "ISteamUGC_AddRequiredTag":
        case "ISteamUGC_AddRequiredKeyValueTag":
        case "ISteamUGC_SetRankedByTrendDays":
        {
            var filter = Options.GetOrAdd(StructKit.AsULong(args[1]), _ => new Filters());
            if (name == "ISteamUGC_AddRequiredTag") filter.Tags.Add(StructKit.AsString(args[2]));
            else if (name == "ISteamUGC_SetRankedByTrendDays") filter.Days = StructKit.AsInt(args[2]);
            else if (StructKit.AsString(args[2]) == "name") filter.Name = StructKit.AsString(args[3]);
            return new object[] { true };
        }
        case "ISteamUGC_SetSearchText":
		{
			ulong key8 = StructKit.AsULong(args[1]);
			string s3 = StructKit.AsString(args[2]);
			QuerySearch[key8] = s3;
			if (QueryResults.TryGetValue(key8, out var value16))
			{
				QueryResults[key8] = value16.FindAll((WsItem wsItem3) => s3.Length == 0 || wsItem3.Title.Contains(s3, StringComparison.OrdinalIgnoreCase));
			}
			Console.WriteLine($"[ugc] SetSearchText('{s3}') -> {QueryResults[key8].Count} 条");
			return new object[1] { true };
		}
		case "ISteamUGC_SetReturnChildren":
		case "ISteamUGC_SetReturnMetadata":
		case "ISteamUGC_SetReturnKeyValueTags":
		case "ISteamUGC_SetReturnPlaytimeStats":
		case "ISteamUGC_SetAllowCachedResponse":
		case "ISteamUGC_SetLanguage":
			return new object[1] { true };
		case "ISteamUGC_SendQueryUGCRequest":
		{
			ulong h = StructKit.AsULong(args[1]);
			ulong call = Dispatch.NewHandle();
			if (!QueryResults.ContainsKey(h))
			{
				Console.WriteLine($"[ugc] SendQueryUGCRequest(未知 handle=0x{h:X}) -> 直接交付失败，避免挂死");
				Dispatch.QueueWith(call, "SteamUGCQueryCompleted_t", delegate(object o)
				{
					StructKit.SetAuto(o, "m_handle", h);
					StructKit.SetAuto(o, "m_eResult", 2);
					StructKit.SetAuto(o, "m_unNumResultsReturned", 0u);
					StructKit.SetAuto(o, "m_unTotalMatchingResults", 0u);
				});
				return new object[1] { call };
			}
			if (QueryIsDetails.TryGetValue(h, out var value2) && value2)
			{
				List<ulong> value3;
				List<ulong> ids = (QueryIds.TryGetValue(h, out value3) ? value3 : new List<ulong>());
				Console.WriteLine($"[ugc] SendQueryUGCRequest(按 ID, {ids.Count} 个) -> call=0x{call:X}");
				Task.Run(delegate
				{
					List<WsItem> items;
					try
					{
						items = Sk2.Details(ids);
					}
					catch (Exception ex)
					{
						Console.WriteLine("[ugc] 按 ID 查询失败，交付失败结果: " + ex.GetType().Name + ": " + ex.Message);
						Dispatch.QueueWith(call, "SteamUGCQueryCompleted_t", delegate(object o)
						{
							StructKit.SetAuto(o, "m_handle", h);
							StructKit.SetAuto(o, "m_eResult", 2);
							StructKit.SetAuto(o, "m_unNumResultsReturned", 0u);
							StructKit.SetAuto(o, "m_unTotalMatchingResults", 0u);
							StructKit.EnsureArrays(o);
						});
						return;
					}
					QueryResults[h] = items;
					foreach (WsItem item in items)
					{
						if (item.FileSize > 0)
						{
							KnownSizes[item.PubId] = item.FileSize;
						}
					}
					Dispatch.QueueWith(call, "SteamUGCQueryCompleted_t", delegate(object o)
					{
						StructKit.SetAuto(o, "m_handle", h);
						StructKit.SetAuto(o, "m_eResult", 1);
						StructKit.SetAuto(o, "m_unNumResultsReturned", (uint)items.Count);
						StructKit.SetAuto(o, "m_unTotalMatchingResults", (uint)items.Count);
						StructKit.EnsureArrays(o);
					});
				});
				return new object[1] { call };
			}
			uint value4;
			uint page = ((!QueryPage.TryGetValue(h, out value4)) ? 1u : value4);
			string value5;
			string search = (QuerySearch.TryGetValue(h, out value5) ? value5 : "");
			Console.WriteLine($"[ugc] SendQueryUGCRequest(handle=0x{h:X}, page={page}, search='{search}') -> call=0x{call:X}（后台查 Steam）");
			string value6;
			string cursor = (QueryCursor.TryGetValue(h, out value6) ? value6 : "");
            var filters = Options.GetOrAdd(h, _ => new Filters());
			Task.Run(delegate
			{
				List<WsItem> items;
				uint total;
				string next;
				try
				{
					Sk2.QueryResult queryResult = Sk2.Query(page, search, 50u, filters.Sort, cursor, filters.Tags.ToArray(), filters.Name, filters.Days);
					items = queryResult.Items;
					total = queryResult.Total;
					next = queryResult.NextCursor;
				}
				catch (Exception ex)
				{
					Console.WriteLine("[ugc] 查询失败，交付失败结果: " + ex.GetType().Name + ": " + ex.Message);
					Dispatch.QueueWith(call, "SteamUGCQueryCompleted_t", delegate(object o)
					{
						StructKit.SetAuto(o, "m_handle", h);
						StructKit.SetAuto(o, "m_eResult", 2);
						StructKit.SetAuto(o, "m_unNumResultsReturned", 0u);
						StructKit.SetAuto(o, "m_unTotalMatchingResults", 0u);
						StructKit.EnsureArrays(o);
					});
					return;
				}
				if (string.IsNullOrEmpty(next) || next == cursor)
				{
					next = "*";
				}
				QueryResults[h] = items;
				QueryCursor[h] = next;
				foreach (WsItem item2 in items)
				{
					if (item2.FileSize > 0)
					{
						KnownSizes[item2.PubId] = item2.FileSize;
					}
				}
				Dispatch.QueueWith(call, "SteamUGCQueryCompleted_t", delegate(object o)
				{
					StructKit.SetAuto(o, "m_handle", h);
					StructKit.SetAuto(o, "m_eResult", 1);
					StructKit.SetAuto(o, "m_unNumResultsReturned", (uint)items.Count);
					StructKit.SetAuto(o, "m_unTotalMatchingResults", total);
					StructKit.SetAuto(o, "m_bCachedData", false);
					StructKit.EnsureArrays(o);
					byte[] array5 = (byte[])StructKit.Get(o, "m_rgchNextCursor_");
					byte[] bytes = Encoding.UTF8.GetBytes(next);
					Array.Copy(bytes, array5, Math.Min(bytes.Length, array5.Length - 1));
				});
			});
			return new object[1] { call };
		}
		case "ISteamUGC_ReleaseQueryUGCRequest":
		{
			{
                var handle = StructKit.AsULong(args[1]);
                Options.TryRemove(handle, out _);
                QueryResults.TryRemove(handle, out _);
                QuerySearch.TryRemove(handle, out _);
                QueryPage.TryRemove(handle, out _);
                QueryCursor.TryRemove(handle, out _);
                QueryIds.TryRemove(handle, out _);
                QueryIsDetails.TryRemove(handle, out _);
            }
			return new object[1] { true };
		}
		case "ISteamUGC_GetQueryUGCResult":
		{
			ulong key2 = StructKit.AsULong(args[1]);
			uint num5 = StructKit.AsUInt(args[2]);
			List<WsItem> value7;
			List<WsItem> list2 = (QueryResults.TryGetValue(key2, out value7) ? value7 : new List<WsItem>());
			if (num5 < list2.Count)
			{
				WsItem wsItem = list2[(int)num5];
				object obj = args[3];
				StructKit.SetAuto(obj, "m_nPublishedFileId", wsItem.PubId);
				StructKit.SetAuto(obj, "m_eResult", 1);
				StructKit.SetAuto(obj, "m_eFileType", 0);
				StructKit.SetAuto(obj, "m_nConsumerAppID", 1281930u);
				StructKit.SetAuto(obj, "m_nCreatorAppID", 1281930u);
				StructKit.SetAuto(obj, "m_ulSteamIDOwner", wsItem.Owner);
				StructKit.SetAuto(obj, "m_rtimeUpdated", wsItem.TimeUpdated);
				StructKit.SetAuto(obj, "m_unVotesUp", wsItem.VotesUp);
				StructKit.SetAuto(obj, "m_unVotesDown", wsItem.VotesDown);
				StructKit.SetAuto(obj, "m_bBanned", wsItem.Banned);
				StructKit.SetAuto(obj, "m_unNumChildren", (uint)wsItem.Children.Count);
				StructKit.EnsureArrays(obj);
				StructKit.SetUtf8(obj, "m_rgchTitle_", wsItem.Title);
				StructKit.SetUtf8(obj, "m_rgchDescription_", wsItem.Description);
				StructKit.SetUtf8(obj, "m_rgchTags_", string.Join(",", wsItem.Tags));
				StructKit.SetUtf8(obj, "m_pchFileName_", wsItem.FileName);
				StructKit.SetUtf8(obj, "m_rgchURL_", $"https://steamcommunity.com/sharedfiles/filedetails/?id={wsItem.PubId}");
				return new object[5] { true, null, null, null, obj };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetQueryUGCMetadata":
		{
			ulong key3 = StructKit.AsULong(args[1]);
			uint num9 = StructKit.AsUInt(args[2]);
			List<WsItem> value9;
			List<WsItem> list4 = (QueryResults.TryGetValue(key3, out value9) ? value9 : new List<WsItem>());
			if (num9 < list4.Count)
			{
				StructKit.WriteUtf8ToPtr((nint)args[3], StructKit.AsUInt(args[4]), list4[(int)num9].Metadata);
				return new object[1] { true };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetQueryUGCPreviewURL":
		{
			ulong key4 = StructKit.AsULong(args[1]);
			uint num10 = StructKit.AsUInt(args[2]);
			List<WsItem> value10;
			List<WsItem> list5 = (QueryResults.TryGetValue(key4, out value10) ? value10 : new List<WsItem>());
			if (num10 < list5.Count)
			{
				StructKit.WriteUtf8ToPtr((nint)args[3], StructKit.AsUInt(args[4]), list5[(int)num10].PreviewUrl);
				return new object[1] { true };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetQueryUGCNumKeyValueTags":
		{
			ulong key = StructKit.AsULong(args[1]);
			uint num4 = StructKit.AsUInt(args[2]);
			List<WsItem> value;
			List<WsItem> list = (QueryResults.TryGetValue(key, out value) ? value : new List<WsItem>());
			return new object[1] { (num4 < list.Count) ? ((uint)list[(int)num4].KvTags.Count) : 0u };
		}
		case "ISteamUGC_GetQueryUGCKeyValueTag":
		{
			ulong key7 = StructKit.AsULong(args[1]);
			uint num19 = StructKit.AsUInt(args[2]);
			uint num20 = StructKit.AsUInt(args[3]);
			List<WsItem> value15;
			List<WsItem> list8 = (QueryResults.TryGetValue(key7, out value15) ? value15 : new List<WsItem>());
			if (num19 < list8.Count && num20 < list8[(int)num19].KvTags.Count)
			{
				var (s, s2) = list8[(int)num19].KvTags[(int)num20];
				StructKit.WriteUtf8ToPtr((nint)args[4], StructKit.AsUInt(args[5]), s);
				StructKit.WriteUtf8ToPtr((nint)args[6], StructKit.AsUInt(args[7]), s2);
				return new object[1] { true };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetQueryUGCStatistic":
		{
			ulong key5 = StructKit.AsULong(args[1]);
			uint num11 = StructKit.AsUInt(args[2]);
			ulong num12 = 0uL;
			List<WsItem> value11;
			List<WsItem> list6 = (QueryResults.TryGetValue(key5, out value11) ? value11 : new List<WsItem>());
			if (num11 < list6.Count)
			{
				WsItem wsItem2 = list6[(int)num11];
				num12 = StructKit.AsInt(args[3]) switch
				{
					0 => wsItem2.Subs, 
					1 => wsItem2.Favs, 
					2 => wsItem2.Favs, 
					3 => wsItem2.Subs, 
					_ => 0uL, 
				};
			}
			return new object[6] { true, null, null, null, null, num12 };
		}
		case "ISteamUGC_GetQueryUGCChildren":
		{
			ulong key6 = StructKit.AsULong(args[1]);
			uint num15 = StructKit.AsUInt(args[2]);
			List<WsItem> value13;
			List<WsItem> list7 = (QueryResults.TryGetValue(key6, out value13) ? value13 : new List<WsItem>());
			if (num15 < list7.Count)
			{
				List<ulong> children = list7[(int)num15].Children;
				Array array4 = args[3] as Array;
				uint num16 = StructKit.AsUInt(args[4]);
				if (array4 != null)
				{
					int num17 = Math.Min(children.Count, array4.Length);
					if (num16 != 0)
					{
						num17 = Math.Min(num17, (int)num16);
					}
					for (int num18 = 0; num18 < num17; num18++)
					{
						array4.SetValue(StructKit.Make("PublishedFileId_t", "m_PublishedFileId", children[num18]), num18);
					}
				}
				return new object[1] { children.Count > 0 };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetItemState":
		{
			ulong id2 = StructKit.AsULong(args[1]);
			Downloader.Job job = Downloader.Get(id2);
			if (job != null && !job.Done && !job.Failed)
			{
				return new object[1] { 24u };
			}
			bool installed = Downloader.IsInstalled(id2);
            bool subscribed = LauncherWorkshop.Connected ? Subscribed.ContainsKey(id2) : installed;
            return new object[] { (installed ? 4u : 0u) | (subscribed ? 1u : 0u) };
		}
		case "ISteamUGC_GetItemInstallInfo":
		{
			ulong id = StructKit.AsULong(args[1]);
			if (Downloader.IsInstalled(id))
			{
				string text = Downloader.ItemPath(id);
				ulong num = (ulong)Downloader.DirSize(text);
				uint num2 = (uint)DateTimeOffset.UtcNow.ToUnixTimeSeconds();
				StructKit.WriteUtf8ToPtr((nint)args[3], StructKit.AsUInt(args[4]), text);
				return new object[7] { true, null, null, num, null, null, num2 };
			}
			return new object[1] { false };
		}
		case "ISteamUGC_GetItemDownloadInfo":
		{
			Downloader.Job job2 = Downloader.Get(StructKit.AsULong(args[1]));
			if (job2 != null)
			{
				return new object[5]
				{
					true,
					null,
					null,
					(ulong)Math.Min(job2.OnDisk, job2.Total),
					(ulong)Math.Max(job2.Total, 1L)
				};
			}
			return new object[1] { false };
		}
		case "ISteamUGC_DownloadItem":
		{
			ulong num13 = StructKit.AsULong(args[1]);
			long value12;
			long num14 = (KnownSizes.TryGetValue(num13, out value12) ? value12 : 0);
			Console.WriteLine($"[ugc] DownloadItem({num13}) -> DepotDownloader 子进程（已知大小 {num14}）");
			return new object[1] { Downloader.Start(num13, num14) };
		}
		case "ISteamUGC_GetWorkshopEULAStatus":
			return new object[1] { Dispatch.Queue("WorkshopEULAStatus_t", delegate(object o)
			{
				StructKit.SetAuto(o, "m_eResult", 1);
				StructKit.Set(o, "m_bNeedsAction", false);
			}) };
        case "ISteamUGC_SubscribeItem":
        case "ISteamUGC_UnsubscribeItem":
        {
            if (!LauncherWorkshop.Connected) return null;
            var id = StructKit.AsULong(args[1]);
            var subscribe = name == "ISteamUGC_SubscribeItem";
            var call = Dispatch.NewHandle();
            Task.Run(() => {
                bool ok = false;
                try
                {
                    LauncherWorkshop.Request(new { op = subscribe ? "subscribe" : "unsubscribe", id });
                    if (subscribe) Subscribed[id] = 1;
                    else Subscribed.TryRemove(id, out _);
                    ok = true;
                }
                catch (Exception e) { Console.WriteLine("[ugc] " + e.Message); }
                Dispatch.QueueWith(call, subscribe ? "RemoteStorageSubscribePublishedFileResult_t" :
                    "RemoteStorageUnsubscribePublishedFileResult_t", o => {
                        StructKit.SetAuto(o, "m_eResult", ok ? 1 : 2);
                        StructKit.SetAuto(o, "m_nPublishedFileId", id);
                    });
            });
            return new object[] { call };
        }
        case "ISteamUGC_GetNumSubscribedItems":
            if (!LauncherWorkshop.Connected) return new object[] { (uint)SubscriptionIds().Length };
            InitialSubscriptions.Value.GetAwaiter().GetResult();
            return new object[] { (uint)Subscribed.Count };
        case "ISteamUGC_GetSubscribedItems":
        {
            if (LauncherWorkshop.Connected) InitialSubscriptions.Value.GetAwaiter().GetResult();
            var ids = LauncherWorkshop.Connected ? Subscribed.Keys.ToArray() : SubscriptionIds();
            if (args[1] is not Array array) return new object[] { 0u };
            int count = Math.Min(ids.Length, Math.Min(array.Length, StructKit.AsInt(args[2])));
            for (int i = 0; i < count; i++)
                array.SetValue(StructKit.Make("PublishedFileId_t", "m_PublishedFileId", ids[i]), i);
            return new object[] { (uint)count };
        }
		default:
			return null;
		}
	}
}
