package com.aimodlocalizer.gui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 忽略列表：临时忽略（仅内存，会话内）+ 永久忽略（持久化到 {@code config/ai_mod_localizer/ignored_mods.json}）。
 *
 * <p>不依赖 Minecraft，可单测。线程安全：两个集合都用并发集合，save 时取快照。</p>
 */
public final class IgnoreStore {

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final Type STRING_LIST = new TypeToken<List<String>>() {
	}.getType();

	private final Set<String> temporary = ConcurrentHashMap.newKeySet();
	private final Set<String> permanent = ConcurrentHashMap.newKeySet();
	private final Path permanentFile;

	/**
	 * @param permanentFile 永久忽略的落盘文件；{@code null} 表示纯内存（不落盘，测试用）
	 */
	public IgnoreStore(Path permanentFile) {
		this.permanentFile = permanentFile;
		load();
	}

	/** 从指定文件加载（文件不存在则视为空）。 */
	public static IgnoreStore load(Path file) {
		return new IgnoreStore(file);
	}

	/** 纯内存实例（不落盘，测试用）。 */
	public static IgnoreStore inMemory() {
		return new IgnoreStore(null);
	}

	/** 临时忽略（会话内，不落盘）。 */
	public void temporaryIgnore(Set<String> modIds) {
		if (modIds != null) {
			temporary.addAll(modIds);
		}
	}

	public void temporaryIgnore(String modId) {
		temporary.add(modId);
	}

	/** 永久忽略（落盘）。 */
	public void permanentIgnore(Set<String> modIds) {
		if (modIds == null || modIds.isEmpty()) {
			return;
		}
		permanent.addAll(modIds);
		save();
	}

	public void permanentIgnore(String modId) {
		permanent.add(modId);
		save();
	}

	/** 是否被忽略（临时或永久）。 */
	public boolean isIgnored(String modId) {
		return temporary.contains(modId) || permanent.contains(modId);
	}

	/** 取消忽略（临时与永久都移除）。 */
	public void unignore(String modId) {
		temporary.remove(modId);
		permanent.remove(modId);
		save();
	}

	public Set<String> temporaryIgnored() {
		return Set.copyOf(temporary);
	}

	public Set<String> permanentIgnored() {
		return Set.copyOf(permanent);
	}

	// ------------------------------------------------------------------
	// 落盘
	// ------------------------------------------------------------------

	private void load() {
		if (permanentFile == null || !Files.isRegularFile(permanentFile)) {
			return;
		}
		try {
			String text = new String(Files.readAllBytes(permanentFile), StandardCharsets.UTF_8);
			List<String> list = GSON.fromJson(text, STRING_LIST);
			if (list != null) {
				permanent.addAll(list);
			}
		} catch (RuntimeException | IOException ignored) {
			// 坏文件按空处理
		}
	}

	private void save() {
		if (permanentFile == null) {
			return;
		}
		try {
			Path parent = permanentFile.toAbsolutePath().getParent();
			if (parent != null) {
				Files.createDirectories(parent);
			}
			Files.write(permanentFile, GSON.toJson(new ArrayList<>(permanent)).getBytes(StandardCharsets.UTF_8));
		} catch (IOException ignored) {
			// 写失败不影响会话内行为
		}
	}
}
