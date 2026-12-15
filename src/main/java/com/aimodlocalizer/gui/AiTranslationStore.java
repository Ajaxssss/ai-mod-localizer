package com.aimodlocalizer.gui;

import com.aimodlocalizer.pack.NamespaceTranslations;
import com.aimodlocalizer.pack.TranslationInputLoader;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 译文落盘器：把翻译结果合并写入 {@code <translationsDir>/<namespace>/zh_cn.ai.json}。
 *
 * <p>文件格式与 Phase 2 {@link TranslationInputLoader} 约定一致：<b>扁平 JSON 对象 {@code {"key": "中文译文"}}</b>，UTF-8。
 * 只写 {@code zh_cn.ai.json}（机器译文），<b>绝不改动</b>人工维护的 {@code zh_cn.json}；两者同时存在时输入加载器会以人工译文为高优先级。</p>
 *
 * <ul>
 *   <li><b>合并写回</b>：目标文件已存在时先读旧内容，新译文覆盖同键、不同键保留（避免不同 Mod/多次翻译之间互相抹掉）；</li>
 *   <li><b>namespace 校验</b>：目录名必须满足 {@code [a-z0-9_.-]+} 且不含 {@code ..}，防止路径穿越；</li>
 *   <li><b>旧文件损坏容错</b>：原文件不是合法 JSON/顶层非对象时先备份为 {@code zh_cn.ai.json.corrupt.bak}，再用本次译文重建，避免整次翻译因旧文件坏掉而写不进去；</li>
 *   <li><b>原子替换</b>：先写同目录 {@code .tmp} 再 move 覆盖（不支持原子移动时退回 REPLACE_EXISTING），避免写到一半的半个 JSON 被资源包加载器读到；</li>
 *   <li>不依赖 Minecraft，可单测。</li>
 * </ul>
 */
public final class AiTranslationStore {

	/** 机器译文文件名（与 {@link TranslationInputLoader#GENERATED_FILE} 一致）。 */
	public static final String AI_FILE = TranslationInputLoader.GENERATED_FILE;
	/** 旧文件损坏时的备份文件名。 */
	public static final String CORRUPT_BACKUP_FILE = AI_FILE + ".corrupt.bak";
	/**
	 * 机译元数据 sidecar（Y3）：扁平 JSON {@code {"key": "<生成该译文时的英文 sourceHash>"}}。
	 * Phase 2 输入加载器只读 zh_cn.json / zh_cn.ai.json，不会读取或受此文件影响；用于判断「某键的 existing 机译是否已对应当前英文」。
	 */
	public static final String META_FILE = AI_FILE + ".meta.json";

	/** namespace 文件级写锁（Y5）：同一进程内队列每批写、重扫清理、测试并发写同一 zh_cn.ai.json 时串行化。 */
	private static final ConcurrentHashMap<String, Object> FILE_LOCKS = new ConcurrentHashMap<>();

	private static Object lockFor(Path file) {
		return FILE_LOCKS.computeIfAbsent(file.toAbsolutePath().normalize().toString(), k -> new Object());
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final Path translationsDir;

	/**
	 * @param translationsDir 形如 {@code <configDir>/ai_mod_localizer/translations} 的根目录（不要求已存在）
	 */
	public AiTranslationStore(Path translationsDir) {
		if (translationsDir == null) {
			throw new IllegalArgumentException("translationsDir 不能为 null");
		}
		this.translationsDir = translationsDir;
	}

	/**
	 * 一次合并写入的结果。
	 *
	 * @param namespace      命名空间
	 * @param file           写入的 zh_cn.ai.json 路径
	 * @param totalKeys      合并后文件内总键数
	 * @param addedKeys      本次新增的键数
	 * @param overwrittenKeys 本次覆盖已有键的键数
	 * @param backupCreated  是否因旧文件损坏而创建了 .corrupt.bak 备份
	 * @param written        是否真正写了文件（本次译文为空时不写）
	 */
	public record WriteResult(String namespace, Path file, int totalKeys, int addedKeys, int overwrittenKeys,
			boolean backupCreated, boolean written) {
	}

	/** 某 namespace 对应的 zh_cn.ai.json 路径（namespace 非法时抛 IllegalArgumentException）。 */
	public Path fileFor(String namespace) {
		if (!NamespaceTranslations.isValidNamespace(namespace)) {
			throw new IllegalArgumentException("非法 namespace（必须匹配 [a-z0-9_.-]+ 且不含 ..）: " + namespace);
		}
		return translationsDir.resolve(namespace).resolve(AI_FILE);
	}

	/**
	 * 把新译文合并进 {@code <namespace>/zh_cn.ai.json} 并写回（UTF-8 扁平 JSON）。
	 *
	 * @param namespace    资源命名空间（不得用 modId 代替，需为实际的 {@code assets/<namespace>}）
	 * @param translations key -> 中文译文（null/空映射时只读取旧值计数、不写文件）
	 * @return 写入统计
	 * @throws IOException 目录创建或写盘失败
	 */
	public WriteResult mergeAndWrite(String namespace, Map<String, String> translations) throws IOException {
		return mergeAndWrite(namespace, translations, Map.of());
	}

	/**
	 * 合并写回并同步机译元数据 sidecar（Y3）：{@code keySourceHashes} 给出本次写入的译文对应的英文 sourceHash，
	 * 写入 zh_cn.ai.json 后把 {@code zh_cn.ai.meta.json} 中这些键的哈希更新（保留未涉及键、移除已不存在的键）。
	 * 同一 namespace 的写操作经文件级锁串行（Y5），临时文件名带 UUID 避免并发撞名。
	 */
	public WriteResult mergeAndWrite(String namespace, Map<String, String> translations,
			Map<String, String> keySourceHashes) throws IOException {
		Path file = fileFor(namespace);
		synchronized (lockFor(file)) {
			return mergeAndWriteLocked(namespace, file, translations, keySourceHashes);
		}
	}

	private WriteResult mergeAndWriteLocked(String namespace, Path file, Map<String, String> translations,
			Map<String, String> keySourceHashes) throws IOException {
		Map<String, String> merged = new LinkedHashMap<>();
		boolean backupCreated = false;
		if (Files.isRegularFile(file)) {
			try {
				merged.putAll(readStrict(file));
			} catch (IOException | RuntimeException e) {
				backupCorrupt(file);
				backupCreated = true;
			}
		}
		int before = merged.size();
		int added = 0;
		int overwritten = 0;
		if (translations != null) {
			for (Map.Entry<String, String> e : translations.entrySet()) {
				String key = e.getKey();
				String value = e.getValue();
				if (key == null || value == null) {
					continue;
				}
				if (merged.containsKey(key)) {
					if (!value.equals(merged.get(key))) {
						overwritten++;
					}
				} else {
					added++;
				}
				merged.put(key, value);
			}
		}
		if (translations == null || translations.isEmpty()) {
			return new WriteResult(namespace, file, before, 0, 0, backupCreated, false);
		}
		writeAtomically(file, merged);
		updateMetaLocked(file, merged, translations, keySourceHashes);
		return new WriteResult(namespace, file, merged.size(), added, overwritten, backupCreated, true);
	}

	/** 读取某 namespace 的机译元数据（key → 英文 sourceHash）；文件缺失/损坏返回空映射（不抛）。 */
	public Map<String, String> readSourceHashes(String namespace) {
		if (!NamespaceTranslations.isValidNamespace(namespace)) {
			return Map.of();
		}
		return readSourceHashesFile(fileFor(namespace).resolveSibling(META_FILE));
	}

	private static Map<String, String> readSourceHashesFile(Path metaFile) {
		if (metaFile == null || !Files.isRegularFile(metaFile)) {
			return Map.of();
		}
		try {
			return readStrict(metaFile);
		} catch (IOException | RuntimeException e) {
			return Map.of();
		}
	}

	/** 更新 sidecar 元数据：只保留 merged 中的键；本次写入且有 hash 的键更新为新 hash，其余保留旧值。 */
	private static void updateMetaLocked(Path aiFile, Map<String, String> merged, Map<String, String> translations,
			Map<String, String> keySourceHashes) {
		Path metaFile = aiFile.resolveSibling(META_FILE);
		try {
			Map<String, String> old = readSourceHashesFile(metaFile);
			Map<String, String> meta = new LinkedHashMap<>();
			for (String key : merged.keySet()) {
				boolean writtenNow = translations != null && translations.containsKey(key);
				String newHash = writtenNow && keySourceHashes != null ? keySourceHashes.get(key) : null;
				if (newHash != null && !newHash.isBlank()) {
					meta.put(key, newHash);
				} else if (old.containsKey(key)) {
					meta.put(key, old.get(key));
				}
			}
			if (meta.isEmpty()) {
				Files.deleteIfExists(metaFile);
			} else if (!meta.equals(old) || !Files.isRegularFile(metaFile)) {
				writeAtomically(metaFile, meta);
			}
		} catch (IOException | RuntimeException ignored) {
			// 元数据 sidecar 失败不影响主译文文件（最坏下次对 modified 键保守重译一次）
		}
	}

	/**
	 * 删除键清理（P5/M4）：仅保留 {@code validKeys ∩ 现有键}——不新增键、不覆盖已有值、绝不触碰人工 {@code zh_cn.json}。
	 *
	 * <ul>
	 *   <li>目标 {@code zh_cn.ai.json} 不存在或旧文件损坏：无现有键可清理，不写盘、不建文件（损坏文件按无现有处理，返回空）；</li>
	 *   <li>无键被移除（现有键全在 validKeys 中）：不写盘，返回空列表；</li>
	 *   <li>有键被移除：把保留键按原值原子写回（仍为扁平 UTF-8 JSON），返回被移除的键（按原文件顺序）。</li>
	 * </ul>
	 *
	 * @param namespace 资源命名空间
	 * @param validKeys 当前扫描到的该 namespace 英文键全集（全局并集）
	 * @return 被移除的键列表（无变化为空）
	 * @throws IOException 写盘失败
	 */
	public java.util.List<String> retainKeys(String namespace, java.util.Set<String> validKeys) throws IOException {
		Path file = fileFor(namespace);
		synchronized (lockFor(file)) {
			return retainKeysLocked(file, validKeys);
		}
	}

	private java.util.List<String> retainKeysLocked(Path file, java.util.Set<String> validKeys) throws IOException {
		if (!Files.isRegularFile(file)) {
			return java.util.List.of();
		}
		Map<String, String> existing;
		try {
			existing = readStrict(file);
		} catch (IOException | RuntimeException e) {
			return java.util.List.of(); // 旧文件损坏：无「现有有效键」可谈，交由后续正常写入/备份重建
		}
		java.util.Set<String> valid = validKeys == null ? java.util.Set.of() : validKeys;
		Map<String, String> kept = new LinkedHashMap<>();
		java.util.List<String> removed = new java.util.ArrayList<>();
		for (Map.Entry<String, String> e : existing.entrySet()) {
			if (valid.contains(e.getKey())) {
				kept.put(e.getKey(), e.getValue());
			} else {
				removed.add(e.getKey());
			}
		}
		if (removed.isEmpty()) {
			return java.util.List.of();
		}
		if (kept.isEmpty()) {
			// 全部失效：写空对象（保留合法 JSON 文件，而非删除目录/文件，避免路径状态歧义）
			kept = new LinkedHashMap<>();
		}
		writeAtomically(file, kept);
		// 同步清理 sidecar：只保留仍存在的键，移除被删键的元数据
		Path metaFile = file.resolveSibling(META_FILE);
		if (Files.isRegularFile(metaFile)) {
			Map<String, String> oldMeta = readSourceHashesFile(metaFile);
			Map<String, String> newMeta = new LinkedHashMap<>();
			for (String key : kept.keySet()) {
				if (oldMeta.containsKey(key)) {
					newMeta.put(key, oldMeta.get(key));
				}
			}
			try {
				if (newMeta.isEmpty()) {
					Files.deleteIfExists(metaFile);
				} else if (!newMeta.equals(oldMeta)) {
					writeAtomically(metaFile, newMeta);
				}
			} catch (IOException | RuntimeException ignored) {
				// sidecar 失败不影响主译文清理
			}
		}
		return removed;
	}

	/**
	 * 严格读取已有译文文件（不存在返回空映射；损坏/非对象抛异常，由调用方决定备份重建）。
	 */
	public static Map<String, String> readExisting(Path file) throws IOException {
		if (file == null || !Files.isRegularFile(file)) {
			return new LinkedHashMap<>();
		}
		return readStrict(file);
	}

	private static Map<String, String> readStrict(Path file) throws IOException {
		byte[] bytes = Files.readAllBytes(file);
		String text = new String(bytes, StandardCharsets.UTF_8);
		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}
		if (text.trim().isEmpty()) {
			return new LinkedHashMap<>(); // 空文件视为没有旧译文（不当作损坏）
		}
		JsonElement root;
		try {
			root = JsonParser.parseString(text);
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("旧 zh_cn.ai.json 不是合法 JSON: " + e.getMessage(), e);
		}
		if (root == null || !root.isJsonObject()) {
			throw new IllegalArgumentException("旧 zh_cn.ai.json 顶层不是 JSON 对象");
		}
		Map<String, String> map = new LinkedHashMap<>();
		JsonObject obj = root.getAsJsonObject();
		for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
			JsonElement v = e.getValue();
			if (v != null && v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
				map.put(e.getKey(), v.getAsString());
			}
		}
		return map;
	}

	private static void backupCorrupt(Path file) throws IOException {
		Path bak = file.resolveSibling(CORRUPT_BACKUP_FILE);
		Files.copy(file, bak, StandardCopyOption.REPLACE_EXISTING);
	}

	private static void writeAtomically(Path file, Map<String, String> merged) throws IOException {
		Path dir = file.getParent();
		if (dir != null) {
			Files.createDirectories(dir);
		}
		JsonObject obj = new JsonObject();
		for (Map.Entry<String, String> e : merged.entrySet()) {
			obj.addProperty(e.getKey(), e.getValue());
		}
		byte[] bytes = (GSON.toJson(obj) + "\n").getBytes(StandardCharsets.UTF_8);
		Path tmp = file.resolveSibling(file.getFileName() + "." + UUID.randomUUID() + ".tmp");
		Files.write(tmp, bytes);
		try {
			Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
	}
}
