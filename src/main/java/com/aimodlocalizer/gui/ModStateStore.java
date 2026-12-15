package com.aimodlocalizer.gui;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * M2：Mod 处理状态档案（本机持久化 {@code config/ai_mod_localizer/mod_state.json}，纯 Java 可单测）。
 *
 * <p>只持久化「已处理 DONE 基线」：每个 Mod 的版本 + 各命名空间英文内容指纹（内容哈希 + 每键英文 sourceHash）。
 * 暂时跳过（本次运行内存）与永久忽略（{@link IgnoreStore}）都不写这里。记录最后一次成功翻译 / 仅版本变更 / 检查时间。</p>
 *
 * <ul>
 *   <li>文件结构：{@code {"schemaVersion":1,"mods":{"<modId>":{"version":"..","lastTranslatedAt":0,"lastCheckedAt":0,
 *       "namespaces":{"<ns>":{"contentHash":"..","keyHashes":{"<key>":"<hash>"}}}}}}}；</li>
 *   <li><b>坏文件容错</b>：JSON 解析失败 / 顶层非对象 / schemaVersion 不匹配 → 备份为 {@code mod_state.json.corrupt.bak}
 *       并按空状态启动（不崩溃）；单个 Mod 条目字段缺失/类型不对 → 跳过该条并 warn；</li>
 *   <li><b>原子写</b>：{@code .tmp} + ATOMIC_MOVE（不支持时 REPLACE_EXISTING）；写失败不影响内存状态；</li>
 *   <li>内容哈希：每键 = {@link TranslationCache#sourceHash(String)}（英文原文）；namespace contentHash =
 *       {@code sourceHash(按 key 升序拼 "key\0keyHash\n")}，任何键增/删/英文改动都会改变该哈希。</li>
 * </ul>
 */
public final class ModStateStore {

	public static final int SCHEMA_VERSION = 1;
	public static final String CORRUPT_SUFFIX = ".corrupt.bak";

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/** 单个命名空间的内容指纹（不可变）。 */
	public record NamespaceSnapshot(String contentHash, Map<String, String> keyHashes) {
		public NamespaceSnapshot {
			contentHash = contentHash == null ? "" : contentHash;
			keyHashes = keyHashes == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(keyHashes));
		}
	}

	/** 单个 Mod 的持久化记录（不可变）。 */
	public record ModRecord(String version, long lastTranslatedAt, long lastCheckedAt,
			Map<String, NamespaceSnapshot> namespaces) {
		public ModRecord {
			version = version == null ? "" : version;
			namespaces = namespaces == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(namespaces));
		}
	}

	private final Path file;
	private final ConcurrentHashMap<String, ModRecord> mods = new ConcurrentHashMap<>();
	private final Object ioLock = new Object();
	private volatile boolean loaded = false;

	/** @param file 状态档案文件；{@code null} 表示纯内存（不落盘，测试用）。 */
	public ModStateStore(Path file) {
		this.file = file;
		load();
	}

	public static ModStateStore load(Path file) {
		return new ModStateStore(file);
	}

	public static ModStateStore inMemory() {
		return new ModStateStore(null);
	}

	// ------------------------------------------------------------------
	// 查询 / 更新
	// ------------------------------------------------------------------

	public Optional<ModRecord> get(String modId) {
		return modId == null ? Optional.empty() : Optional.ofNullable(mods.get(modId));
	}

	/** 全部记录的只读快照。 */
	public Map<String, ModRecord> all() {
		return Collections.unmodifiableMap(new TreeMap<>(mods));
	}

	/**
	 * 标记 Mod 已完成（记录当前版本与各命名空间英文指纹，更新翻译/检查时间），并落盘。
	 *
	 * <p>Y5 并发保护：若已有更新的记录（{@code now < 现有 lastCheckedAt}，例如旧快照晚到），忽略本次旧写入，避免旧基线覆盖新基线。</p>
	 */
	public void markDone(String modId, String version, Map<String, NamespaceSnapshot> namespaces, long now) {
		if (modId == null || modId.isEmpty()) {
			return;
		}
		ModRecord old = mods.get(modId);
		if (old != null && now < old.lastCheckedAt()) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] mod_state: ignore stale markDone for {} (now={} < existing={})",
					modId, now, old.lastCheckedAt());
			return;
		}
		mods.put(modId, new ModRecord(version, now, now, namespaces));
		flush();
	}

	/** 仅版本号变化（英文内容无变化）：更新版本基线并记检查时间，不触发翻译/询问，并落盘（旧时间戳写入忽略）。 */
	public void bumpVersionOnly(String modId, String version, long now) {
		if (modId == null) {
			return;
		}
		ModRecord old = mods.get(modId);
		if (old == null || now < old.lastCheckedAt()) {
			return;
		}
		mods.put(modId, new ModRecord(version, old.lastTranslatedAt(), now, old.namespaces()));
		flush();
	}

	/** 立即落盘（把当前内存状态原子写入文件）。 */
	public void flush() {
		if (file == null) {
			return;
		}
		synchronized (ioLock) {
			try {
				JsonObject root = new JsonObject();
				root.addProperty("schemaVersion", SCHEMA_VERSION);
				JsonObject modsObj = new JsonObject();
				for (Map.Entry<String, ModRecord> e : new TreeMap<>(mods).entrySet()) {
					ModRecord r = e.getValue();
					JsonObject mo = new JsonObject();
					mo.addProperty("version", r.version());
					mo.addProperty("lastTranslatedAt", r.lastTranslatedAt());
					mo.addProperty("lastCheckedAt", r.lastCheckedAt());
					JsonObject nss = new JsonObject();
					for (Map.Entry<String, NamespaceSnapshot> ne : r.namespaces().entrySet()) {
						JsonObject no = new JsonObject();
						no.addProperty("contentHash", ne.getValue().contentHash());
						JsonObject kh = new JsonObject();
						for (Map.Entry<String, String> ke : ne.getValue().keyHashes().entrySet()) {
							kh.addProperty(ke.getKey(), ke.getValue());
						}
						no.add("keyHashes", kh);
						nss.add(ne.getKey(), no);
					}
					mo.add("namespaces", nss);
					modsObj.add(e.getKey(), mo);
				}
				root.add("mods", modsObj);
				byte[] bytes = (GSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
				Path parent = file.toAbsolutePath().getParent();
				if (parent != null) {
					Files.createDirectories(parent);
				}
				Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
				Files.write(tmp, bytes);
				try {
					Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (IOException | RuntimeException e) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] mod_state flush failed: {}", e.getClass().getSimpleName() + ": " + e.getMessage());
			}
		}
	}

	// ------------------------------------------------------------------
	// 指纹工具
	// ------------------------------------------------------------------

	/** 计算某命名空间的英文指纹（按 key 排序；哈希用 {@link TranslationCache#sourceHash(String)}）。 */
	public static NamespaceSnapshot snapshotOf(NamespaceInfo ns) {
		TreeMap<String, String> keyHashes = new TreeMap<>();
		if (ns != null && ns.entries() != null) {
			for (LanguageEntry entry : ns.entries()) {
				keyHashes.put(entry.key(), TranslationCache.sourceHash(entry.englishValue()));
			}
		}
		return new NamespaceSnapshot(computeContentHash(keyHashes), keyHashes);
	}

	/** 计算 Mod 当前（扫描结果中）各命名空间指纹。 */
	public static Map<String, NamespaceSnapshot> snapshotsOf(ModInfo mod) {
		Map<String, NamespaceSnapshot> out = new TreeMap<>();
		if (mod != null && mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null) {
					out.put(ns.namespace(), snapshotOf(ns));
				}
			}
		}
		return out;
	}

	/** contentHash = sourceHash(按 key 升序拼 "key\0keyHash\n")。 */
	public static String computeContentHash(Map<String, String> keyHashes) {
		StringBuilder sb = new StringBuilder();
		new TreeMap<>(keyHashes == null ? Map.of() : keyHashes).forEach((k, v) -> sb.append(k).append('\u0000').append(v).append('\n'));
		return TranslationCache.sourceHash(sb.toString());
	}

	// ------------------------------------------------------------------
	// 加载
	// ------------------------------------------------------------------

	private void load() {
		if (file == null || !Files.isRegularFile(file)) {
			loaded = true;
			return;
		}
		synchronized (ioLock) {
			try {
				String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
				JsonElement parsed = JsonParser.parseString(text);
				if (parsed == null || !parsed.isJsonObject()) {
					throw new IOException("顶层不是 JSON 对象");
				}
				JsonObject root = parsed.getAsJsonObject();
				JsonElement sv = root.get("schemaVersion");
				if (sv == null || !sv.isJsonPrimitive() || !sv.getAsJsonPrimitive().isNumber()
						|| sv.getAsInt() != SCHEMA_VERSION) {
					throw new IOException("schemaVersion 不受支持");
				}
				JsonElement modsEl = root.get("mods");
				if (modsEl == null || !modsEl.isJsonObject()) {
					throw new IOException("缺少 mods 对象");
				}
				Map<String, ModRecord> parsedMods = new LinkedHashMap<>();
				for (Map.Entry<String, JsonElement> me : modsEl.getAsJsonObject().entrySet()) {
					try {
						ModRecord rec = parseRecord(me.getValue());
						if (rec != null) {
							parsedMods.put(me.getKey(), rec);
						}
					} catch (RuntimeException e) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] mod_state: skip invalid mod entry {}: {}", me.getKey(), e.getMessage());
					}
				}
				mods.clear();
				mods.putAll(parsedMods);
			} catch (RuntimeException | IOException e) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] mod_state: corrupt/invalid file, resetting to empty: {}",
						e.getClass().getSimpleName() + ": " + e.getMessage());
				mods.clear();
				try {
					Files.move(file, file.resolveSibling(file.getFileName() + CORRUPT_SUFFIX), StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
					// 改名失败也按空状态继续
				}
			} finally {
				loaded = true;
			}
		}
	}

	private static ModRecord parseRecord(JsonElement el) {
		if (el == null || !el.isJsonObject()) {
			throw new IllegalArgumentException("记录不是对象");
		}
		JsonObject o = el.getAsJsonObject();
		String version = stringOrEmpty(o.get("version"));
		long lastTranslated = longOrZero(o.get("lastTranslatedAt"));
		long lastChecked = longOrZero(o.get("lastCheckedAt"));
		Map<String, NamespaceSnapshot> namespaces = new TreeMap<>();
		JsonElement nssEl = o.get("namespaces");
		if (nssEl != null && nssEl.isJsonObject()) {
			for (Map.Entry<String, JsonElement> ne : nssEl.getAsJsonObject().entrySet()) {
				JsonElement noEl = ne.getValue();
				if (noEl == null || !noEl.isJsonObject()) {
					continue;
				}
				JsonObject no = noEl.getAsJsonObject();
				String contentHash = stringOrEmpty(no.get("contentHash"));
				Map<String, String> keyHashes = new TreeMap<>();
				JsonElement khEl = no.get("keyHashes");
				if (khEl != null && khEl.isJsonObject()) {
					for (Map.Entry<String, JsonElement> ke : khEl.getAsJsonObject().entrySet()) {
						JsonElement v = ke.getValue();
						if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
							keyHashes.put(ke.getKey(), v.getAsString());
						}
					}
				}
				namespaces.put(ne.getKey(), new NamespaceSnapshot(contentHash, keyHashes));
			}
		}
		return new ModRecord(version, lastTranslated, lastChecked, namespaces);
	}

	private static String stringOrEmpty(JsonElement el) {
		return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : "";
	}

	private static long longOrZero(JsonElement el) {
		return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber() ? el.getAsLong() : 0L;
	}

	/** 供测试：是否已完成首次加载。 */
	public boolean isLoaded() {
		return loaded;
	}
}
