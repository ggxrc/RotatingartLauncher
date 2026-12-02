namespace RAL.SteamBridge;

public sealed class PendingCall
{
	public ulong Handle;

	public string ResultStruct;

	public byte[] Payload;

	public bool IsBroadcastCallback;

	public int TargetPipe;

	public int Skips;
}
