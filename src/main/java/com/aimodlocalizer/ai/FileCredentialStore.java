package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * P7：本机持久化凭据存储（密文由 {@link BlobCipher} 封装，Windows 上为 DPAPI；纯 Java 可注入假 cipher 单测）。
 *
 * <h2>文件格式（{@code <configDir>/ai_mod_localizer/credentials.dat}）</h2>
 * <pre>
 * MAGIC("AIMLCRED1\n") + SHA-256(ciphertext 32 字节) + ciphertext
 * ciphertext = cipher.seal( UTF-8( JSON 数组 [{"service":..,"account":..,"secret":..}] ) )
 * </pre>
 *
 * <ul>
 *   <li><b>绝不落明文</b>：文件里只有 DPAPI 密文与摘要；日志/异常信息不含密钥或密文内容；</li>
 *   <li><b>内存是会话内权威副本</b>：{@code store/clear} 先更新内存再尽力落盘（同步锁内完成）；
 *       落盘失败 {@code persistedOk=false} / {@link #lastError()} 记原因，但内存仍可用（不丢当前会话的 key）；</li>
 *   <li><b>惰性加载</b>：首次 {@code get/store/clear} 或 {@link #preload()} 时读盘并校验魔数 + SHA-256 摘要 + 解密 + 解析 JSON；
 *       任何一步失败 → 清空内存、把文件改名为 {@code credentials.dat.corrupt.bak}、{@link #lastError()} 记原因，
 *       绝不向外抛异常让游戏崩溃；</li>
 *   <li><b>原子写</b>：{@code credentials.dat.tmp} 写入后 ATOMIC_MOVE/REPLACE_EXISTING 替换；</li>
 *   <li>{@code clear()} 后若内存为空直接删除凭据文件；否则重写剩余条目。</li>
 * </ul>
 */
public final class FileCredentialStore implements CredentialStore {

	/** 文件魔数（ASCII，9 字节）。 */
	public static final String MAGIC = "AIMLCRED1\n";
	/** 损坏文件的备份文件名后缀。 */
	public static final String CORRUPT_SUFFIX = ".corrupt.bak";
	private static final String TMP_SUFFIX = ".tmp";
	private static final int DIGEST_LEN = 32;

	private static final Gson GSON = new Gson();

	private final Path file;
	private final BlobCipher cipher;
	private final ConcurrentHashMap<String, String> memory = new ConcurrentHashMap<>();
	private final Object ioLock = new Object();
	private volatile boolean loaded = false;
	private volatile boolean persistedOk = true;
	private volatile String lastError = "";

	/**
	 * @param file   凭据文件路径（可不存在）
	 * @param cipher 密文封装器（不得为 null）
	 */
	public FileCredentialStore(Path file, BlobCipher cipher) {
		if (file == null) {
			throw new IllegalArgumentException("file 不能为 null");
		}
		if (cipher == null) {
			throw new IllegalArgumentException("cipher 不能为 null");
		}
		this.file = file;
		this.cipher = cipher;
	}

	/**
	 * 生产工厂：Windows 上 DPAPI 可用 → {@link FileCredentialStore}；否则降级为 {@link InMemoryCredentialStore}。
	 */
	public static CredentialStore create(Path file) {
		DpapiBlobCipher cipher = DpapiBlobCipher.tryCreate();
		if (cipher == null) {
			return new InMemoryCredentialStore();
		}
		return new FileCredentialStore(file, cipher);
	}

	@Override
	public boolean isPersistent() {
		return true;
	}

	@Override
	public String lastError() {
		return lastError;
	}

	@Override
	public void preload() {
		ensureLoaded();
	}

	@Override
	public Optional<String> get(String service, String account) {
		ensureLoaded();
		String v = memory.get(mapKey(service, account));
		return v == null ? Optional.empty() : Optional.of(v);
	}

	@Override
	public void store(String service, String account, String secret) {
		ensureLoaded();
		String key = mapKey(service, account);
		memory.put(key, secret == null ? "" : secret);
		synchronized (ioLock) {
			persistLocked();
		}
	}

	@Override
	public void clear(String service, String account) {
		ensureLoaded();
		memory.remove(mapKey(service, account));
		synchronized (ioLock) {
			if (memory.isEmpty()) {
				try {
					Files.deleteIfExists(file);
					persistedOk = true;
					lastError = "";
				} catch (IOException e) {
					persistedOk = false;
					lastError = "删除凭据文件失败: " + e.getClass().getSimpleName();
				}
			} else {
				persistLocked();
			}
		}
	}

	/** 供诊断/测试：最近一次落盘是否成功。 */
	public boolean isPersistedOk() {
		return persistedOk;
	}

	/** 损坏备份文件路径。 */
	public Path corruptBackupPath() {
		return file.resolveSibling(file.getFileName() + CORRUPT_SUFFIX);
	}

	// ------------------------------------------------------------------
	// 加载
	// ------------------------------------------------------------------

	private void ensureLoaded() {
		if (loaded) {
			return;
		}
		synchronized (ioLock) {
			if (loaded) {
				return;
			}
			loaded = true;
			loadLocked();
		}
	}

	private void loadLocked() {
		if (!Files.isRegularFile(file)) {
			return;
		}
		try {
			byte[] all = Files.readAllBytes(file);
			byte[] magic = MAGIC.getBytes(StandardCharsets.US_ASCII);
			if (all.length < magic.length + DIGEST_LEN) {
				throw new IOException("文件过短");
			}
			if (!Arrays.equals(Arrays.copyOfRange(all, 0, magic.length), magic)) {
				throw new IOException("魔数不匹配");
			}
			byte[] digest = Arrays.copyOfRange(all, magic.length, magic.length + DIGEST_LEN);
			byte[] ciphertext = Arrays.copyOfRange(all, magic.length + DIGEST_LEN, all.length);
			if (!Arrays.equals(digest, sha256(ciphertext))) {
				throw new IOException("密文摘要校验失败（文件被篡改或损坏）");
			}
			byte[] plain = cipher.open(ciphertext);
			parseAndFill(plain);
			lastError = "";
		} catch (Throwable t) {
			String reason = describe(t);
			memory.clear();
			lastError = "凭据文件无法读取（需重新输入 API Key）: " + reason;
			quarantine(reason);
		}
	}

	private void parseAndFill(byte[] plain) {
		if (plain == null) {
			throw new IllegalStateException("解密结果为空");
		}
		String json = new String(plain, StandardCharsets.UTF_8);
		JsonElement root = JsonParser.parseString(json);
		if (root == null || !root.isJsonArray()) {
			throw new IllegalStateException("凭据 JSON 顶层不是数组");
		}
		JsonArray arr = root.getAsJsonArray();
		Map<String, String> parsed = new TreeMap<>();
		for (JsonElement el : arr) {
			if (el == null || !el.isJsonObject()) {
				continue;
			}
			JsonObject obj = el.getAsJsonObject();
			JsonElement eService = obj.get("service");
			JsonElement eAccount = obj.get("account");
			JsonElement eSecret = obj.get("secret");
			if (eService == null || eAccount == null || eSecret == null
					|| !eService.isJsonPrimitive() || !eAccount.isJsonPrimitive() || !eSecret.isJsonPrimitive()) {
				continue;
			}
			parsed.put(mapKey(eService.getAsString(), eAccount.getAsString()), eSecret.getAsString());
		}
		memory.clear();
		memory.putAll(parsed);
	}

	private void quarantine(String reason) {
		try {
			if (Files.exists(file)) {
				Files.move(file, corruptBackupPath(), StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException ignored) {
			// 改名失败也不再抛出；文件仍无法解密，内存保持为空
		}
	}

	// ------------------------------------------------------------------
	// 落盘
	// ------------------------------------------------------------------

	private void persistLocked() {
		try {
			JsonArray arr = new JsonArray();
			memory.entrySet().stream()
					.sorted(Comparator.comparing(Map.Entry::getKey))
					.forEach(e -> {
						String[] parts = splitKey(e.getKey());
						JsonObject o = new JsonObject();
						o.addProperty("service", parts[0]);
						o.addProperty("account", parts[1]);
						o.addProperty("secret", e.getValue());
						arr.add(o);
					});
			byte[] plain = GSON.toJson(arr).getBytes(StandardCharsets.UTF_8);
			byte[] ciphertext = cipher.seal(plain);
			byte[] magic = MAGIC.getBytes(StandardCharsets.US_ASCII);
			byte[] digest = sha256(ciphertext);
			byte[] out = new byte[magic.length + digest.length + ciphertext.length];
			System.arraycopy(magic, 0, out, 0, magic.length);
			System.arraycopy(digest, 0, out, magic.length, digest.length);
			System.arraycopy(ciphertext, 0, out, magic.length + digest.length, ciphertext.length);

			Path parent = file.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			Path tmp = file.resolveSibling(file.getFileName() + TMP_SUFFIX);
			Files.write(tmp, out);
			try {
				Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
			persistedOk = true;
			lastError = "";
		} catch (Throwable t) {
			// 落盘失败：内存仍可用，仅记录类别（不含任何密钥/密文内容）
			persistedOk = false;
			lastError = "凭据落盘失败（本次会话仍可用，重启后需重新输入）: " + describe(t);
		}
	}

	// ------------------------------------------------------------------
	// 工具
	// ------------------------------------------------------------------

	private static String mapKey(String service, String account) {
		return (service == null ? "" : service) + "\u0000" + (account == null ? "" : account);
	}

	private static String[] splitKey(String key) {
		int idx = key.indexOf('\u0000');
		if (idx < 0) {
			return new String[]{key, ""};
		}
		return new String[]{key.substring(0, idx), key.substring(idx + 1)};
	}

	private static byte[] sha256(byte[] data) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(data);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException("SHA-256 不可用", e);
		}
	}

	/** 诊断用：SHA-256 十六进制（不含凭据）。 */
	public static String hex(byte[] data) {
		return HexFormat.of().formatHex(data);
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String m = t.getMessage();
		String core = t.getClass().getSimpleName() + (m == null || m.isBlank() ? "" : ": " + m);
		return core.length() > 160 ? core.substring(0, 160) + "…" : core;
	}
}
