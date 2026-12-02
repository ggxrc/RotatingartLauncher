using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;

namespace RAL.SteamBridge;

public static class Dispatch
{
	private static readonly Queue<PendingCall> Q = new Queue<PendingCall>();

	private static PendingCall _current;

	private static nint _completedPtr;

	private static ulong _nextHandle = 40960uL;

	public static int Queued => Q.Count;

	public static ulong NewHandle()
	{
		lock (Q)
		{
			return ++_nextHandle;
		}
	}

	public static void QueueWith(ulong handle, string resultStruct, Action<object> fill)
	{
		object obj = StructKit.New(resultStruct);
		StructKit.EnsureArrays(obj);
		fill?.Invoke(obj);
		PendingCall pendingCall = new PendingCall
		{
			Handle = handle,
			ResultStruct = resultStruct,
			Payload = StructKit.ToBytes(obj)
		};
		lock (Q)
		{
			Q.Enqueue(pendingCall);
		}
		Console.WriteLine($"[dispatch] 入队 {resultStruct} handle=0x{handle:X} ({pendingCall.Payload.Length}B)");
	}

	public static void QueueCallback(string structName, Action<object> fill)
	{
		object obj = StructKit.New(structName);
		StructKit.EnsureArrays(obj);
		fill?.Invoke(obj);
		PendingCall pendingCall = new PendingCall
		{
			Handle = 0uL,
			ResultStruct = structName,
			Payload = StructKit.ToBytes(obj),
			IsBroadcastCallback = true,
			TargetPipe = GuessTargetPipe()
		};
		lock (Q)
		{
			Q.Enqueue(pendingCall);
		}
		Console.WriteLine($"[dispatch] 入队回调 {structName} ({pendingCall.Payload.Length}B)");
	}

	public static ulong Queue(string resultStruct, Action<object> fill)
	{
		object obj = StructKit.New(resultStruct);
		StructKit.EnsureArrays(obj);
		fill?.Invoke(obj);
		PendingCall pendingCall = new PendingCall
		{
			Handle = ++_nextHandle,
			ResultStruct = resultStruct,
			Payload = StructKit.ToBytes(obj)
		};
		lock (Q)
		{
			Q.Enqueue(pendingCall);
		}
		Console.WriteLine($"[dispatch] 入队 {resultStruct} handle=0x{pendingCall.Handle:X} ({pendingCall.Payload.Length}B)");
		return pendingCall.Handle;
	}

	public static object[] RunFrame(object[] args)
	{
		return null;
	}

	private static int GuessTargetPipe()
	{
		try
		{
			PropertyInfo propertyInfo = Type.GetType("Terraria.Social.Steam.SteamedWraps, tModLoader", throwOnError: false)?.GetProperty("SteamClient", BindingFlags.Static | BindingFlags.Public);
			if (propertyInfo != null)
			{
				return ((bool)propertyInfo.GetValue(null)) ? 1 : 2;
			}
		}
		catch
		{
		}
		return 2;
	}

	public static object[] GetNextCallback(object[] args)
	{
		nint ptr = (nint)args[1];
		int num = StructKit.AsInt(args[0]);
		lock (Q)
		{
			if (_current != null)
			{
				return new object[1] { false };
			}
			if (Q.Count == 0)
			{
				return new object[1] { false };
			}
			PendingCall pendingCall = Q.Peek();
			if (pendingCall.IsBroadcastCallback && pendingCall.TargetPipe != 0 && pendingCall.TargetPipe != num)
			{
				if (++pendingCall.Skips < 60)
				{
					return new object[1] { false };
				}
				Console.WriteLine($"[dispatch] 兜底放行 {pendingCall.ResultStruct}（目标 pipe={pendingCall.TargetPipe} 实际={num}）");
			}
			_current = pendingCall;
		}
		if (_current.IsBroadcastCallback)
		{
			nint num2 = Marshal.AllocHGlobal(_current.Payload.Length);
			Marshal.Copy(_current.Payload, 0, num2, _current.Payload.Length);
			_completedPtr = num2;
			object? obj = Activator.CreateInstance(StructKit.T("CallbackMsg_t"));
			StructKit.SetAuto(obj, "m_hSteamUser", 1);
			StructKit.SetAuto(obj, "m_iCallback", StructKit.CallbackId(_current.ResultStruct));
			StructKit.SetAuto(obj, "m_pubParam", num2);
			StructKit.SetAuto(obj, "m_cubParam", _current.Payload.Length);
			Marshal.StructureToPtr(obj, ptr, fDeleteOld: false);
			Console.WriteLine($"[dispatch] 投递回调 {_current.ResultStruct} (id={StructKit.CallbackId(_current.ResultStruct)})");
			return new object[1] { true };
		}
		Type type = StructKit.T("SteamAPICallCompleted_t");
		_completedPtr = Marshal.AllocHGlobal(Marshal.SizeOf(type));
		object? obj2 = Activator.CreateInstance(type);
		StructKit.SetAuto(obj2, "m_hAsyncCall", _current.Handle);
		StructKit.SetAuto(obj2, "m_iCallback", StructKit.CallbackId(_current.ResultStruct));
		StructKit.SetAuto(obj2, "m_cubParam", (uint)_current.Payload.Length);
		Marshal.StructureToPtr(obj2, _completedPtr, fDeleteOld: false);
		object? obj3 = Activator.CreateInstance(StructKit.T("CallbackMsg_t"));
		StructKit.SetAuto(obj3, "m_hSteamUser", 1);
		StructKit.SetAuto(obj3, "m_iCallback", StructKit.CallbackId("SteamAPICallCompleted_t"));
		StructKit.SetAuto(obj3, "m_pubParam", _completedPtr);
		StructKit.SetAuto(obj3, "m_cubParam", Marshal.SizeOf(type));
		Marshal.StructureToPtr(obj3, ptr, fDeleteOld: false);
		return new object[1] { true };
	}

	public static object[] GetAPICallResult(object[] args)
	{
		ulong num = StructKit.AsULong(args[1]);
		nint destination = (nint)args[2];
		int val = StructKit.AsInt(args[3]);
		lock (Q)
		{
			if (_current == null || _current.Handle != num)
			{
				return new object[2] { false, false };
			}
			int num2 = Math.Min(val, _current.Payload.Length);
			Marshal.Copy(_current.Payload, 0, destination, num2);
			Console.WriteLine($"[dispatch] 交付 {_current.ResultStruct} -> 回调 ({num2}B)");
			return new object[2] { true, false };
		}
	}

	public static object[] FreeLastCallback(object[] args)
	{
		lock (Q)
		{
			if (_current != null)
			{
				Q.Dequeue();
			}
			_current = null;
		}
		if (_completedPtr != IntPtr.Zero)
		{
			Marshal.FreeHGlobal(_completedPtr);
			_completedPtr = IntPtr.Zero;
		}
		return null;
	}
}
