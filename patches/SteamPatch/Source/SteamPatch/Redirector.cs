using System;
using System.Collections.Generic;
using System.Linq;
using Mono.Cecil;
using Mono.Cecil.Cil;

namespace SteamPatch;

public static class Redirector
{
	public const string BridgeAsm = "RAL.SteamBridge";

	public const string BridgeNs = "RAL.SteamBridge";

	public const string BridgeType = "NativeBridge";

	private static TypeReference mod_ObjectType;

	public static int PatchAll(ModuleDefinition mod)
	{
		mod_ObjectType = mod.ImportReference(typeof(object));
		TypeReference typeReference = mod.ImportReference(typeof(object));
		TypeReference typeReference2 = mod.ImportReference(typeof(string));
		ArrayType arrayType = new ArrayType(typeReference);
		AssemblyNameReference assemblyNameReference = mod.AssemblyReferences.FirstOrDefault((AssemblyNameReference a) => a.Name == "RAL.SteamBridge");
		if (assemblyNameReference == null)
		{
			assemblyNameReference = new AssemblyNameReference("RAL.SteamBridge", new Version(1, 0, 0, 0));
			mod.AssemblyReferences.Add(assemblyNameReference);
		}
		TypeReference declaringType = new TypeReference("RAL.SteamBridge", "NativeBridge", mod, assemblyNameReference);
		MethodReference methodReference = new MethodReference("Invoke", arrayType, declaringType)
		{
			HasThis = false
		};
		methodReference.Parameters.Add(new ParameterDefinition("name", ParameterAttributes.None, typeReference2));
		methodReference.Parameters.Add(new ParameterDefinition("retType", ParameterAttributes.None, typeReference2));
		methodReference.Parameters.Add(new ParameterDefinition("args", ParameterAttributes.None, arrayType));
		int num = 0;
		foreach (TypeDefinition item in AllTypes(mod))
		{
			foreach (MethodDefinition item2 in item.Methods.Where((MethodDefinition x) => x.IsPInvokeImpl).ToList())
			{
				Rewrite(item2, typeReference, typeReference2, arrayType, methodReference);
				num++;
			}
		}
		return num;
	}

	private static IEnumerable<TypeDefinition> AllTypes(ModuleDefinition mod)
	{
		foreach (TypeDefinition t in mod.Types)
		{
			yield return t;
			foreach (TypeDefinition item in Nested(t))
			{
				yield return item;
			}
		}
	}

	private static IEnumerable<TypeDefinition> Nested(TypeDefinition t)
	{
		foreach (TypeDefinition n in t.NestedTypes)
		{
			yield return n;
			foreach (TypeDefinition item in Nested(n))
			{
				yield return item;
			}
		}
	}

	private static void Rewrite(MethodDefinition m, TypeReference objRef, TypeReference strRef, ArrayType objArr, MethodReference invoke)
	{
		m.IsPInvokeImpl = false;
		m.PInvokeInfo = null;
		m.Attributes &= ~MethodAttributes.PInvokeImpl;
		for (int num = m.CustomAttributes.Count - 1; num >= 0; num--)
		{
			if (m.CustomAttributes[num].AttributeType.Name == "DllImportAttribute")
			{
				m.CustomAttributes.RemoveAt(num);
			}
		}
		MethodBody obj = new MethodBody(m)
		{
			InitLocals = true,
			MaxStackSize = 16
		};
		MethodBody methodBody = obj;
		m.Body = obj;
		MethodBody methodBody2 = methodBody;
		ILProcessor iLProcessor = methodBody2.GetILProcessor();
		VariableDefinition variableDefinition = new VariableDefinition(objArr);
		methodBody2.Variables.Add(variableDefinition);
		VariableDefinition variableDefinition2 = new VariableDefinition(objArr);
		methodBody2.Variables.Add(variableDefinition2);
		bool flag = m.ReturnType.MetadataType == MetadataType.Void;
		VariableDefinition variableDefinition3 = null;
		if (!flag && m.ReturnType.IsValueType)
		{
			variableDefinition3 = new VariableDefinition(m.ReturnType);
			methodBody2.Variables.Add(variableDefinition3);
		}
		iLProcessor.Emit(OpCodes.Ldc_I4, m.Parameters.Count);
		iLProcessor.Emit(OpCodes.Newarr, objRef);
		iLProcessor.Emit(OpCodes.Stloc, variableDefinition);
		for (int i = 0; i < m.Parameters.Count; i++)
		{
			ParameterDefinition parameterDefinition = m.Parameters[i];
			iLProcessor.Emit(OpCodes.Ldloc, variableDefinition);
			iLProcessor.Emit(OpCodes.Ldc_I4, i);
			iLProcessor.Emit(OpCodes.Ldarg, parameterDefinition);
			TypeReference typeReference = parameterDefinition.ParameterType;
			ByReferenceType byReferenceType = (ByReferenceType)((typeReference is ByReferenceType) ? typeReference : null);
			if (byReferenceType != null)
			{
				TypeReference elementType = byReferenceType.ElementType;
				iLProcessor.Emit(elementType.IsValueType ? OpCodes.Ldobj : OpCodes.Ldind_Ref, elementType);
				typeReference = elementType;
			}
			if (typeReference.IsValueType)
			{
				iLProcessor.Emit(OpCodes.Box, typeReference);
			}
			iLProcessor.Emit(OpCodes.Stelem_Ref);
		}
		iLProcessor.Emit(OpCodes.Ldstr, m.Name);
		iLProcessor.Emit(OpCodes.Ldstr, m.ReturnType.FullName);
		iLProcessor.Emit(OpCodes.Ldloc, variableDefinition);
		iLProcessor.Emit(OpCodes.Call, invoke);
		iLProcessor.Emit(OpCodes.Stloc, variableDefinition2);
		for (int j = 0; j < m.Parameters.Count; j++)
		{
			ParameterDefinition parameterDefinition2 = m.Parameters[j];
			TypeReference parameterType = parameterDefinition2.ParameterType;
			ByReferenceType byReferenceType2 = (ByReferenceType)((parameterType is ByReferenceType) ? parameterType : null);
			if (byReferenceType2 != null)
			{
				TypeReference elementType2 = byReferenceType2.ElementType;
				VariableDefinition variableDefinition4 = new VariableDefinition(mod_ObjectType);
				methodBody2.Variables.Add(variableDefinition4);
				Instruction instruction = Instruction.Create(OpCodes.Nop);
				iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
				iLProcessor.Emit(OpCodes.Brfalse, instruction);
				iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
				iLProcessor.Emit(OpCodes.Ldlen);
				iLProcessor.Emit(OpCodes.Conv_I4);
				iLProcessor.Emit(OpCodes.Ldc_I4, j + 1);
				iLProcessor.Emit(OpCodes.Ble, instruction);
				iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
				iLProcessor.Emit(OpCodes.Ldc_I4, j + 1);
				iLProcessor.Emit(OpCodes.Ldelem_Ref);
				iLProcessor.Emit(OpCodes.Stloc, variableDefinition4);
				iLProcessor.Emit(OpCodes.Ldloc, variableDefinition4);
				iLProcessor.Emit(OpCodes.Brfalse, instruction);
				iLProcessor.Emit(OpCodes.Ldarg, parameterDefinition2);
				iLProcessor.Emit(OpCodes.Ldloc, variableDefinition4);
				iLProcessor.Emit(OpCodes.Unbox_Any, elementType2);
				iLProcessor.Emit(elementType2.IsValueType ? OpCodes.Stobj : OpCodes.Stind_Ref, elementType2);
				iLProcessor.Append(instruction);
			}
		}
		if (flag)
		{
			iLProcessor.Emit(OpCodes.Ret);
			return;
		}
		Instruction instruction2 = Instruction.Create(OpCodes.Nop);
		Instruction instruction3 = Instruction.Create(OpCodes.Ret);
		iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
		iLProcessor.Emit(OpCodes.Brfalse, instruction2);
		iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
		iLProcessor.Emit(OpCodes.Ldlen);
		iLProcessor.Emit(OpCodes.Conv_I4);
		iLProcessor.Emit(OpCodes.Brfalse, instruction2);
		iLProcessor.Emit(OpCodes.Ldloc, variableDefinition2);
		iLProcessor.Emit(OpCodes.Ldc_I4_0);
		iLProcessor.Emit(OpCodes.Ldelem_Ref);
		iLProcessor.Emit(m.ReturnType.IsValueType ? OpCodes.Unbox_Any : OpCodes.Castclass, m.ReturnType);
		iLProcessor.Emit(OpCodes.Br, instruction3);
		iLProcessor.Append(instruction2);
		if (m.ReturnType.IsValueType)
		{
			iLProcessor.Emit(OpCodes.Ldloca, variableDefinition3);
			iLProcessor.Emit(OpCodes.Initobj, m.ReturnType);
			iLProcessor.Emit(OpCodes.Ldloc, variableDefinition3);
		}
		else
		{
			iLProcessor.Emit(OpCodes.Ldnull);
		}
		iLProcessor.Append(instruction3);
	}
}
