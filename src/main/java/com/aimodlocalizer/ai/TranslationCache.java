package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AI 翻译缓存（纯 Java，可单测，可 JSON 序列化落盘）。
 *
 * <h2>缓存键维度</h2>
 * {@code modId + namespace + key + sourceHash(英文值) + targetLang + model + promptVersion}。
 * 任一维度变化即视为不同条目：</p>
 * <ul>
 *   <li><b>跳过已翻译</b>：{@link #get} 命中（源值 hash 一致）→ 直接返回译文，不再调 AI；</li>
 *   <li><b>英文源变化时重译</b>：{@code sourceHash} 不一致 → 视为 miss，返回 empty 并允许重新翻译；</li>
 *   <li><b>模型变化策略</b>：{@code model} 是键维度之一，不同模型各自独立缓存槽，互不污染；</li>
 *   <li><b>保护手工编辑</b>：{@code manualLocked} 的条目永远优先返回手工译文（即使源值已变化），
 *       且 {@link #put} 不会覆盖手工条目。</li>
 * </ul>
 *
 * <h2>落盘</h2>
 * 序列化为 JSON 数组（不含 API key；本缓存只存译文，不存任何凭据）。可 {@link #save(Path)} /
 * {@link #load(Path)}，默认可用内存实现 + 手动 load/save。
 */
public final class TranslationCache {

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

	/** 单条缓存记录。 */
	public record CacheEntry(
			String modId,
			String namespace,
			String key,
			String sourceValue,
			String targetLang,
			String model,
			String promptVersion,
			String translatedValue,
			boolean manualLocked,
			long updatedAtMillis) {
	}

	private final LinkedHashMap<String, CacheEntry> entries = new LinkedHashMap<>();

	/** 计算英文值的稳定 hash（SHA-256 前 16 个十六进制字符）。 */
	public static String sourceHash(String value) {
		if (value == null) {
			return "0000000000000000";
		}
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder sb = new StringBuilder(16);
			for (int i = 0; i < 8 && i < bytes.length; i++) {
				sb.append(String.format("%02x", bytes[i]));
			}
			return sb.toString();
		} catch (NoSuchAlgorithmException e) {
			// JDK 必含 SHA-256，理论不可达
			return Integer.toHexString(value.hashCode());
		}
	}

	/**
	 * 查询缓存。
	 *
	 * @return 命中时返回译文；未命中 / 源值变化返回 {@link Optional#empty()}。手工锁定条目无论源值如何都返回手工译文。
	 */
	public synchronized Optional<String> get(String modId, String namespace, String key, String sourceValue,
			String targetLang, String model, String promptVersion) {
		CacheEntry entry = entries.get(composite(modId, namespace, key, targetLang, model, promptVersion));
		if (entry == null) {
			return Optional.empty();
		}
		if (entry.manualLocked()) {
			return Optional.of(entry.translatedValue());
		}
		if (sourceHash(entry.sourceValue()).equals(sourceHash(sourceValue))) {
			return Optional.of(entry.translatedValue());
		}
		return Optional.empty(); // 源变化 → 需重译
	}

	/**
	 * 写入（或覆盖）一条 AI 译文。若该槽位已被手工锁定则忽略本次写入（保护手工编辑）。
	 *
	 * <p>线程安全：{@code entries} 是 {@link LinkedHashMap}，批次并发翻译时多个线程会同时 {@code put}，
	 * 因此所有读写入口均加 {@code synchronized}（方法级锁，粒度足够小，不构成瓶颈）。</p>
	 */
	public synchronized void put(String modId, String namespace, String key, String sourceValue,
			String targetLang, String model, String promptVersion, String translatedValue) {
		String composite = composite(modId, namespace, key, targetLang, model, promptVersion);
		CacheEntry existing = entries.get(composite);
		if (existing != null && existing.manualLocked()) {
			return;
		}
		entries.put(composite, new CacheEntry(modId, namespace, key, sourceValue,
				targetLang, model, promptVersion, translatedValue, false, System.currentTimeMillis()));
	}

	/**
	 * 标记一条为“用户手工编辑”，并写入手工译文。此后 AI 翻译（{@link #put}）与源值变化都不会覆盖它。
	 */
	public synchronized void markManualLocked(String modId, String namespace, String key, String sourceValue,
			String targetLang, String model, String promptVersion, String translatedValue) {
		String composite = composite(modId, namespace, key, targetLang, model, promptVersion);
		entries.put(composite, new CacheEntry(modId, namespace, key, sourceValue,
				targetLang, model, promptVersion, translatedValue, true, System.currentTimeMillis()));
	}

	/** 该槽位是否已被手工锁定。 */
	public synchronized boolean isManualLocked(String modId, String namespace, String key,
			String targetLang, String model, String promptVersion) {
		CacheEntry entry = entries.get(composite(modId, namespace, key, targetLang, model, promptVersion));
		return entry != null && entry.manualLocked();
	}

	/** 缓存条目数量。 */
	public synchronized int size() {
		return entries.size();
	}

	/** 清空缓存。 */
	public synchronized void clear() {
		entries.clear();
	}

	// ------------------------------------------------------------------
	// 序列化 / 落盘
	// ------------------------------------------------------------------

	/** 序列化为 JSON 数组文本（不含 API key，可安全落盘）。 */
	public synchronized String toJson() {
		return GSON.toJson(new ArrayList<>(entries.values()));
	}

	/** 从 JSON 数组文本反序列化（非法/空输入返回空缓存）。 */
	public static TranslationCache fromJson(String json) {
		TranslationCache cache = new TranslationCache();
		if (json == null || json.isBlank()) {
			return cache;
		}
		try {
			List<CacheEntry> list = GSON.fromJson(json, new TypeToken<List<CacheEntry>>() {
			}.getType());
			if (list != null) {
				for (CacheEntry entry : list) {
					if (entry != null && entry.modId() != null && entry.namespace() != null && entry.key() != null) {
						cache.entries.put(composite(entry.modId(), entry.namespace(), entry.key(),
								entry.targetLang(), entry.model(), entry.promptVersion()), entry);
					}
				}
			}
		} catch (RuntimeException ignored) {
			// 坏文件按空缓存处理，不抛异常
			return new TranslationCache();
		}
		return cache;
	}

	/** 把缓存 JSON 写到指定文件（UTF-8，无 BOM）。 */
	public void save(Path path) throws IOException {
		if (path == null) {
			throw new IllegalArgumentException("path 不能为 null");
		}
		Path parent = path.toAbsolutePath().getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		Files.write(path, toJson().getBytes(StandardCharsets.UTF_8));
	}

	/** 从指定文件读取缓存；文件不存在返回空缓存。 */
	public static TranslationCache load(Path path) throws IOException {
		if (path == null || !Files.isRegularFile(path)) {
			return new TranslationCache();
		}
		String text = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
		return fromJson(text);
	}

	// ------------------------------------------------------------------
	// 内部
	// ------------------------------------------------------------------

	private static String composite(String modId, String namespace, String key,
			String targetLang, String model, String promptVersion) {
		return safe(modId) + "\u0000" + safe(namespace) + "\u0000" + safe(key) + "\u0000"
				+ safe(targetLang) + "\u0000" + safe(model) + "\u0000" + safe(promptVersion);
	}

	private static String safe(String s) {
		return s == null ? "" : s;
	}
}
