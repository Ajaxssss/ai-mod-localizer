package com.aimodlocalizer.pack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 资源包生成器（纯 Java 内核，不依赖 Minecraft / Fabric，可直接单测）。
 *
 * <p>把各命名空间的翻译输入合并生成一个目录型资源包 {@code <resourcePacksDir>/AI_Mod_Localizer/}：</p>
 * <pre>
 * AI_Mod_Localizer/
 * ├─ pack.mcmeta
 * └─ assets/&lt;namespace&gt;/lang/zh_cn.json
 * </pre>
 *
 * <h2>合并优先级（每个 namespace 独立，键按字典序写入）</h2>
 * <ol>
 *   <li><b>新 human</b>（本次输入的人工译文 zh_cn.json）——最高，可更新旧值；</li>
 *   <li><b>旧包已有条目</b>（上一次发布的 {@code assets/<ns>/lang/zh_cn.json}）——机器/AI 译文不得覆盖已有内容；</li>
 *   <li><b>新 generated</b>（本次输入的机器/AI 译文 zh_cn.ai.json）——最低，只补充新键；</li>
 *   <li>本次输入声明的 namespace 以输入为权威（旧包该 ns 的旧 generated 键不再保留，便于删除键清理）；本次未声明的 namespace 旧包原样保留；</li>
 *   <li>合并后没有任何键的 namespace 跳过不写。</li>
 * </ol>
 *
 * <h2>发布流程（失败绝不损坏旧包）</h2>
 * <ol>
 *   <li>校验请求（路径关系、输入非 null、namespace 合法）；暂存父目录必须在 resourcepacks 目录<b>之外</b>；</li>
 *   <li>在暂存父目录下创建 {@code .aiml-staging-<uuid>}，写入 pack.mcmeta 与各 zh_cn.json（UTF-8，无 BOM）；</li>
 *   <li>回读校验：pack.mcmeta 可解析且含当前格式所需字段；每个 zh_cn.json 是对象、值全为字符串且与预期一致；</li>
 *   <li>旧包存在则先移动到暂存父目录下的 {@code .aiml-backup-<uuid>}，再把暂存目录移动到正式位置；成功则删除备份；
 *       移动失败则把备份移回原位并清理暂存目录（回滚），保证旧包原样可用；</li>
 *   <li>任何失败（含 IO 异常、请求非法、校验失败）都返回 {@code success=false} + issues，不向调用方抛出；
 *       可重复调用（幂等更新）。</li>
 * </ol>
 *
 * <p>只读原始 Mod JAR；只写 {@code resourcePacksDir} 下的 {@code AI_Mod_Localizer} 目录与暂存父目录下的临时目录/备份。
 * 本类不打印日志，日志由 client 侧调用方输出。</p>
 */
public final class ResourcePackGenerator {

	/** 生成的资源包目录名（同时也是包 id 后缀）。 */
	public static final String PACK_FOLDER_NAME = "AI_Mod_Localizer";
	/** Minecraft 选项/资源包仓库中的包 id：{@code file/} + 文件夹名（区分大小写）。 */
	public static final String PACK_ID = "file/" + PACK_FOLDER_NAME;
	/** 暂存目录前缀（位于暂存父目录下，绝不能放进 resourcepacks 里）。 */
	public static final String STAGING_PREFIX = ".aiml-staging-";
	/** 备份目录前缀（位于暂存父目录下）。 */
	public static final String BACKUP_PREFIX = ".aiml-backup-";

	private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	/**
	 * 文件操作 seam（包级可见）：把「目录移动」与「递归删除」抽出来，便于单测注入故障验证原子替换/回滚路径。
	 * 默认实现 {@link #system()} 走 {@code Files}（同卷优先 ATOMIC_MOVE，不支持时退回普通 move）。
	 */
	interface PackFileOps {
		void move(Path source, Path target) throws IOException;

		void deleteRecursively(Path root) throws IOException;

		static PackFileOps system() {
			return SystemOps.INSTANCE;
		}

		final class SystemOps implements PackFileOps {
			static final SystemOps INSTANCE = new SystemOps();

			private SystemOps() {
			}

			@Override
			public void move(Path source, Path target) throws IOException {
				moveWithAtomicFallback(source, target);
			}

			@Override
			public void deleteRecursively(Path root) throws IOException {
				deleteRecursivelyWalk(root);
			}
		}
	}

	private final PackFileOps ops;

	/** 无状态生成器（使用系统默认文件操作）；每次 {@link #publish(PublishRequest)} 调用独立完成合并、暂存、校验与替换。 */
	public ResourcePackGenerator() {
		this(PackFileOps.system());
	}

	/** 供单测注入故障的构造器（包级可见）。 */
	ResourcePackGenerator(PackFileOps ops) {
		this.ops = Objects.requireNonNull(ops, "ops");
	}

	/**
	 * 发布请求。字段刻意不做构造期校验（允许 null / 非法值传入），由 {@link #publish(PublishRequest)} 统一校验并返回失败结果。
	 *
	 * @param resourcePacksDir 游戏的 {@code resourcepacks} 目录
	 * @param stagingParentDir 暂存/备份目录的父目录（必须在 {@code resourcePacksDir} 之外，如 gameDir）
	 * @param format           目标资源包格式
	 * @param description      pack.mcmeta 的 description（null 视为空串）
	 * @param inputs           各命名空间翻译输入（不得为 null，元素不得为 null）
	 */
	public record PublishRequest(
			Path resourcePacksDir,
			Path stagingParentDir,
			PackFormatSpec format,
			String description,
			List<NamespaceTranslations> inputs,
			Set<String> keepPreviousNamespaces) {

		/** 兼容旧调用：不指定坏输入保护集合。 */
		public PublishRequest(Path resourcePacksDir, Path stagingParentDir, PackFormatSpec format,
				String description, List<NamespaceTranslations> inputs) {
			this(resourcePacksDir, stagingParentDir, format, description, inputs, Set.of());
		}

		public PublishRequest {
			keepPreviousNamespaces = keepPreviousNamespaces == null ? Set.of() : Set.copyOf(keepPreviousNamespaces);
		}
	}

	/**
	 * 发布结果。
	 *
	 * @param success         是否成功
	 * @param packDir         成功时为 {@code <resourcePacksDir>/AI_Mod_Localizer}；失败时为 null
	 * @param namespaceCount  实际写入包中的命名空间数量（非空 namespace 数）
	 * @param totalKeys       实际写入包中的键总数
	 * @param keptFromPrevious 最终条目中来自旧包（未被本次 human 覆盖）的键数
	 * @param fromHuman       最终条目中值来自本次 human 输入的键数（含覆盖旧值与 generated）
	 * @param fromGenerated   最终条目中值来自本次 generated 输入的键数（仅新增键）
	 * @param issues          非致命问题或失败原因（人类可读）
	 */
	public record PublishResult(
			boolean success,
			Path packDir,
			int namespaceCount,
			int totalKeys,
			int keptFromPrevious,
			int fromHuman,
			int fromGenerated,
			List<String> issues) {
		public PublishResult {
			issues = issues == null ? List.of() : List.copyOf(issues);
		}
	}

	/**
	 * 发布（或更新）资源包。所有失败路径都返回 {@code success=false} 的结果，不抛出到调用方。
	 */
	public PublishResult publish(PublishRequest request) {
		List<String> issues = new ArrayList<>();
		Path stagingDir = null;
		Path backupDir = null;
		Path oldPackDir = null;
		boolean oldMovedToBackup = false;
		boolean newPackInPlace = false;

		try {
			// ---------- 1. 请求校验 ----------
			if (request == null) {
				issues.add("publish 请求为 null");
				return fail(issues);
			}
			Path resourcePacksDir = request.resourcePacksDir();
			Path stagingParentDir = request.stagingParentDir();
			PackFormatSpec format = request.format();
			List<NamespaceTranslations> inputs = request.inputs();
			if (resourcePacksDir == null) {
				issues.add("resourcePacksDir 不能为空");
				return fail(issues);
			}
			if (stagingParentDir == null) {
				issues.add("stagingParentDir 不能为空");
				return fail(issues);
			}
			if (format == null) {
				issues.add("format 不能为空");
				return fail(issues);
			}
			if (inputs == null) {
				issues.add("inputs 不能为空（可以使用空列表）");
				return fail(issues);
			}

			Path packsAbs = resourcePacksDir.toAbsolutePath().normalize();
			Path stagingParentAbs = stagingParentDir.toAbsolutePath().normalize();
			if (stagingParentAbs.startsWith(packsAbs)) {
				issues.add("暂存父目录必须位于 resourcepacks 目录之外，拒绝使用: " + stagingParentAbs);
				return fail(issues);
			}
			for (int i = 0; i < inputs.size(); i++) {
				NamespaceTranslations input = inputs.get(i);
				if (input == null) {
					issues.add("inputs[" + i + "] 为 null");
					return fail(issues);
				}
				if (!NamespaceTranslations.isValidNamespace(input.namespace())) {
					issues.add("inputs[" + i + "] 的 namespace 非法: " + input.namespace());
					return fail(issues);
				}
			}

			// ---------- 2. 准备目录（暂存父目录若为普通文件会在此抛 IOException → 失败且不触碰任何旧包） ----------
			Files.createDirectories(stagingParentDir);
			if (!Files.isDirectory(stagingParentDir)) {
				issues.add("暂存父目录不是目录: " + stagingParentDir);
				return fail(issues);
			}
			Files.createDirectories(resourcePacksDir);
			if (!Files.isDirectory(resourcePacksDir)) {
				issues.add("resourcePacksDir 不是目录: " + resourcePacksDir);
				return fail(issues);
			}

			oldPackDir = resourcePacksDir.resolve(PACK_FOLDER_NAME);

			// ---------- 3. 读取旧包（不存在 / 坏文件按空处理，记录 issue）与合并 ----------
			Map<String, Map<String, String>> previous = readPreviousPack(oldPackDir, issues);

			TreeMap<String, Map<String, String>> humanByNs = new TreeMap<>();
			TreeMap<String, Map<String, String>> generatedByNs = new TreeMap<>();
			for (NamespaceTranslations input : inputs) {
				if (!input.human().isEmpty()) {
					humanByNs.computeIfAbsent(input.namespace(), k -> new LinkedHashMap<>()).putAll(input.human());
				}
				if (!input.generated().isEmpty()) {
					generatedByNs.computeIfAbsent(input.namespace(), k -> new LinkedHashMap<>()).putAll(input.generated());
				}
			}

			// Phase 5「输入即权威」口径：
			//  - 本次输入声明的 namespace（declared，含空 map）→ 最终 = generated ∪ human（human 覆盖 generated），
			//    【忽略旧包 prev】；合并后为空则不写该 ns 文件（从而清掉旧包里该 ns 的失效机译）；
			//  - 坏输入保护：keepPreviousNamespaces 中的 ns 保留旧包 prev（并叠加新 human/generated），防止坏文件清空整 ns 译文；
			//  - 本次未声明、仅旧包存在的 namespace → 原样保留 prev（不删除未涉及的 namespace）。
			TreeSet<String> declared = new TreeSet<>();
			for (NamespaceTranslations input : inputs) {
				declared.add(input.namespace());
			}
			TreeSet<String> allNamespaces = new TreeSet<>();
			allNamespaces.addAll(previous.keySet());
			allNamespaces.addAll(declared);

			TreeMap<String, TreeMap<String, String>> mergedByNs = new TreeMap<>();
			int namespaceCount = 0;
			int totalKeys = 0;
			int keptFromPrevious = 0;
			int fromHuman = 0;
			int fromGenerated = 0;

			for (String namespace : allNamespaces) {
				Map<String, String> prev = previous.getOrDefault(namespace, Map.of());
				Map<String, String> human = humanByNs.getOrDefault(namespace, Map.of());
				Map<String, String> generated = generatedByNs.getOrDefault(namespace, Map.of());
				boolean declaredHere = declared.contains(namespace);
				boolean keepPrev = request.keepPreviousNamespaces().contains(namespace);

				TreeMap<String, String> merged = new TreeMap<>();
				if (declaredHere) {
					if (keepPrev) {
						merged.putAll(prev);
					}
					merged.putAll(generated);
					merged.putAll(human);
				} else {
					merged.putAll(prev); // 仅旧包存在的 namespace：原样保留
				}
				if (merged.isEmpty()) {
					continue; // 空 namespace 跳过（declared 空且无旧值 → 不写文件，即清掉旧包该 ns）
				}
				mergedByNs.put(namespace, merged);
				namespaceCount++;
				totalKeys += merged.size();
				for (String key : merged.keySet()) {
					if (human.containsKey(key)) {
						fromHuman++;
					} else if (declaredHere && !keepPrev && generated.containsKey(key)) {
						fromGenerated++;
					} else if (declaredHere && keepPrev && generated.containsKey(key) && !prev.containsKey(key)) {
						fromGenerated++;
					} else if (prev.containsKey(key)) {
						keptFromPrevious++;
					} else {
						fromGenerated++;
					}
				}
			}

			// ---------- 4. 写入暂存目录 ----------
			stagingDir = Files.createTempDirectory(stagingParentDir, STAGING_PREFIX);

			String description = request.description() == null ? "" : request.description();
			String mcmeta = PackMetadataWriter.toJson(format, description);
			Files.write(stagingDir.resolve("pack.mcmeta"), mcmeta.getBytes(StandardCharsets.UTF_8));

			for (Map.Entry<String, TreeMap<String, String>> entry : mergedByNs.entrySet()) {
				String namespace = entry.getKey();
				Path langFile = stagingDir.resolve("assets").resolve(namespace).resolve("lang").resolve("zh_cn.json");
				Files.createDirectories(langFile.getParent());
				JsonObject object = new JsonObject();
				for (Map.Entry<String, String> kv : entry.getValue().entrySet()) {
					object.addProperty(kv.getKey(), kv.getValue());
				}
				Files.write(langFile, (PRETTY_GSON.toJson(object) + "\n").getBytes(StandardCharsets.UTF_8));
			}

			// ---------- 5. 回读校验暂存产物 ----------
			validateStaged(stagingDir, format, mergedByNs);

			// ---------- 6. 原子替换（旧包 → 备份；暂存 → 正式；失败回滚） ----------
			if (Files.exists(oldPackDir)) {
				backupDir = stagingParentDir.resolve(BACKUP_PREFIX + UUID.randomUUID());
				ops.move(oldPackDir, backupDir);
				oldMovedToBackup = true;
			}
			ops.move(stagingDir, oldPackDir);
			newPackInPlace = true;
			stagingDir = null; // 已被移走

			if (oldMovedToBackup && backupDir != null) {
				try {
					ops.deleteRecursively(backupDir);
					backupDir = null;
					oldMovedToBackup = false;
				} catch (Exception e) {
					// 新包已生效，备份清理失败只记 issue，不影响发布成功
					issues.add("旧包备份清理失败（新包已生效，可手动删除备份）: " + backupDir + " (" + describe(e) + ")");
				}
			}

			return new PublishResult(true, oldPackDir, namespaceCount, totalKeys, keptFromPrevious, fromHuman, fromGenerated, issues);
		} catch (Exception e) {
			issues.add("发布资源包失败: " + describe(e));

			// 回滚：只有旧包已移走而新包尚未就位时才需要恢复
			if (!newPackInPlace && oldMovedToBackup && backupDir != null && oldPackDir != null) {
				try {
					if (Files.exists(oldPackDir)) {
						ops.deleteRecursively(oldPackDir); // 清理可能残留的半成品新包
					}
					ops.move(backupDir, oldPackDir);
					backupDir = null;
					oldMovedToBackup = false;
					issues.add("回滚成功：旧资源包已恢复原样");
				} catch (Exception rollbackError) {
					issues.add("回滚失败，旧包备份仍保留在: " + backupDir + " (" + describe(rollbackError) + ")");
				}
			}
			return fail(issues);
		} finally {
			if (stagingDir != null) {
				deleteQuietly(stagingDir);
			}
			// 成功路径上若备份仍在（清理失败）留待人工处理；失败路径上若回滚失败，备份必须保留用于恢复。
			if (newPackInPlace && backupDir != null) {
				deleteQuietly(backupDir);
			}
		}
	}

	private static PublishResult fail(List<String> issues) {
		return new PublishResult(false, null, 0, 0, 0, 0, 0, issues);
	}

	// ------------------------------------------------------------------
	// 旧包读取
	// ------------------------------------------------------------------

	/**
	 * 读取旧包中所有 {@code assets/<ns>/lang/zh_cn.json}（按 namespace 升序）。
	 * 旧包不存在 / 没有 assets → 空；坏文件按空处理并记录 issue。
	 */
	private static Map<String, Map<String, String>> readPreviousPack(Path oldPackDir, List<String> issues) {
		TreeMap<String, Map<String, String>> result = new TreeMap<>();
		if (oldPackDir == null) {
			return result;
		}
		try {
			if (!Files.isDirectory(oldPackDir)) {
				return result;
			}
		} catch (Exception e) {
			issues.add("无法检查旧包目录，按空处理: " + describe(e));
			return result;
		}
		Path assetsDir = oldPackDir.resolve("assets");
		boolean hasAssets;
		try {
			hasAssets = Files.isDirectory(assetsDir);
		} catch (Exception e) {
			issues.add("无法访问旧包 assets 目录，按空处理: " + describe(e));
			return result;
		}
		if (!hasAssets) {
			return result;
		}

		TreeSet<String> namespaceNames = new TreeSet<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(assetsDir)) {
			for (Path child : stream) {
				try {
					if (Files.isDirectory(child) && child.getFileName() != null) {
						namespaceNames.add(child.getFileName().toString());
					}
				} catch (Exception e) {
					issues.add("读取旧包 assets 子项失败: " + describe(e));
				}
			}
		} catch (Exception e) {
			issues.add("无法列出旧包 assets 目录，按空处理: " + describe(e));
			return result;
		}

		for (String namespace : namespaceNames) {
			String relPath = "assets/" + namespace + "/lang/zh_cn.json";
			if (!NamespaceTranslations.isValidNamespace(namespace)) {
				issues.add("旧包中存在非法 namespace 目录，已忽略: " + namespace);
				continue;
			}
			try {
				Path langFile = assetsDir.resolve(namespace).resolve("lang").resolve("zh_cn.json");
				if (!Files.isRegularFile(langFile)) {
					continue;
				}
				Map<String, String> entries = readPreviousLangFile(langFile, relPath, issues);
				if (!entries.isEmpty()) {
					result.put(namespace, entries);
				}
			} catch (Exception e) {
				issues.add("读取旧包语言文件失败，按空处理: " + relPath + " (" + describe(e) + ")");
			}
		}
		return result;
	}

	private static Map<String, String> readPreviousLangFile(Path file, String relPath, List<String> issues) {
		String text;
		try {
			text = decodeUtf8Strict(Files.readAllBytes(file));
		} catch (CharacterCodingException e) {
			issues.add("旧包语言文件不是合法的 UTF-8，按空处理: " + relPath + " (" + describe(e) + ")");
			return Map.of();
		} catch (Exception e) {
			issues.add("读取旧包语言文件失败，按空处理: " + relPath + " (" + describe(e) + ")");
			return Map.of();
		}
		if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}
		if (text.trim().isEmpty()) {
			issues.add("旧包语言文件为空，按空处理: " + relPath);
			return Map.of();
		}
		JsonElement root;
		try {
			root = JsonParser.parseString(text);
		} catch (RuntimeException e) {
			issues.add("旧包语言文件 JSON 解析失败，按空处理: " + relPath + " (" + describe(e) + ")");
			return Map.of();
		}
		if (root == null || !root.isJsonObject()) {
			issues.add("旧包语言文件顶层不是 JSON 对象，按空处理: " + relPath);
			return Map.of();
		}
		Map<String, String> entries = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
			JsonElement value = entry.getValue();
			if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
				entries.put(entry.getKey(), value.getAsString());
			} else {
				issues.add("旧包语言文件含非字符串值，已忽略: " + relPath + " key=" + entry.getKey());
			}
		}
		return entries;
	}

	// ------------------------------------------------------------------
	// 校验暂存产物
	// ------------------------------------------------------------------

	private static void validateStaged(Path stagingDir, PackFormatSpec format, Map<String, TreeMap<String, String>> expected) throws IOException {
		// 1) pack.mcmeta
		Path mcmetaFile = stagingDir.resolve("pack.mcmeta");
		if (!Files.isRegularFile(mcmetaFile)) {
			throw new IOException("校验失败：暂存目录缺少 pack.mcmeta");
		}
		String mcmetaText;
		try {
			mcmetaText = decodeUtf8Strict(Files.readAllBytes(mcmetaFile));
		} catch (CharacterCodingException e) {
			throw new IOException("校验失败：pack.mcmeta 不是合法 UTF-8", e);
		}
		JsonElement mcmetaRoot;
		try {
			mcmetaRoot = JsonParser.parseString(mcmetaText);
		} catch (RuntimeException e) {
			throw new IOException("校验失败：pack.mcmeta 不是合法 JSON", e);
		}
		if (mcmetaRoot == null || !mcmetaRoot.isJsonObject()) {
			throw new IOException("校验失败：pack.mcmeta 顶层不是 JSON 对象");
		}
		JsonElement packElement = mcmetaRoot.getAsJsonObject().get("pack");
		if (packElement == null || !packElement.isJsonObject()) {
			throw new IOException("校验失败：pack.mcmeta 缺少 pack 对象");
		}
		JsonObject pack = packElement.getAsJsonObject();
		JsonElement desc = pack.get("description");
		if (desc == null || !desc.isJsonPrimitive() || !desc.getAsJsonPrimitive().isString()) {
			throw new IOException("校验失败：pack.mcmeta 缺少字符串类型的 description");
		}
		if (format instanceof PackFormatSpec.Modern) {
			JsonElement min = pack.get("min_format");
			JsonElement max = pack.get("max_format");
			if (min == null || max == null) {
				throw new IOException("校验失败：Modern 格式的 pack.mcmeta 缺少 min_format / max_format");
			}
			if (!min.isJsonArray() || min.getAsJsonArray().size() != 2) {
				throw new IOException("校验失败：pack.mcmeta 的 min_format 应为 [major, minor] 数组");
			}
			if (!isNumber(min.getAsJsonArray().get(0)) || !isNumber(min.getAsJsonArray().get(1))) {
				throw new IOException("校验失败：pack.mcmeta 的 min_format 应为 [major, minor] 数字数组");
			}
			// max_format 两种合法形态：maxMinor == 0 时为整数 maxMajor（maxMajor.*）；maxMinor > 0 时为 [maxMajor, maxMinor]
			boolean maxIsNumber = isNumber(max);
			boolean maxIsArray = max.isJsonArray() && max.getAsJsonArray().size() == 2
					&& isNumber(max.getAsJsonArray().get(0)) && isNumber(max.getAsJsonArray().get(1));
			if (!maxIsNumber && !maxIsArray) {
				throw new IOException("校验失败：pack.mcmeta 的 max_format 应为数字或 [major, minor] 数字数组");
			}
		} else if (format instanceof PackFormatSpec.Legacy) {
			JsonElement pf = pack.get("pack_format");
			JsonElement sf = pack.get("supported_formats");
			if (pf == null || sf == null) {
				throw new IOException("校验失败：Legacy 格式的 pack.mcmeta 缺少 pack_format / supported_formats");
			}
			if (!pf.isJsonPrimitive() || !pf.getAsJsonPrimitive().isNumber()) {
				throw new IOException("校验失败：pack.mcmeta 的 pack_format 应为数字");
			}
			if (!sf.isJsonArray() || sf.getAsJsonArray().size() != 2) {
				throw new IOException("校验失败：pack.mcmeta 的 supported_formats 应为 [min, max] 数组");
			}
		}

		// 2) 每个 zh_cn.json 回读校验
		for (Map.Entry<String, TreeMap<String, String>> entry : expected.entrySet()) {
			String namespace = entry.getKey();
			TreeMap<String, String> expectedEntries = entry.getValue();
			Path langFile = stagingDir.resolve("assets").resolve(namespace).resolve("lang").resolve("zh_cn.json");
			if (!Files.isRegularFile(langFile)) {
				throw new IOException("校验失败：缺少语言文件 assets/" + namespace + "/lang/zh_cn.json");
			}
			String text;
			try {
				text = decodeUtf8Strict(Files.readAllBytes(langFile));
			} catch (CharacterCodingException e) {
				throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 不是合法 UTF-8", e);
			}
			JsonElement root;
			try {
				root = JsonParser.parseString(text);
			} catch (RuntimeException e) {
				throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 不是合法 JSON", e);
			}
			if (root == null || !root.isJsonObject()) {
				throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 顶层不是 JSON 对象");
			}
			JsonObject object = root.getAsJsonObject();
			if (object.size() != expectedEntries.size()) {
				throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 键数量不符（期望 "
						+ expectedEntries.size() + "，实际 " + object.size() + "）");
			}
			for (Map.Entry<String, JsonElement> kv : object.entrySet()) {
				JsonElement value = kv.getValue();
				if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
					throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 存在非字符串值: key=" + kv.getKey());
				}
				String expectedValue = expectedEntries.get(kv.getKey());
				if (expectedValue == null || !expectedValue.equals(value.getAsString())) {
					throw new IOException("校验失败：assets/" + namespace + "/lang/zh_cn.json 的键值不一致: key=" + kv.getKey());
				}
			}
		}
	}

	// ------------------------------------------------------------------
	// 文件系统辅助
	// ------------------------------------------------------------------

	private static void moveWithAtomicFallback(Path source, Path target) throws IOException {
		try {
			Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(source, target);
		}
	}

	private static void deleteRecursivelyWalk(Path root) throws IOException {
		if (root == null || !Files.exists(root)) {
			return;
		}
		List<Path> paths;
		try (Stream<Path> walk = Files.walk(root)) {
			paths = walk.sorted(Comparator.reverseOrder()).toList();
		}
		for (Path path : paths) {
			Files.delete(path);
		}
	}

	private void deleteQuietly(Path root) {
		try {
			ops.deleteRecursively(root);
		} catch (Exception ignored) {
			// 清理失败不影响主流程结果
		}
	}

	private static boolean isNumber(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
	}

	private static String decodeUtf8Strict(byte[] bytes) throws CharacterCodingException {
		CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT);
		return decoder.decode(ByteBuffer.wrap(bytes)).toString();
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		return text.length() > 300 ? text.substring(0, 300) + "…" : text;
	}
}
