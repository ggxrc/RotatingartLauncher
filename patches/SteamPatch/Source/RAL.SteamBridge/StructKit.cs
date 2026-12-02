using System;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Runtime.Loader;
using System.Text;

namespace RAL.SteamBridge;

public static class StructKit
{
	private static Assembly _sw;

	public static Assembly Sw
	{
		get
		{
			if (_sw != null)
			{
				return _sw;
			}
			foreach (Assembly assembly in AssemblyLoadContext.Default.Assemblies)
			{
				if (assembly.GetName().Name == "Steamworks.NET")
				{
					return _sw = assembly;
				}
			}
			Type type = Type.GetType("Steamworks.CallbackDispatcher, Steamworks.NET", throwOnError: false);
			if (type != null)
			{
				return _sw = type.Assembly;
			}
			return _sw = Assembly.Load("Steamworks.NET");
		}
		set
		{
			_sw = value;
		}
	}

	public static Type T(string name)
	{
		Type? obj = Sw?.GetType("Steamworks." + name, throwOnError: false);
		if (obj == null)
		{
			throw new InvalidOperationException("Steamworks." + name + " 不存在（Sw 未绑定？）");
		}
		return obj;
	}

	public static object New(string name)
	{
		return Activator.CreateInstance(T(name));
	}

	public static int Size(Type t)
	{
		return Marshal.SizeOf(t);
	}

	public static int CallbackId(string structName)
	{
		return Convert.ToInt32(T(structName).GetField("k_iCallback", BindingFlags.Static | BindingFlags.Public).GetRawConstantValue());
	}

	private static FieldInfo F(object o, string f)
	{
		return o.GetType().GetField(f, BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic) ?? throw new InvalidOperationException(o.GetType().Name + "." + f + " 不存在");
	}

	public static void Set(object o, string f, object v)
	{
		F(o, f).SetValue(o, v);
	}

	public static object Get(object o, string f)
	{
		return F(o, f).GetValue(o);
	}

	public static void EnsureArrays(object o)
	{
		FieldInfo[] fields = o.GetType().GetFields(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
		foreach (FieldInfo fieldInfo in fields)
		{
			if (!(fieldInfo.FieldType != typeof(byte[])) && fieldInfo.GetValue(o) == null)
			{
				fieldInfo.SetValue(o, new byte[fieldInfo.GetCustomAttribute<MarshalAsAttribute>()?.SizeConst ?? 256]);
			}
		}
	}

	public static void SetUtf8(object o, string fieldName, string s)
	{
		byte[] array = (byte[])Get(o, fieldName);
		if (array == null)
		{
			EnsureArrays(o);
			array = (byte[])Get(o, fieldName);
		}
		byte[] bytes = Encoding.UTF8.GetBytes(s ?? "");
		int num = Math.Min(bytes.Length, array.Length - 1);
		Array.Copy(bytes, array, num);
		array[num] = 0;
	}

	public static void SetAuto(object o, string field, object value)
	{
		FieldInfo fieldInfo = F(o, field);
		Type fieldType = fieldInfo.FieldType;
		if (fieldType.IsEnum)
		{
			fieldInfo.SetValue(o, Enum.ToObject(fieldType, value));
			return;
		}
		if (fieldType.IsValueType && !fieldType.IsPrimitive && value != null && !fieldType.IsInstanceOfType(value))
		{
			FieldInfo[] fields = fieldType.GetFields(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
			if (fields.Length == 1)
			{
				object obj = Activator.CreateInstance(fieldType);
				object value2 = value;
				if (fields[0].FieldType.IsPrimitive)
				{
					value2 = Convert.ChangeType(value, fields[0].FieldType);
				}
				fields[0].SetValue(obj, value2);
				fieldInfo.SetValue(o, obj);
				return;
			}
		}
		if (fieldType.IsPrimitive)
		{
			fieldInfo.SetValue(o, Convert.ChangeType(value, fieldType));
		}
		else
		{
			fieldInfo.SetValue(o, value);
		}
	}

	public static string AsString(object v)
	{
		if (v == null)
		{
			return "";
		}
		if (v is string result)
		{
			return result;
		}
		if (v is nint p)
		{
			return PtrToUtf8(p);
		}
		MethodInfo method = v.GetType().GetMethod("DangerousGetHandle", Type.EmptyTypes);
		if (method != null)
		{
			return PtrToUtf8((nint)method.Invoke(v, null));
		}
		return v.ToString();
	}

	public static string PtrToUtf8(nint p)
	{
		if (p == IntPtr.Zero)
		{
			return "";
		}
		List<byte> list = new List<byte>();
		for (int i = 0; i < 8192; i++)
		{
			byte b = Marshal.ReadByte(p, i);
			if (b == 0)
			{
				break;
			}
			list.Add(b);
		}
		return Encoding.UTF8.GetString(list.ToArray());
	}

	public static ulong AsULong(object v)
	{
		if (v == null)
		{
			return 0uL;
		}
		if (v is ulong)
		{
			return (ulong)v;
		}
		if (v.GetType().IsPrimitive)
		{
			return Convert.ToUInt64(v);
		}
		FieldInfo[] fields = v.GetType().GetFields(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
		if (fields.Length == 1)
		{
			return Convert.ToUInt64(fields[0].GetValue(v));
		}
		return 0uL;
	}

	public static uint AsUInt(object v)
	{
		return (uint)AsULong(v);
	}

	public static int AsInt(object v)
	{
		if (v == null)
		{
			return 0;
		}
		if (v.GetType().IsEnum)
		{
			return Convert.ToInt32(v);
		}
		if (v.GetType().IsPrimitive)
		{
			return Convert.ToInt32(v);
		}
		FieldInfo[] fields = v.GetType().GetFields(BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
		if (fields.Length != 1)
		{
			return 0;
		}
		return Convert.ToInt32(fields[0].GetValue(v));
	}

	public static object Make(string structName, string field, object value)
	{
		Type type = T(structName);
		object obj = Activator.CreateInstance(type);
		FieldInfo field2 = type.GetField(field, BindingFlags.Instance | BindingFlags.Public | BindingFlags.NonPublic);
		field2.SetValue(obj, field2.FieldType.IsPrimitive ? Convert.ChangeType(value, field2.FieldType) : value);
		return obj;
	}

	public static byte[] ToBytes(object structObj)
	{
		int num = Marshal.SizeOf(structObj.GetType());
		nint num2 = Marshal.AllocHGlobal(num);
		try
		{
			Marshal.StructureToPtr(structObj, num2, fDeleteOld: false);
			byte[] array = new byte[num];
			Marshal.Copy(num2, array, 0, num);
			return array;
		}
		finally
		{
			Marshal.FreeHGlobal(num2);
		}
	}

	public static void WriteUtf8ToPtr(nint ptr, uint cap, string s)
	{
		if (ptr != IntPtr.Zero && cap != 0)
		{
			byte[] bytes = Encoding.UTF8.GetBytes(s ?? "");
			int num = Math.Min(bytes.Length, (int)(cap - 1));
			Marshal.Copy(bytes, 0, ptr, num);
			Marshal.WriteByte(ptr, num, 0);
		}
	}
}
