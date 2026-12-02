using System.Collections.Generic;

namespace RAL.SteamBridge;

public sealed class WsItem
{
	public ulong PubId;

	public string Title = "";

	public string Description = "";

	public string Metadata = "";

	public string PreviewUrl = "";

	public string FileName = "";

	public uint TimeUpdated;

	public uint TimeCreated;

	public uint VotesUp;

	public uint VotesDown;

	public uint Subs;

	public uint Favs;

	public uint Views;

	public uint NumChildren;

	public ulong HContentFile;

	public long FileSize;

	public bool Banned;

	public ulong Owner;

	public readonly List<string> Tags = new List<string>();

	public readonly List<(string k, string v)> KvTags = new List<(string, string)>();

	public readonly List<ulong> Children = new List<ulong>();
}
