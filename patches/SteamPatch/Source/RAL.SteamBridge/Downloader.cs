using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using DepotDownloader;
using SteamKit2;

namespace RAL.SteamBridge;

public static class Downloader
{
	public sealed class Job
	{
		public ulong PubId;

		public bool Started;

		public bool Done;

		public bool Failed;

		public long Total = 1L;

		public long OnDisk;

		public string Stage = "排队";

		public string TmpDir;

		public string ItemDir;

		public int ExitCode = -1;

		public string LastError = "";
	}

	public const uint TML_APPID = 1281930u;

	private static readonly Dictionary<ulong, Job> _jobs = new Dictionary<ulong, Job>();

	private static readonly object _lock = new object();

	private static bool _ddInited;

	public static string InstallDir => Directory.GetCurrentDirectory();

	public static string WorkshopRoot
	{
		get
		{
			string text = LaunchParam("-steamworkshopfolder");
			if (!string.IsNullOrEmpty(text) && Directory.Exists(text))
			{
				return text;
			}
			return Path.Combine(InstallDir, "steamapps", "workshop");
		}
	}

	public static string ContentDir => Path.Combine(WorkshopRoot, "content", 1281930u.ToString());

	public static string ModsDir => Path.Combine(InstallDir, "Mods");

	public static string AcfPath => Path.Combine(WorkshopRoot, $"appworkshop_{1281930}.acf");

	public static string ItemPath(ulong id)
	{
		return Path.Combine(ContentDir, id.ToString());
	}

	private static string LaunchParam(string name)
	{
		try
		{
			string[] commandLineArgs = Environment.GetCommandLineArgs();
			for (int i = 0; i < commandLineArgs.Length - 1; i++)
			{
				if (string.Equals(commandLineArgs[i], name, StringComparison.OrdinalIgnoreCase))
				{
					return commandLineArgs[i + 1];
				}
			}
		}
		catch
		{
		}
		return null;
	}

	public static bool IsInstalled(ulong id)
	{
		lock (_lock)
		{
			if (_jobs.TryGetValue(id, out var value) && value.Done)
			{
				return true;
			}
		}
		string path = ItemPath(id);
		if (Directory.Exists(path))
		{
			return Directory.EnumerateFileSystemEntries(path).Any();
		}
		return false;
	}

	public static Job Get(ulong id)
	{
		lock (_lock)
		{
			Job value;
			return _jobs.TryGetValue(id, out value) ? value : null;
		}
	}

	public static bool Start(ulong pubId, long knownFileSize)
	{
		lock (_lock)
		{
			if (_jobs.TryGetValue(pubId, out var value) && !value.Done && !value.Failed)
			{
				return true;
			}
			Job job = new Job
			{
				PubId = pubId,
				Total = ((knownFileSize > 0) ? knownFileSize : 1),
				TmpDir = Path.Combine(WorkshopRoot, ".ral_dl", pubId.ToString()),
				ItemDir = ItemPath(pubId),
				Stage = "准备中"
			};
			_jobs[pubId] = job;
			Task.Run(delegate
			{
				Run(job, knownFileSize);
			});
			return true;
		}
	}

	private static void Run(Job job, long knownFileSize)
	{
		try
		{
			Directory.CreateDirectory(ContentDir);
			if (Directory.Exists(job.TmpDir))
			{
				Directory.Delete(job.TmpDir, recursive: true);
			}
			Directory.CreateDirectory(job.TmpDir);
			job.Started = true;
			job.Stage = "连接 Steam";
			Console.WriteLine($"[dl] 进程内下载 pubfile={job.PubId} -> {job.TmpDir}");
			Task task = Task.Run(async delegate
			{
				try
				{
					if (LauncherWorkshop.Connected)
                    {
                        LauncherWorkshop.Request(new { op = "download", id = job.PubId }, 1805000);
                        return;
                    }
                    EnsureDownloaderInit(job.TmpDir);
					ContentDownloader.Config.InstallDirectory = job.TmpDir;
					ContentDownloader.Config.MaxDownloads = 8;
					ContentDownloader.Config.VerifyAll = false;
					ContentDownloader.Config.CellID = -1;
					ContentDownloader.Config.DownloadManifestOnly = false;
					Console.WriteLine("[dl] 匿名登入（DepotDownloader 自带会话）...");
					if (!ContentDownloader.InitializeSteam3(null, null))
					{
						throw new Exception("匿名登入失败（InitializeSteam3 返回 false）");
					}
					Console.WriteLine("[dl] 登入 OK，开始 DownloadPubfileAsync...");
					try
					{
						await ContentDownloader.DownloadPubfileAsync(1281930u, job.PubId).ConfigureAwait(continueOnCapturedContext: false);
						Console.WriteLine("[dl] DownloadPubfileAsync 返回");
					}
					finally
					{
						try
						{
							ContentDownloader.ShutdownSteam3();
						}
						catch
						{
						}
					}
				}
				catch (Exception ex2)
				{
					Console.WriteLine("[dl][task] 异常: " + ex2.GetType().Name + ": " + ex2.Message);
					Console.WriteLine("[dl][task] 栈: " + ex2.StackTrace);
					if (ex2.InnerException != null)
					{
						Console.WriteLine("[dl][task] 内层: " + ex2.InnerException);
					}
					throw;
				}
			});
			while (!task.IsCompleted)
			{
				job.OnDisk = DirSize(job.TmpDir);
				if (knownFileSize <= 0 && job.OnDisk > job.Total)
				{
					job.Total = job.OnDisk + 1;
				}
				Thread.Sleep(300);
			}
			task.GetAwaiter().GetResult();
			job.OnDisk = DirSize(job.TmpDir);
			job.Total = ((knownFileSize > 0) ? knownFileSize : Math.Max(job.OnDisk, 1L));
			job.ExitCode = 0;
			job.Stage = "安装中";
			Install(job);
			job.Done = true;
			job.Stage = "已安装";
			Console.WriteLine("[dl] 完成: " + job.ItemDir);
			Dispatch.QueueCallback("DownloadItemResult_t", delegate(object o)
			{
				StructKit.SetAuto(o, "m_nPublishedFileId", job.PubId);
				StructKit.SetAuto(o, "m_unAppID", 1281930u);
				StructKit.SetAuto(o, "m_eResult", 1);
			});
		}
		catch (Exception ex)
		{
			job.Failed = true;
			job.LastError = ex.Message;
			job.Stage = "下载失败";
			Console.WriteLine("[dl] 失败: " + ex.GetType().Name + ": " + ex.Message);
			Console.WriteLine("[dl] 栈: " + ex.StackTrace);
			if (ex.InnerException != null)
			{
				Console.WriteLine("[dl] 内层: " + ex.InnerException.GetType().Name + ": " + ex.InnerException.Message + "\n" + ex.InnerException.StackTrace);
			}
			Dispatch.QueueCallback("DownloadItemResult_t", delegate(object o)
			{
				StructKit.SetAuto(o, "m_nPublishedFileId", job.PubId);
				StructKit.SetAuto(o, "m_unAppID", 1281930u);
				StructKit.SetAuto(o, "m_eResult", 2);
			});
		}
	}

	private static void OnLine(Job job, string line)
	{
		if (line.Contains("Logging anonymously"))
		{
			job.Stage = "匿名登入";
		}
		else if (line.Contains("Downloading depot"))
		{
			job.Stage = "下载中";
		}
		else if (line.Contains("Total downloaded"))
		{
			job.Stage = "下载完成";
		}
		Console.WriteLine("[dl] " + line);
	}

	private static void EnsureDownloaderInit(string workDir)
	{
		if (_ddInited)
		{
			return;
		}
		lock (typeof(Downloader))
		{
			if (!_ddInited)
			{
				Console.WriteLine("[dl] 配置 ContentDownloader（首次）...");
				try
				{
					Ansi.Init();
				}
				catch (Exception ex)
				{
					Console.WriteLine("[dl] Ansi.Init 忽略: " + ex.Message);
				}
				try
				{
					DebugLog.Enabled = false;
				}
				catch
				{
				}
				try
				{
					AccountSettingsStore.LoadFromFile(Path.Combine(workDir, "account.config"));
				}
				catch (Exception ex2)
				{
					Console.WriteLine("[dl] LoadFromFile 忽略: " + ex2.Message);
				}
				_ddInited = true;
			}
		}
	}

	private static void MoveOrCopy(string src, string dest)
	{
		if (Directory.Exists(src))
		{
			try
			{
				Directory.Move(src, dest);
				return;
			}
			catch (Exception ex)
			{
				Console.WriteLine("[dl] 目录移动失败(" + ex.GetType().Name + ")，改为复制: " + Path.GetFileName(src));
			}
			CopyDir(src, dest);
			try
			{
				Directory.Delete(src, recursive: true);
				return;
			}
			catch
			{
				return;
			}
		}
		try
		{
			File.Move(src, dest, overwrite: true);
			return;
		}
		catch (Exception ex2)
		{
			Console.WriteLine("[dl] 文件移动失败(" + ex2.GetType().Name + ")，改为复制: " + Path.GetFileName(src));
		}
		File.Copy(src, dest, overwrite: true);
		try
		{
			File.Delete(src);
		}
		catch
		{
		}
	}

	private static void CopyDir(string src, string dest)
	{
		Directory.CreateDirectory(dest);
		string[] directories = Directory.GetDirectories(src);
		foreach (string text in directories)
		{
			CopyDir(text, Path.Combine(dest, Path.GetFileName(text)));
		}
		directories = Directory.GetFiles(src);
		foreach (string text2 in directories)
		{
			File.Copy(text2, Path.Combine(dest, Path.GetFileName(text2)), overwrite: true);
		}
	}

	private static void Install(Job job)
	{
		if (Directory.Exists(job.ItemDir))
		{
			Directory.Delete(job.ItemDir, recursive: true);
		}
		Directory.CreateDirectory(job.ItemDir);
		foreach (string item in Directory.EnumerateFileSystemEntries(job.TmpDir))
		{
			string dest = Path.Combine(job.ItemDir, Path.GetFileName(item));
			MoveOrCopy(item, dest);
		}
		try
		{
			string path = Path.Combine(job.ItemDir, ".DepotDownloader");
			if (Directory.Exists(path))
			{
				Directory.Delete(path, recursive: true);
			}
		}
		catch (Exception ex)
		{
			Console.WriteLine("[dl] 清理 .DepotDownloader 忽略: " + ex.Message);
		}
		WriteAcf(job);
		MirrorToMods(job);
	}

	private static void MirrorToMods(Job job)
	{
		try
		{
			string[] files = Directory.GetFiles(job.ItemDir, "*.tmod", SearchOption.AllDirectories);
			if (files.Length == 0)
			{
				Console.WriteLine("[dl] 物品里没有 .tmod（可能是资源包）");
				return;
			}
			string text = PickForCurrentTml(files);
			Directory.CreateDirectory(ModsDir);
			string text2 = Path.Combine(ModsDir, Path.GetFileName(text));
			File.Copy(text, text2, overwrite: true);
			Console.WriteLine($"[dl] 已镜像到 Mods/: {Path.GetFileName(text2)}  (源: {text.Substring(job.ItemDir.Length).TrimStart('/')})");
		}
		catch (Exception ex)
		{
			Console.WriteLine("[dl] 镜像失败: " + ex.Message);
		}
	}

	private static string PickForCurrentTml(string[] tmods)
	{
		string cur = CurrentTmlVersion();
		List<(string file, string ver)> list = tmods.Select(delegate(string f)
		{
			Match match = Regex.Match(f, "[/|\\\\](\\d{4}[.]\\d{1,2})[/|\\\\]");
			return (file: f, ver: match.Success ? match.Groups[1].Value : null);
		}).ToList();
		List<(string file, string ver)> list2 = list.Where<(string, string)>(((string file, string ver) x) => x.ver != null).ToList();
		if (list2.Count == 0)
		{
			return list[0].Item1;
		}
		if (cur != null)
		{
			List<(string file, string ver)> list3 = (from x in list2
				where CompareVer(x.ver, cur) <= 0
				orderby CompareVer(x.ver, cur) descending
				select x).ToList();
			if (list3.Count > 0)
			{
				return list3[0].Item1;
			}
		}
		return list2.OrderByDescending<(string, string), string>(((string file, string ver) x) => x.ver).First().Item1;
	}

	private static int CompareVer(string a, string b)
	{
		string[] array = a.Split('.');
		string[] array2 = b.Split('.');
		for (int i = 0; i < Math.Max(array.Length, array2.Length); i++)
		{
			int result;
			int num = ((i < array.Length && int.TryParse(array[i], out result)) ? result : 0);
			int result2;
			int num2 = ((i < array2.Length && int.TryParse(array2[i], out result2)) ? result2 : 0);
			if (num != num2)
			{
				return num.CompareTo(num2);
			}
		}
		return 0;
	}

	private static string CurrentTmlVersion()
	{
		try
		{
			Type type = Type.GetType("Terraria.ModLoader.BuildInfo, tModLoader", throwOnError: false);
			if ((type?.GetField("tMLVersion", BindingFlags.Static | BindingFlags.Public)?.GetValue(null) ?? type?.GetProperty("tMLVersion", BindingFlags.Static | BindingFlags.Public)?.GetValue(null)) is Version version)
			{
				return $"{version.Major}.{version.Minor}";
			}
		}
		catch
		{
		}
		return null;
	}

	private static void WriteAcf(Job job)
	{
		try
		{
			Directory.CreateDirectory(WorkshopRoot);
			List<ulong> list = new List<ulong>();
			if (Directory.Exists(ContentDir))
			{
				foreach (string item in Directory.EnumerateDirectories(ContentDir))
				{
					if (ulong.TryParse(Path.GetFileName(item), out var result))
					{
						list.Add(result);
					}
				}
			}
			if (!list.Contains(job.PubId))
			{
				list.Add(job.PubId);
			}
			StringBuilder stringBuilder = new StringBuilder();
			stringBuilder.AppendLine("\"AppWorkshop\"");
			stringBuilder.AppendLine("{");
			StringBuilder stringBuilder2 = stringBuilder;
			StringBuilder stringBuilder3 = stringBuilder2;
			StringBuilder.AppendInterpolatedStringHandler handler = new StringBuilder.AppendInterpolatedStringHandler(12, 1, stringBuilder2);
			handler.AppendLiteral("\t\"appid\"\t\t\"");
			handler.AppendFormatted(1281930u);
			handler.AppendLiteral("\"");
			stringBuilder3.AppendLine(ref handler);
			stringBuilder2 = stringBuilder;
			StringBuilder stringBuilder4 = stringBuilder2;
			handler = new StringBuilder.AppendInterpolatedStringHandler(17, 1, stringBuilder2);
			handler.AppendLiteral("\t\"SizeOnDisk\"\t\t\"");
			handler.AppendFormatted(DirSize(ContentDir));
			handler.AppendLiteral("\"");
			stringBuilder4.AppendLine(ref handler);
			stringBuilder.AppendLine("\t\"NeedsUpdate\"\t\t\"0\"");
			stringBuilder.AppendLine("\t\"NeedsDownload\"\t\t\"0\"");
			stringBuilder2 = stringBuilder;
			StringBuilder stringBuilder5 = stringBuilder2;
			handler = new StringBuilder.AppendInterpolatedStringHandler(22, 1, stringBuilder2);
			handler.AppendLiteral("\t\"TimeLastUpdated\"\t\t\"");
			handler.AppendFormatted((int)DateTimeOffset.UtcNow.ToUnixTimeSeconds());
			handler.AppendLiteral("\"");
			stringBuilder5.AppendLine(ref handler);
			stringBuilder.AppendLine("\t\"WorkshopItemsInstalled\"");
			stringBuilder.AppendLine("\t{");
			foreach (ulong item2 in list)
			{
				stringBuilder2 = stringBuilder;
				StringBuilder stringBuilder6 = stringBuilder2;
				handler = new StringBuilder.AppendInterpolatedStringHandler(4, 1, stringBuilder2);
				handler.AppendLiteral("\t\t\"");
				handler.AppendFormatted(item2);
				handler.AppendLiteral("\"");
				stringBuilder6.AppendLine(ref handler);
				stringBuilder.AppendLine("\t\t{");
				stringBuilder2 = stringBuilder;
				StringBuilder stringBuilder7 = stringBuilder2;
				handler = new StringBuilder.AppendInterpolatedStringHandler(13, 1, stringBuilder2);
				handler.AppendLiteral("\t\t\t\"size\"\t\t\"");
				handler.AppendFormatted(DirSize(ItemPath(item2)));
				handler.AppendLiteral("\"");
				stringBuilder7.AppendLine(ref handler);
				stringBuilder2 = stringBuilder;
				StringBuilder stringBuilder8 = stringBuilder2;
				handler = new StringBuilder.AppendInterpolatedStringHandler(20, 1, stringBuilder2);
				handler.AppendLiteral("\t\t\t\"timeupdated\"\t\t\"");
				handler.AppendFormatted((int)DateTimeOffset.UtcNow.ToUnixTimeSeconds());
				handler.AppendLiteral("\"");
				stringBuilder8.AppendLine(ref handler);
				stringBuilder2 = stringBuilder;
				StringBuilder stringBuilder9 = stringBuilder2;
				handler = new StringBuilder.AppendInterpolatedStringHandler(20, 1, stringBuilder2);
				handler.AppendLiteral("\t\t\t\"timetouched\"\t\t\"");
				handler.AppendFormatted((int)DateTimeOffset.UtcNow.ToUnixTimeSeconds());
				handler.AppendLiteral("\"");
				stringBuilder9.AppendLine(ref handler);
				stringBuilder.AppendLine("\t\t\t\"manifest\"\t\t\"0\"");
				stringBuilder.AppendLine("\t\t}");
			}
			stringBuilder.AppendLine("\t}");
			stringBuilder.AppendLine("}");
			File.WriteAllText(AcfPath, stringBuilder.ToString());
			Console.WriteLine($"[dl] 已写 {Path.GetFileName(AcfPath)}（{list.Count} 个已安装）");
		}
		catch (Exception ex)
		{
			Console.WriteLine("[dl] 写 acf 失败: " + ex.Message);
		}
	}

	private static void CleanTmp(Job job)
	{
		try
		{
			if (Directory.Exists(job.TmpDir))
			{
				Directory.Delete(job.TmpDir, recursive: true);
			}
		}
		catch
		{
		}
	}

	public static long DirSize(string dir)
	{
		try
		{
			if (!Directory.Exists(dir))
			{
				return 0L;
			}
			return Directory.EnumerateFiles(dir, "*", SearchOption.AllDirectories).Sum(delegate(string f)
			{
				try
				{
					return new FileInfo(f).Length;
				}
				catch
				{
					return 0L;
				}
			});
		}
		catch
		{
			return 0L;
		}
	}
}
