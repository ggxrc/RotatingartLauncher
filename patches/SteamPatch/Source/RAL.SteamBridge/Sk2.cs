using System;
using System.Collections.Generic;
using System.Linq;
using System.Net.Http;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using SteamKit2;
using SteamKit2.Discovery;
using SteamKit2.Internal;

namespace RAL.SteamBridge;

public static class Sk2
{
	private sealed class AndroidMachineInfo : IMachineInfoProvider
	{
		private static byte[] Guid16()
		{
			string s = "RAL-SteamBridge-tML-1281930";
			using SHA256 sHA = SHA256.Create();
			byte[] sourceArray = sHA.ComputeHash(Encoding.UTF8.GetBytes(s));
			byte[] array = new byte[16];
			Array.Copy(sourceArray, array, 16);
			return array;
		}

		public byte[] GetMachineGuid()
		{
			return Guid16();
		}

		public byte[] GetMacAddress()
		{
			return Guid16();
		}

		public byte[] GetDiskId()
		{
			return Guid16();
		}
	}

	private sealed class StaticCmList : IServerListProvider
	{
		private static readonly string[] Seeds = new string[11]
		{
			"155.133.226.75:27017", "155.133.225.21:27017", "155.133.225.20:27017", "162.254.195.71:27017", "162.254.195.66:27017", "162.254.194.52:27017", "205.196.6.148:27017", "205.196.6.134:27017", "103.28.54.169:27017", "103.10.124.125:27017",
			"45.121.184.22:27017"
		};

		public DateTime LastServerListRefresh => DateTime.UtcNow;

		public Task<IEnumerable<ServerRecord>> FetchServerListAsync()
		{
			List<ServerRecord> list = new List<ServerRecord>();
			string[] array = Seeds.OrderBy((string _) => Guid.NewGuid()).ToArray();
			for (int num = 0; num < array.Length; num++)
			{
				if (ServerRecord.TryCreateSocketServer(array[num], out ServerRecord serverRecord))
				{
					list.Add(serverRecord);
				}
			}
			Console.WriteLine($"[sk2] 使用内置 CM 列表: {list.Count} 个（不走 Web API）");
			return Task.FromResult((IEnumerable<ServerRecord>)list);
		}

		public Task UpdateServerListAsync(IEnumerable<ServerRecord> endpoints)
		{
			return Task.CompletedTask;
		}
	}

	public sealed class QueryResult
	{
		public List<WsItem> Items = new List<WsItem>();

		public uint Total;

		public string NextCursor = "*";
	}

	public const uint TML_APPID = 1281930u;

	private static SteamClient _client;

	private static CallbackManager _mgr;

	private static SteamUser _user;

	private static SteamUnifiedMessages _unified;

	private static PublishedFile _pf;

	private static readonly object _lock = new object();

	public static volatile bool LoggedOn;

	public static string Status = "未启动";

	public static int QueryCount;

	public static int DetailCount;

	private static readonly SemaphoreSlim _qGate = new SemaphoreSlim(1, 1);

	public static void Start()
	{
		lock (_lock)
		{
			if (_client != null)
			{
				return;
			}
			Console.WriteLine("[sk2] 初始化（匿名登入 Steam3）...");
			_client = new SteamClient(SteamConfiguration.Create(delegate(ISteamConfigurationBuilder b)
			{
				b.WithHttpClientFactory((HttpClientPurpose _) => MakeIpv4HttpClient()).WithProtocolTypes(ProtocolTypes.Tcp).WithServerListProvider(new StaticCmList())
					.WithMachineInfoProvider(new AndroidMachineInfo())
					.WithDirectoryFetch(allowDirectoryFetch: false);
			}));
			_mgr = new CallbackManager(_client);
			_user = _client.GetHandler<SteamUser>();
			_unified = _client.GetHandler<SteamUnifiedMessages>();
			_pf = _unified.CreateService<PublishedFile>();
			_mgr.Subscribe<SteamClient.ConnectedCallback>(delegate
			{
				Console.WriteLine("[sk2] 已连上 CM，发起匿名登入");
				Status = "连接成功，登入中";
				_user.LogOnAnonymous();
			});
			_mgr.Subscribe(delegate(SteamUser.LoggedOnCallback cb)
			{
				LoggedOn = cb.Result == EResult.OK;
				Status = cb.Result.ToString();
				Console.WriteLine($"[sk2] 登入结果: {cb.Result}  (LoggedOn={LoggedOn})");
			});
			_mgr.Subscribe<SteamClient.DisconnectedCallback>(delegate
			{
				LoggedOn = false;
				Status = "已断开";
				Console.WriteLine("[sk2] 连接断开，3 秒后重连");
				Task.Run(async delegate
				{
					await Task.Delay(3000);
					try
					{
						if (!LoggedOn)
						{
							_client.Connect();
						}
					}
					catch
					{
					}
				});
			});
			try
			{
				_client.Connect();
			}
			catch (Exception ex)
			{
				Console.WriteLine("[sk2] Connect 抛异常: " + ex.Message);
			}
			Thread thread = new Thread((ThreadStart)delegate
			{
				while (true)
				{
					try
					{
						_mgr.RunWaitCallbacks(TimeSpan.FromSeconds(1.0));
					}
					catch (Exception ex2)
					{
						Console.WriteLine("[sk2] pump 异常: " + ex2.Message);
						Thread.Sleep(1000);
					}
				}
			});
			thread.IsBackground = true;
			thread.Name = "sk2-pump";
			thread.Start();
		}
	}

	private static HttpClient MakeIpv4HttpClient()
	{
		HttpClient httpClient = new HttpClient(new SocketsHttpHandler
		{
			ConnectCallback = async delegate(SocketsHttpConnectionContext ctx, CancellationToken ct)
			{
				Socket socket = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp)
				{
					NoDelay = true
				};
				try
				{
					await socket.ConnectAsync(ctx.DnsEndPoint.Host, ctx.DnsEndPoint.Port, ct).ConfigureAwait(continueOnCapturedContext: false);
					return new NetworkStream(socket, ownsSocket: true);
				}
				catch
				{
					socket.Dispose();
					throw;
				}
			},
			SslOptions = 
			{
				RemoteCertificateValidationCallback = delegate(object sender, X509Certificate? cert, X509Chain? chain, SslPolicyErrors errors)
				{
					int num;
					switch (errors)
					{
					case SslPolicyErrors.None:
						return true;
					case SslPolicyErrors.RemoteCertificateChainErrors:
						num = ((chain != null) ? 1 : 0);
						break;
					default:
						num = 0;
						break;
					}
					bool flag = (byte)num != 0;
					if (flag)
					{
						X509ChainStatus[] chainStatus = chain.ChainStatus;
						foreach (X509ChainStatus x509ChainStatus in chainStatus)
						{
							if ((x509ChainStatus.Status & ~X509ChainStatusFlags.NotTimeValid) != X509ChainStatusFlags.NoError)
							{
								flag = false;
								break;
							}
						}
					}
					if (flag)
					{
						Console.WriteLine("[sk2] 备注: 放松了证书时间校验（本机时钟与证书有效期不符）");
						return true;
					}
					Console.WriteLine($"[sk2] TLS 校验失败: {errors}" + ((chain == null) ? "" : (" / " + string.Join(",", chain.ChainStatus.Select((X509ChainStatus x) => x.Status.ToString())))));
					return false;
				}
			}
		});
		httpClient.DefaultRequestHeaders.UserAgent.ParseAdd("RAL-SteamBridge/1.0");
		return httpClient;
	}

	public static bool WaitLoggedOn(int timeoutMs)
	{
		Start();
		int tickCount = Environment.TickCount;
		while (!LoggedOn && Environment.TickCount - tickCount < timeoutMs)
		{
			Thread.Sleep(50);
		}
		return LoggedOn;
	}

	public static QueryResult Query(uint page, string search, uint numPerPage, uint sortMode, string cursor = null,
        string[] tags = null, string name = "", int days = 7)
    {
        if (LauncherWorkshop.Connected)
        {
            // Steamworks EUGCQuery and PublishedFile query_type differ for these ranks.
            int sort = sortMode switch { 11 => 12, 12 => 9, 19 => 21, 1 => 1, 3 => 3, _ => 0 };
            var body = LauncherWorkshop.Read<CPublishedFile_QueryFiles_Response>(new {
                op = "search", search, page, sort, tags = tags ?? Array.Empty<string>(), name, days, cursor = cursor ?? ""
            });
            return new QueryResult {
                Items = body.publishedfiledetails.Select(Map).ToList(),
                Total = body.total, NextCursor = body.next_cursor ?? "*"
            };
        }
        if (!WaitLoggedOn(90000))
		{
			Console.WriteLine("[sk2] 90s 未能登入，放弃: " + Status);
			return new QueryResult();
		}
		CPublishedFile_QueryFiles_Request cPublishedFile_QueryFiles_Request = new CPublishedFile_QueryFiles_Request
		{
			query_type = 1u,
			page = page,
			numperpage = ((numPerPage == 0) ? 20u : numPerPage),
			creator_appid = 1281930u,
			appid = 1281930u,
			filetype = 0u,
			return_vote_data = true,
			return_tags = true,
			return_kv_tags = true,
			return_previews = true,
			return_metadata = true,
			return_children = true,
			return_short_description = true
		};
		if (!string.IsNullOrEmpty(search))
		{
			cPublishedFile_QueryFiles_Request.search_text = search;
		}
		if (!string.IsNullOrEmpty(cursor) && cursor != "*")
		{
			cPublishedFile_QueryFiles_Request.cursor = cursor;
		}
		_qGate.Wait();
		SteamUnifiedMessages.ServiceMethodResponse<CPublishedFile_QueryFiles_Response> result;
		try
		{
			result = _pf.QueryFiles(cPublishedFile_QueryFiles_Request).ToTask().GetAwaiter()
				.GetResult();
		}
		finally
		{
			_qGate.Release();
		}
		if (result.Result != EResult.OK)
		{
			Console.WriteLine($"[sk2] QueryFiles 失败: {result.Result}");
			return new QueryResult();
		}
		QueryResult queryResult = new QueryResult
		{
			Items = result.Body.publishedfiledetails.Select(Map).ToList(),
			Total = result.Body.total,
			NextCursor = (string.IsNullOrEmpty(result.Body.next_cursor) ? "*" : result.Body.next_cursor)
		};
		QueryCount++;
		Console.WriteLine($"[sk2] QueryFiles('{search}') -> {queryResult.Items.Count} 条 / 总 {queryResult.Total} / next_cursor={queryResult.NextCursor}");
		return queryResult;
	}

	public static List<WsItem> Details(IEnumerable<ulong> ids)
	{
		if (LauncherWorkshop.Connected)
            return LauncherWorkshop.Read<CPublishedFile_GetDetails_Response>(new { op = "details", ids = ids.ToArray() })
                .publishedfiledetails.Select(Map).ToList();
        if (!WaitLoggedOn(20000))
		{
			return new List<WsItem>();
		}
		CPublishedFile_GetDetails_Request cPublishedFile_GetDetails_Request = new CPublishedFile_GetDetails_Request
		{
			appid = 1281930u,
			includechildren = true,
			includekvtags = true,
			includemetadata = true,
			includevotes = true,
			short_description = true
		};
		foreach (ulong id in ids)
		{
			cPublishedFile_GetDetails_Request.publishedfileids.Add(id);
		}
		SteamUnifiedMessages.ServiceMethodResponse<CPublishedFile_GetDetails_Response> result = _pf.GetDetails(cPublishedFile_GetDetails_Request).ToTask().GetAwaiter()
			.GetResult();
		if (result.Result != EResult.OK)
		{
			Console.WriteLine($"[sk2] GetDetails 失败: {result.Result}");
			return new List<WsItem>();
		}
		DetailCount++;
		List<WsItem> list = result.Body.publishedfiledetails.Select(Map).ToList();
		Console.WriteLine($"[sk2] GetDetails({list.Count} 个 id) -> {list.Count} 条");
		return list;
	}

	private static WsItem Map(PublishedFileDetails d)
	{
		WsItem wsItem = new WsItem
		{
			PubId = d.publishedfileid,
			Title = (d.title ?? ""),
			Description = ((!string.IsNullOrEmpty(d.short_description)) ? d.short_description : (d.file_description ?? "")),
			Metadata = (d.metadata ?? ""),
			FileName = (d.filename ?? ""),
			PreviewUrl = ((!string.IsNullOrEmpty(d.preview_url)) ? d.preview_url : ((d.hcontent_preview != 0L) ? $"https://steamuserimages-a.akamaihd.net/ugc/{d.hcontent_preview}/" : "")),
			TimeUpdated = d.time_updated,
			TimeCreated = d.time_created,
			Subs = d.subscriptions,
			Favs = d.favorited,
			Views = d.views,
			Banned = d.banned,
			Owner = d.creator,
			HContentFile = d.hcontent_file,
			FileSize = (long)d.file_size,
			NumChildren = d.num_children
		};
		try
		{
			if (d.vote_data != null)
			{
				wsItem.VotesUp = d.vote_data.votes_up;
				wsItem.VotesDown = d.vote_data.votes_down;
			}
		}
		catch
		{
		}
		if (d.tags != null)
		{
			foreach (PublishedFileDetails.Tag tag in d.tags)
			{
				wsItem.Tags.Add(tag.tag ?? "");
			}
		}
		if (d.kvtags != null)
		{
			foreach (PublishedFileDetails.KVTag kvtag in d.kvtags)
			{
				wsItem.KvTags.Add((kvtag.key ?? "", kvtag.value ?? ""));
			}
		}
		if (d.children != null)
		{
			foreach (PublishedFileDetails.Child child in d.children)
			{
				wsItem.Children.Add(child.publishedfileid);
			}
		}
		return wsItem;
	}
}
