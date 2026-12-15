package com.aimodlocalizer.ai;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Windows DPAPI 密文封装器（JDK 25 FFM + {@code crypt32.dll}，零第三方依赖）。
 *
 * <ul>
 *   <li>调用 {@code CryptProtectData}/{@code CryptUnprotectData}（用户范围：密文与当前 Windows 用户绑定，换用户/换机器不可解）；
 *       flags 仅用 {@code CRYPTPROTECT_UI_FORBIDDEN=0x01}（禁止弹 UI，不用 LOCAL_MACHINE）；</li>
 *   <li>附加熵为固定常量应用域分隔，避免其他程序用同一 API 无熵解密；</li>
 *   <li>{@code DATA_BLOB} 布局（x64：4 字节 cbData + 4 字节填充 + 8 字节指针），VarHandle 访问必须带坐标 {@code (seg, 0L, v)}；</li>
 *   <li>{@link #tryCreate()} 在非 Windows / 非 64 位 / 符号缺失时返回 {@code null}（不抛），调用方降级为内存凭据存储；</li>
 *   <li>本类不打印明文/密文；异常信息只含函数名与 GetLastError 码。</li>
 * </ul>
 */
public final class DpapiBlobCipher implements BlobCipher {

	private static final int CRYPTPROTECT_UI_FORBIDDEN = 0x01;
	private static final byte[] ENTROPY = "ai_mod_localizer/credential-store/v1".getBytes(StandardCharsets.UTF_8);
	private static final String CRYPT32 = "crypt32.dll";
	private static final String KERNEL32 = "kernel32.dll";

	private static final StructLayout DATA_BLOB = MemoryLayout.structLayout(
			ValueLayout.JAVA_INT.withName("cbData"),
			MemoryLayout.paddingLayout(4),
			ValueLayout.ADDRESS.withName("pbData"));
	private static final VarHandle CB_DATA =
			DATA_BLOB.varHandle(MemoryLayout.PathElement.groupElement("cbData"));
	private static final VarHandle PB_DATA =
			DATA_BLOB.varHandle(MemoryLayout.PathElement.groupElement("pbData"));

	private static final long BLOB_BYTES = DATA_BLOB.byteSize();
	private static final long PTR_BYTES = ValueLayout.ADDRESS.byteSize();

	private final MethodHandle cryptProtect;
	private final MethodHandle cryptUnprotect;
	private final MethodHandle localFree;

	private DpapiBlobCipher(MethodHandle cryptProtect, MethodHandle cryptUnprotect, MethodHandle localFree) {
		this.cryptProtect = cryptProtect;
		this.cryptUnprotect = cryptUnprotect;
		this.localFree = localFree;
	}

	/**
	 * 尝试初始化 DPAPI 封装器。
	 *
	 * @return 可用的封装器；非 Windows / 非 64 位 / 符号缺失时返回 {@code null}
	 */
	public static DpapiBlobCipher tryCreate() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		if (!os.contains("win")) {
			return null;
		}
		if (PTR_BYTES != 8L) {
			return null; // 仅支持 64 位布局（DATA_BLOB 填充按 x64 写死）
		}
		try {
			Linker linker = Linker.nativeLinker();
			Arena global = Arena.global();
			SymbolLookup crypt32 = SymbolLookup.libraryLookup(CRYPT32, global);
			SymbolLookup kernel32 = SymbolLookup.libraryLookup(KERNEL32, global);
			MemorySegment pProtect = crypt32.find("CryptProtectData").orElse(null);
			MemorySegment pUnprotect = crypt32.find("CryptUnprotectData").orElse(null);
			MemorySegment pFree = kernel32.find("LocalFree").orElse(null);
			if (pProtect == null || pUnprotect == null || pFree == null) {
				return null;
			}
			FunctionDescriptor cryptDesc = FunctionDescriptor.of(
					ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
					ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS);
			MethodHandle protect = linker.downcallHandle(pProtect, cryptDesc);
			MethodHandle unprotect = linker.downcallHandle(pUnprotect, cryptDesc);
			MethodHandle free = linker.downcallHandle(pFree, FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			return new DpapiBlobCipher(protect, unprotect, free);
		} catch (Throwable t) {
			return null;
		}
	}

	@Override
	public byte[] seal(byte[] plain) throws Exception {
		if (plain == null) {
			throw new IllegalArgumentException("plain 不能为 null");
		}
		return call(true, plain);
	}

	@Override
	public byte[] open(byte[] sealed) throws Exception {
		if (sealed == null) {
			throw new IllegalArgumentException("sealed 不能为 null");
		}
		return call(false, sealed);
	}

	private byte[] call(boolean protect, byte[] input) throws Exception {
		try (Arena arena = Arena.ofConfined()) {
			MemorySegment inBytes = arena.allocate(Math.max(1, input.length));
			MemorySegment.copy(input, 0, inBytes, ValueLayout.JAVA_BYTE, 0, input.length);
			MemorySegment inBlob = arena.allocate(BLOB_BYTES);
			CB_DATA.set(inBlob, 0L, input.length);
			PB_DATA.set(inBlob, 0L, inBytes);

			MemorySegment entropyBytes = arena.allocate(ENTROPY.length);
			MemorySegment.copy(ENTROPY, 0, entropyBytes, ValueLayout.JAVA_BYTE, 0, ENTROPY.length);
			MemorySegment entropyBlob = arena.allocate(BLOB_BYTES);
			CB_DATA.set(entropyBlob, 0L, ENTROPY.length);
			PB_DATA.set(entropyBlob, 0L, entropyBytes);

			MemorySegment outBlob = arena.allocate(BLOB_BYTES);
			CB_DATA.set(outBlob, 0L, 0);
			PB_DATA.set(outBlob, 0L, MemorySegment.NULL);

			int ok;
			try {
				if (protect) {
					ok = (int) cryptProtect.invokeExact(inBlob, MemorySegment.NULL, entropyBlob,
							MemorySegment.NULL, MemorySegment.NULL, CRYPTPROTECT_UI_FORBIDDEN, outBlob);
				} else {
					ok = (int) cryptUnprotect.invokeExact(inBlob, MemorySegment.NULL, entropyBlob,
							MemorySegment.NULL, MemorySegment.NULL, CRYPTPROTECT_UI_FORBIDDEN, outBlob);
				}
			} catch (Throwable t) {
				throw new IllegalStateException("DPAPI 调用失败 (" + (protect ? "CryptProtectData" : "CryptUnprotectData") + "): " + t, t);
			}
			if (ok == 0) {
				int err = lastError();
				throw new IllegalStateException("DPAPI " + (protect ? "CryptProtectData" : "CryptUnprotectData")
						+ " 返回失败，GetLastError=" + err);
			}
			MemorySegment outPtr = (MemorySegment) PB_DATA.get(outBlob, 0L);
			int outLen = (int) CB_DATA.get(outBlob, 0L);
			if (outPtr == null || outPtr.equals(MemorySegment.NULL) || outLen < 0) {
				throw new IllegalStateException("DPAPI 返回空输出");
			}
			try {
				byte[] out = new byte[outLen];
				MemorySegment real = outPtr.reinterpret(outLen);
				MemorySegment.copy(real, ValueLayout.JAVA_BYTE, 0, out, 0, outLen);
				return out;
			} finally {
				localFreeQuietly(outPtr);
			}
		}
	}

	private void localFreeQuietly(MemorySegment ptr) {
		try {
			MemorySegment ignored = (MemorySegment) localFree.invokeExact(ptr);
			if (ignored != null) {
				// LocalFree 成功返回 NULL
			}
		} catch (Throwable ignored) {
			// 释放失败不影响已复制出的结果
		}
	}

	private static int lastError() {
		try {
			Linker linker = Linker.nativeLinker();
			SymbolLookup k32 = SymbolLookup.libraryLookup(KERNEL32, Arena.global());
			MemorySegment getLastError = k32.find("GetLastError").orElse(null);
			if (getLastError == null) {
				return -1;
			}
			MethodHandle h = linker.downcallHandle(getLastError, FunctionDescriptor.of(ValueLayout.JAVA_INT));
			return (int) h.invokeExact();
		} catch (Throwable t) {
			return -1;
		}
	}
}
