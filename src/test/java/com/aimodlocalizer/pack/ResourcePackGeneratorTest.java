package com.aimodlocalizer.pack;

import com.aimodlocalizer.pack.ResourcePackGenerator.PublishRequest;
import com.aimodlocalizer.pack.ResourcePackGenerator.PublishResult;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link ResourcePackGenerator} 发布/合并/校验/原子替换测试。 */
class ResourcePackGeneratorTest {

	private static final PackFormatSpec.Modern MODERN = new PackFormatSpec.Modern(104, 0, 104, 0);
	private static final String DESC = "AI Mod Localizer 中文翻译资源包";

	private final ResourcePackGenerator generator = new ResourcePackGenerator();

	// ------------------------------------------------------------------
	// 辅助
	// ------------------------------------------------------------------

	private static Map<String, String> map(String... pairs) {
		LinkedHashMap<String, String> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < pairs.length; i += 2) {
			m.put(pairs[i], pairs[i + 1]);
		}
		return m;
	}

	private static NamespaceTranslations ns(String namespace, Map<String, String> human, Map<String, String> generated) {
		return new NamespaceTranslations(namespace, human, generated);
	}

	private static PublishRequest request(Path packsDir, Path stagingParent, PackFormatSpec format, String description, NamespaceTranslations... inputs) {
		return new PublishRequest(packsDir, stagingParent, format, description, List.of(inputs));
	}

	private static PublishRequest request(Path packsDir, Path stagingParent, PackFormatSpec format, NamespaceTranslations... inputs) {
		return request(packsDir, stagingParent, format, DESC, inputs);
	}

	private static JsonObject readJson(Path file) {
		try {
			JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			return parsed.getAsJsonObject();
		} catch (IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** 读取 zh_cn.json 为「按文件出现顺序」的键值映射（预期文件内按键字典序）。 */
	private static Map<String, String> readFlat(Path file) {
		JsonObject object = readJson(file);
		LinkedHashMap<String, String> out = new LinkedHashMap<>();
		for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
			out.put(entry.getKey(), entry.getValue().getAsString());
		}
		return out;
	}

	/** 目录下所有直接子项名称（升序）。 */
	private static List<String> childNames(Path dir) throws IOException {
		if (!Files.isDirectory(dir)) {
			return List.of();
		}
		try (Stream<Path> stream = Files.list(dir)) {
			return stream.map(p -> p.getFileName().toString()).sorted().toList();
		}
	}

	/** 递归计算目录树中每个文件（相对路径 → sha256），用于逐字节对比。 */
	private static Map<String, String> sha256Tree(Path dir) throws IOException {
		TreeMap<String, String> out = new TreeMap<>();
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.filter(Files::isRegularFile).toList()) {
				String rel = dir.relativize(path).toString().replace('\\', '/');
				MessageDigest digest = MessageDigest.getInstance("SHA-256");
				out.put(rel, HexFormat.of().formatHex(digest.digest(Files.readAllBytes(path))));
			}
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new RuntimeException(e);
		}
		return out;
	}

	private static List<String> leftoverTempNames(Path dir) throws IOException {
		try (Stream<Path> stream = Files.list(dir)) {
			return stream.map(p -> p.getFileName().toString()).filter(n -> n.startsWith(".aiml-")).sorted().toList();
		}
	}

	// ------------------------------------------------------------------
	// ① 多 namespace 首次发布
	// ------------------------------------------------------------------

	@Test
	void firstPublishCreatesPackWithMultipleNamespaces(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");

		PublishResult result = generator.publish(request(packs, game, MODERN,
				ns("ns_a", map("greeting", "你好 %s", "menu.title", "菜单 %1$s"), Map.of()),
				ns("ns_b", map("b.key", "乙"), map("b.ai", "AI 乙"))));

		assertTrue(result.success(), () -> result.issues().toString());
		assertEquals(packs.resolve("AI_Mod_Localizer"), result.packDir());
		assertEquals(2, result.namespaceCount());
		assertEquals(4, result.totalKeys());
		assertEquals(3, result.fromHuman());
		assertEquals(1, result.fromGenerated());
		assertEquals(0, result.keptFromPrevious());
		assertTrue(result.issues().isEmpty(), () -> result.issues().toString());

		Path packDir = packs.resolve("AI_Mod_Localizer");
		assertTrue(Files.isRegularFile(packDir.resolve("pack.mcmeta")));
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertEquals(List.of("resourcepacks"), childNames(game));
		assertEquals(List.of("assets", "pack.mcmeta"), childNames(packDir));

		// pack.mcmeta：Modern 104.0
		JsonObject pack = readJson(packDir.resolve("pack.mcmeta")).getAsJsonObject("pack");
		assertEquals(DESC, pack.get("description").getAsString());
		assertEquals(104, pack.getAsJsonArray("min_format").get(0).getAsInt());
		assertEquals(0, pack.getAsJsonArray("min_format").get(1).getAsInt());
		assertEquals(104, pack.get("max_format").getAsInt());
		assertFalse(pack.has("pack_format"));

		// ns_a：内容与输入一致，占位符原样保留，无未提供键；按键字典序写入
		Path fileA = packDir.resolve("assets/ns_a/lang/zh_cn.json");
		Map<String, String> readA = readFlat(fileA);
		assertEquals(map("greeting", "你好 %s", "menu.title", "菜单 %1$s"), readA);
		assertEquals(Set.of("greeting", "menu.title"), readA.keySet());
		assertEquals("你好 %s", readA.get("greeting"));
		assertEquals("菜单 %1$s", readA.get("menu.title"));
		String textA = Files.readString(fileA, StandardCharsets.UTF_8);
		assertTrue(textA.indexOf("\"greeting\"") < textA.indexOf("\"menu.title\""), "键应按字典序写入: " + textA);

		// ns_b：human 与 generated 合并，键排序 b.ai < b.key
		Path fileB = packDir.resolve("assets/ns_b/lang/zh_cn.json");
		assertEquals(map("b.ai", "AI 乙", "b.key", "乙"), readFlat(fileB));

		// 暂存父目录只留下 resourcepacks，无 .aiml-* 残留
		assertTrue(leftoverTempNames(game).isEmpty(), "leftover: " + leftoverTempNames(game));
		assertEquals(List.of("ns_a", "ns_b"), childNames(packDir.resolve("assets")));
	}

	@Test
	void legacyFormatWritesPackFormatAndSupportedFormats(@TempDir Path tmp) {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		PublishResult result = generator.publish(request(packs, game, PackFormatSpec.Legacy.of(34), ns("old_ns", map("k", "值"), Map.of())));
		assertTrue(result.success(), () -> result.issues().toString());
		JsonObject pack = readJson(packs.resolve("AI_Mod_Localizer/pack.mcmeta")).getAsJsonObject("pack");
		assertEquals(34, pack.get("pack_format").getAsInt());
		assertEquals(34, pack.getAsJsonArray("supported_formats").get(0).getAsInt());
		assertEquals(34, pack.getAsJsonArray("supported_formats").get(1).getAsInt());
		assertFalse(pack.has("min_format"));
		assertFalse(pack.has("max_format"));
		assertEquals(DESC, pack.get("description").getAsString());
	}

	// ------------------------------------------------------------------
	// ② 人工译文优先于机器译文
	// ------------------------------------------------------------------

	@Test
	void humanOverridesGenerated(@TempDir Path tmp) {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		PublishResult result = generator.publish(request(packs, game, MODERN,
				ns("mod", map("a", "人工"), map("a", "AI", "b", "生成"))));
		assertTrue(result.success(), () -> result.issues().toString());
		assertEquals(map("a", "人工", "b", "生成"), readFlat(packs.resolve("AI_Mod_Localizer/assets/mod/lang/zh_cn.json")));
		assertEquals(2, result.totalKeys());
		assertEquals(1, result.fromHuman());
		assertEquals(1, result.fromGenerated());
		assertEquals(0, result.keptFromPrevious());
	}

	// ------------------------------------------------------------------
	// ③ 更新保留旧键 + 人工更新旧值 + 旧 namespace 保留
	// ------------------------------------------------------------------

	@Test
	void updatesKeepPreviousEntriesAndHumanCanOverrideOld(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path modmenuFile = packs.resolve("AI_Mod_Localizer/assets/modmenu/lang/zh_cn.json");
		Path otherFile = packs.resolve("AI_Mod_Localizer/assets/other_ns/lang/zh_cn.json");

		// 第 1 次：human a + generated b
		PublishResult r1 = generator.publish(request(packs, game, MODERN, ns("modmenu", map("a", "人工A"), map("b", "AI-B"))));
		assertTrue(r1.success(), () -> r1.issues().toString());
		assertEquals(map("a", "人工A", "b", "AI-B"), readFlat(modmenuFile));
		assertEquals(2, r1.totalKeys());
		assertEquals(1, r1.fromHuman());
		assertEquals(1, r1.fromGenerated());

		// 第 2 次（Phase 5「输入即权威」新契约）：本次声明的 namespace modmenu 只以本次输入为准（human c + generated d），
		// 旧包里该 ns 的旧键 a、b 不再保留（便于删除键后清理失效机译）
		PublishResult r2 = generator.publish(request(packs, game, MODERN, ns("modmenu", map("c", "人工C"), map("d", "AI-D"))));
		assertTrue(r2.success(), () -> r2.issues().toString());
		assertEquals(map("c", "人工C", "d", "AI-D"), readFlat(modmenuFile));
		assertEquals(2, r2.totalKeys());
		assertEquals(0, r2.keptFromPrevious());
		assertEquals(1, r2.fromHuman());
		assertEquals(1, r2.fromGenerated());

		// 第 3 次：human 更新 b=人工B（人工覆盖同键 generated/旧值），新输入 {a, b}
		PublishResult r3 = generator.publish(request(packs, game, MODERN, ns("modmenu", map("a", "新人工A", "b", "人工B"), Map.of())));
		assertTrue(r3.success(), () -> r3.issues().toString());
		assertEquals(map("a", "新人工A", "b", "人工B"), readFlat(modmenuFile));
		assertEquals(2, r3.totalKeys());
		assertEquals(2, r3.fromHuman());
		assertEquals(0, r3.keptFromPrevious());
		assertEquals(0, r3.fromGenerated());

		// 第 4 次：输入只提另一个 namespace other_ns → 本次未声明的 modmenu 旧包全部原样保留
		PublishResult r4 = generator.publish(request(packs, game, MODERN, ns("other_ns", map("x", "X"), Map.of())));
		assertTrue(r4.success(), () -> r4.issues().toString());
		assertEquals(2, r4.namespaceCount());
		assertEquals(3, r4.totalKeys());
		assertEquals(2, r4.keptFromPrevious());
		assertEquals(1, r4.fromHuman());
		assertEquals(map("a", "新人工A", "b", "人工B"), readFlat(modmenuFile), "未声明的 namespace 旧包保留");
		assertEquals(map("x", "X"), readFlat(otherFile));

		// 第 5 次：声明的 modmenu 输入以 generated 为准：旧 generated 键可被新 generated 生效（不再被旧包锁死），人类键不再出现则移除
		PublishResult r5 = generator.publish(request(packs, game, MODERN, ns("modmenu", Map.of(), map("a", "AI覆盖尝试", "e", "AI-E"))));
		assertTrue(r5.success(), () -> r5.issues().toString());
		assertEquals(map("a", "AI覆盖尝试", "e", "AI-E"), readFlat(modmenuFile));
		// other_ns 本轮未声明 → 旧包保留（1 键）；modmenu 本轮声明 → 以新输入为准（2 键）
		assertEquals(2, r5.namespaceCount());
		assertEquals(3, r5.totalKeys());
		assertEquals(2, r5.fromGenerated());
		assertEquals(1, r5.keptFromPrevious());
		assertEquals(map("x", "X"), readFlat(otherFile));
	}

	@Test
	void undeclaredNamespaceFromPreviousIsKeptWhileDeclaredOneIsAuthoritative(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		PublishResult first = generator.publish(request(packs, game, MODERN,
				ns("ns_a", Map.of(), map("a1", "A1", "a2", "A2")),
				ns("ns_b", Map.of(), map("b1", "B1"))));
		assertTrue(first.success(), () -> first.issues().toString());
		assertEquals(3, first.totalKeys());

		// 只声明 ns_a（新 generated 仅 a1 新译文）→ ns_b 原样保留，ns_a 只含新输入（a2 被移除）
		PublishResult second = generator.publish(request(packs, game, MODERN,
				ns("ns_a", Map.of(), map("a1", "A1-new"))));
		assertTrue(second.success(), () -> second.issues().toString());
		assertEquals(2, second.namespaceCount());
		assertEquals(2, second.totalKeys());
		assertEquals(1, second.fromGenerated());
		assertEquals(1, second.keptFromPrevious());
		assertEquals(map("a1", "A1-new"), readFlat(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertEquals(map("b1", "B1"), readFlat(packDir.resolve("assets/ns_b/lang/zh_cn.json")));
	}

	@Test
	void declaredEmptyNamespaceClearsOldEntries(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		PublishResult first = generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "人工A"), map("b", "AI-B"))));
		assertTrue(first.success(), () -> first.issues().toString());
		assertTrue(Files.exists(packDir.resolve("assets/ns_a/lang/zh_cn.json")));

		// 输入声明 ns_a 但为空（英文键全删/译文全清）→ 最终为空 → 不写该 ns 文件（清掉旧包旧键）
		PublishResult second = generator.publish(request(packs, game, MODERN, ns("ns_a", Map.of(), Map.of())));
		assertTrue(second.success(), () -> second.issues().toString());
		assertEquals(0, second.namespaceCount());
		assertEquals(0, second.totalKeys());
		assertFalse(Files.exists(packDir.resolve("assets/ns_a/lang/zh_cn.json")), "声明的空 namespace 应清掉旧包旧译文");
		assertEquals(List.of("pack.mcmeta"), childNames(packDir));
	}

	@Test
	void keepPreviousNamespacesProtectsNamespaceWithBadInput(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		PublishResult first = generator.publish(request(packs, game, MODERN, ns("ns_a", Map.of(), map("a", "A", "b", "B"))));
		assertTrue(first.success(), () -> first.issues().toString());

		// 坏输入保护：ns_a 本次输入只有新键 c，但被列入 keepPrevious → 旧 a、b 保留，再叠加新输入
		PublishRequest req = new PublishRequest(packs, game, MODERN, DESC,
				List.of(ns("ns_a", Map.of(), map("c", "C"))), Set.of("ns_a"));
		PublishResult second = generator.publish(req);
		assertTrue(second.success(), () -> second.issues().toString());
		assertEquals(map("a", "A", "b", "B", "c", "C"), readFlat(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertEquals(2, second.keptFromPrevious());
		assertEquals(1, second.fromGenerated());
	}

	// ------------------------------------------------------------------
	// ④ 失败不损坏旧包
	// ------------------------------------------------------------------

	@Test
	void failuresDoNotDamageOldPack(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		Path zhFile = packDir.resolve("assets/ns_a/lang/zh_cn.json");

		// 先成功发布一个旧包
		assertTrue(generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "甲"), Map.of()))).success());
		Map<String, String> beforeHashes = sha256Tree(packDir);
		byte[] beforeMcmeta = Files.readAllBytes(packDir.resolve("pack.mcmeta"));
		byte[] beforeZh = Files.readAllBytes(zhFile);

		// (a) stagingParentDir 指向普通文件 → 无法创建暂存目录
		Path notADir = tmp.resolve("not-a-directory.txt");
		Files.writeString(notADir, "x", StandardCharsets.UTF_8);
		PublishResult a = generator.publish(request(packs, notADir, MODERN, ns("ns_a", map("a", "新甲"), Map.of())));
		assertFalse(a.success());
		assertEquals(null, a.packDir());
		assertFalse(a.issues().isEmpty());
		assertEquals(beforeHashes, sha256Tree(packDir));
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertTrue(leftoverTempNames(game).isEmpty());
		assertTrue(leftoverTempNames(tmp).isEmpty());

		// (b) stagingParentDir 位于 resourcepacks 之内 → 直接拒绝
		Path inside = packs.resolve("staging-inside");
		PublishResult b = generator.publish(request(packs, inside, MODERN, ns("ns_a", map("a", "新甲"), Map.of())));
		assertFalse(b.success());
		assertTrue(b.issues().stream().anyMatch(s -> s.contains("暂存") && s.contains("resourcepacks")), () -> b.issues().toString());
		assertFalse(Files.exists(inside));
		assertEquals(beforeHashes, sha256Tree(packDir));
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));

		// (c) inputs 列表含 null 元素
		List<NamespaceTranslations> withNull = new ArrayList<>();
		withNull.add(null);
		PublishResult c = generator.publish(new PublishRequest(packs, game, MODERN, DESC, withNull));
		assertFalse(c.success());
		assertEquals(beforeHashes, sha256Tree(packDir));

		// (d) format 为 null
		PublishResult d = generator.publish(request(packs, game, null, ns("ns_a", map("a", "新甲"), Map.of())));
		assertFalse(d.success());
		assertEquals(beforeHashes, sha256Tree(packDir));

		// (e) 其它非法请求
		assertFalse(generator.publish(null).success());
		assertFalse(generator.publish(new PublishRequest(null, game, MODERN, DESC, List.of())).success());
		assertFalse(generator.publish(new PublishRequest(packs, null, MODERN, DESC, List.of())).success());
		assertFalse(generator.publish(new PublishRequest(packs, game, MODERN, DESC, null)).success());
		assertEquals(beforeHashes, sha256Tree(packDir));
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertTrue(leftoverTempNames(game).isEmpty(), "leftover: " + leftoverTempNames(game));
		assertTrue(Files.exists(packDir));
		assertEquals(List.of("assets", "pack.mcmeta"), childNames(packDir));

		// 旧包文件逐字节未变
		assertTrue(java.util.Arrays.equals(beforeMcmeta, Files.readAllBytes(packDir.resolve("pack.mcmeta"))));
		assertTrue(java.util.Arrays.equals(beforeZh, Files.readAllBytes(zhFile)));

		// 失败之后，正常发布仍然可以成功并更新
		PublishResult ok = generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "新甲"), Map.of())));
		assertTrue(ok.success(), () -> ok.issues().toString());
		assertEquals(1, ok.fromHuman());
		assertEquals(0, ok.keptFromPrevious());
		assertEquals(map("a", "新甲"), readFlat(zhFile));
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertTrue(leftoverTempNames(game).isEmpty());
	}

	@Test
	void invalidNamespaceTranslationsAreRejectedByConstructor() {
		// 非法 namespace
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("../evil", map("a", "b"), Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("UPPER", map("a", "b"), Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("", map("a", "b"), Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations(null, map("a", "b"), Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("a..b", map("a", "b"), Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("space name", map("a", "b"), Map.of()));

		// value 为 null
		HashMap<String, String> withNullValue = new HashMap<>();
		withNullValue.put("k", null);
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("ok_ns", withNullValue, Map.of()));
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("ok_ns", Map.of(), withNullValue));
		HashMap<String, String> withNullKey = new HashMap<>();
		withNullKey.put(null, "v");
		assertThrows(IllegalArgumentException.class, () -> new NamespaceTranslations("ok_ns", withNullKey, Map.of()));

		// null 映射视为空
		NamespaceTranslations empty = new NamespaceTranslations("ok_ns", null, null);
		assertTrue(empty.human().isEmpty());
		assertTrue(empty.generated().isEmpty());

		assertTrue(NamespaceTranslations.isValidNamespace("ok.ns-1_x"));
		assertFalse(NamespaceTranslations.isValidNamespace("../evil"));
		assertFalse(NamespaceTranslations.isValidNamespace(null));
	}

	// ------------------------------------------------------------------
	// ⑤ 幂等
	// ------------------------------------------------------------------

	@Test
	void repeatedPublishOfSameInputProducesIdenticalPack(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		// 故意乱序传入
		NamespaceTranslations input = ns("modmenu", map("modmenu.title", "模组【测试】", "modmenu.search", "搜索【测试】"), map("k.ai", "AI 值"));

		PublishResult r1 = generator.publish(request(packs, game, MODERN, input));
		assertTrue(r1.success(), () -> r1.issues().toString());
		Map<String, String> hashes1 = sha256Tree(packDir);
		PublishResult r2 = generator.publish(request(packs, game, MODERN, input));
		assertTrue(r2.success(), () -> r2.issues().toString());
		Map<String, String> hashes2 = sha256Tree(packDir);

		assertEquals(hashes1, hashes2, "同一输入连续发布两次，产物应逐字节一致");
		assertEquals(3, r1.totalKeys());
		assertEquals(3, r2.totalKeys());
		assertEquals(2, r2.fromHuman());
		assertEquals(0, r2.keptFromPrevious(), "Phase 5：声明 namespace 以输入为权威，重复同输入不靠旧包保留");
		assertEquals(1, r2.fromGenerated());
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertEquals(List.of("resourcepacks"), childNames(game));
	}

	// ------------------------------------------------------------------
	// 其它边界
	// ------------------------------------------------------------------

	@Test
	void corruptPreviousPackFileIsTreatedAsEmpty(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path oldAssets = packs.resolve("AI_Mod_Localizer/assets");
		// 旧包：一个正常 ns（应保留）、一个损坏 JSON 的 ns（按空处理 + issue）、一个空对象 ns（无键 → 丢弃）
		Files.createDirectories(oldAssets.resolve("old_ok/lang"));
		Files.writeString(oldAssets.resolve("old_ok/lang/zh_cn.json"), "{\"keep\":\"旧值\"}", StandardCharsets.UTF_8);
		Files.createDirectories(oldAssets.resolve("old_bad/lang"));
		Files.writeString(oldAssets.resolve("old_bad/lang/zh_cn.json"), "{\"x\": \"坏\", ", StandardCharsets.UTF_8);
		Files.createDirectories(oldAssets.resolve("old_empty/lang"));
		Files.writeString(oldAssets.resolve("old_empty/lang/zh_cn.json"), "{}", StandardCharsets.UTF_8);

		PublishResult result = generator.publish(request(packs, game, MODERN, ns("new_ns", map("n", "新"), Map.of())));
		assertTrue(result.success(), () -> result.issues().toString());
		assertTrue(result.issues().stream().anyMatch(s -> s.contains("old_bad") && s.contains("JSON")), () -> result.issues().toString());
		assertEquals(2, result.namespaceCount());
		assertEquals(2, result.totalKeys());
		assertEquals(1, result.fromHuman());
		assertEquals(1, result.keptFromPrevious());

		Path packDir = packs.resolve("AI_Mod_Localizer");
		assertEquals(List.of("new_ns", "old_ok"), childNames(packDir.resolve("assets")));
		assertEquals(map("keep", "旧值"), readFlat(packDir.resolve("assets/old_ok/lang/zh_cn.json")));
		assertEquals(map("n", "新"), readFlat(packDir.resolve("assets/new_ns/lang/zh_cn.json")));
		assertFalse(Files.exists(packDir.resolve("assets/old_bad")));
		assertFalse(Files.exists(packDir.resolve("assets/old_empty")));
		assertEquals(List.of("resourcepacks"), childNames(game));
	}

	@Test
	void emptyInputsAndEmptyNamespacesProducePackWithoutAssets(@TempDir Path tmp) throws IOException {
		Path game1 = tmp.resolve("g1");
		PublishResult r1 = generator.publish(request(game1.resolve("resourcepacks"), game1, MODERN));
		assertTrue(r1.success(), () -> r1.issues().toString());
		assertEquals(0, r1.namespaceCount());
		assertEquals(0, r1.totalKeys());
		assertEquals(List.of("pack.mcmeta"), childNames(r1.packDir()));
		assertTrue(Files.isRegularFile(r1.packDir().resolve("pack.mcmeta")));

		Path game2 = tmp.resolve("g2");
		PublishResult r2 = generator.publish(request(game2.resolve("resourcepacks"), game2, MODERN, ns("empty_ns", Map.of(), Map.of())));
		assertTrue(r2.success(), () -> r2.issues().toString());
		assertEquals(0, r2.namespaceCount());
		assertEquals(0, r2.totalKeys());
		assertEquals(List.of("pack.mcmeta"), childNames(r2.packDir()));
		assertNotNull(r2.packDir());
	}

	@Test
	void modernWithPositiveMaxMinorPublishesAndValidatesArrayMaxFormat(@TempDir Path tmp) {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		PackFormatSpec.Modern spec = new PackFormatSpec.Modern(97, 1, 97, 2);
		PublishResult r = generator.publish(request(packs, game, spec, ns("ns_a", map("a", "甲"), Map.of())));
		assertTrue(r.success(), () -> r.issues().toString());
		JsonObject pack = readJson(packs.resolve("AI_Mod_Localizer/pack.mcmeta")).getAsJsonObject("pack");
		assertEquals(97, pack.getAsJsonArray("min_format").get(0).getAsInt());
		assertEquals(1, pack.getAsJsonArray("min_format").get(1).getAsInt());
		assertTrue(pack.get("max_format").isJsonArray(), "maxMinor>0 时 max_format 应为 [major, minor] 数组");
		assertEquals(97, pack.getAsJsonArray("max_format").get(0).getAsInt());
		assertEquals(2, pack.getAsJsonArray("max_format").get(1).getAsInt());
		assertFalse(pack.has("pack_format"));
		assertEquals(map("a", "甲"), readFlat(packs.resolve("AI_Mod_Localizer/assets/ns_a/lang/zh_cn.json")));
	}

	// ------------------------------------------------------------------
	// 原子替换失败 → 回滚（通过包级 PackFileOps seam 注入故障）
	// ------------------------------------------------------------------

	@Test
	void rollbackWhenReplacingOldPackFailsRestoresOldPackByteForByte(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");

		// 先正常发布出旧包（2 个键）
		PublishResult first = generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "旧值"), map("b", "旧AI"))));
		assertTrue(first.success(), () -> first.issues().toString());
		Map<String, String> beforeHashes = sha256Tree(packDir);
		byte[] beforeMcmeta = Files.readAllBytes(packDir.resolve("pack.mcmeta"));
		byte[] beforeZh = Files.readAllBytes(packDir.resolve("assets/ns_a/lang/zh_cn.json"));

		// 注入故障：仅当「暂存目录 .aiml-staging-* → 正式 AI_Mod_Localizer」这一步 move 时抛 IOException
		// （此时旧包已经先被移到 .aiml-backup-*，正好覆盖回滚分支）
		AtomicInteger stagingToPackMoves = new AtomicInteger();
		ResourcePackGenerator.PackFileOps failingOps = new ResourcePackGenerator.PackFileOps() {
			private final ResourcePackGenerator.PackFileOps delegate = ResourcePackGenerator.PackFileOps.system();

			@Override
			public void move(Path source, Path target) throws IOException {
				if (source != null && source.getFileName() != null
						&& source.getFileName().toString().startsWith(ResourcePackGenerator.STAGING_PREFIX)
						&& target != null && target.getFileName() != null
						&& target.getFileName().toString().equals(ResourcePackGenerator.PACK_FOLDER_NAME)) {
					stagingToPackMoves.incrementAndGet();
					throw new IOException("simulated move failure (staging -> pack)");
				}
				delegate.move(source, target);
			}

			@Override
			public void deleteRecursively(Path root) throws IOException {
				delegate.deleteRecursively(root);
			}
		};
		ResourcePackGenerator failing = new ResourcePackGenerator(failingOps);

		PublishResult failed = failing.publish(request(packs, game, MODERN,
				ns("ns_a", map("a", "新值"), Map.of()), ns("ns_b", map("x", "X"), Map.of())));
		assertFalse(failed.success());
		assertNull(failed.packDir());
		assertEquals(1, stagingToPackMoves.get());
		assertTrue(failed.issues().stream().anyMatch(s -> s.contains("simulated move failure")), () -> failed.issues().toString());
		assertTrue(failed.issues().stream().anyMatch(s -> s.contains("回滚成功")), () -> failed.issues().toString());

		// 旧包逐字节恢复（文件树 + 关键文件内容）
		assertEquals(beforeHashes, sha256Tree(packDir), "回滚后旧包文件树应与失败前逐字节一致");
		assertArrayEquals(beforeMcmeta, Files.readAllBytes(packDir.resolve("pack.mcmeta")));
		assertArrayEquals(beforeZh, Files.readAllBytes(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertEquals(map("a", "旧值", "b", "旧AI"), readFlat(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertFalse(Files.exists(packDir.resolve("assets/ns_b")), "回滚后不应残留半成品新包的任何命名空间");

		// resourcepacks 与 stagingParent 下都没有 .aiml-staging-* / .aiml-backup-* 残留
		assertEquals(List.of("AI_Mod_Localizer"), childNames(packs));
		assertEquals(List.of("resourcepacks"), childNames(game));
		assertTrue(leftoverTempNames(game).isEmpty(), "leftover in game: " + leftoverTempNames(game));
		assertTrue(leftoverTempNames(packs).isEmpty(), "leftover in packs: " + leftoverTempNames(packs));

		// 回滚之后，正常生成器再次发布仍然成功
		PublishResult retry = generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "正常更新"), Map.of())));
		assertTrue(retry.success(), () -> retry.issues().toString());
		// Phase 5：ns_a 为本次声明 namespace → 以输入为准（a 人工更新，旧 b 不再保留）
		assertEquals(map("a", "正常更新"), readFlat(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertEquals(1, retry.fromHuman());
		assertEquals(0, retry.keptFromPrevious());
		assertEquals(List.of("resourcepacks"), childNames(game));
		assertTrue(leftoverTempNames(game).isEmpty());
	}

	@Test
	void backupCleanupFailureIsReportedButNewPackStillSucceeds(@TempDir Path tmp) throws IOException {
		Path game = tmp.resolve("game");
		Path packs = game.resolve("resourcepacks");
		Path packDir = packs.resolve("AI_Mod_Localizer");
		assertTrue(generator.publish(request(packs, game, MODERN, ns("ns_a", map("a", "旧值"), Map.of()))).success());

		// 注入故障：删除 .aiml-backup-* 时抛 IOException（首次清理与 finally 重试都失败）
		AtomicInteger backupDeleteAttempts = new AtomicInteger();
		ResourcePackGenerator.PackFileOps failingDeleteOps = new ResourcePackGenerator.PackFileOps() {
			private final ResourcePackGenerator.PackFileOps delegate = ResourcePackGenerator.PackFileOps.system();

			@Override
			public void move(Path source, Path target) throws IOException {
				delegate.move(source, target);
			}

			@Override
			public void deleteRecursively(Path root) throws IOException {
				if (root != null && root.getFileName() != null
						&& root.getFileName().toString().startsWith(ResourcePackGenerator.BACKUP_PREFIX)) {
					backupDeleteAttempts.incrementAndGet();
					throw new IOException("simulated backup delete failure");
				}
				delegate.deleteRecursively(root);
			}
		};
		ResourcePackGenerator failing = new ResourcePackGenerator(failingDeleteOps);

		PublishResult r = failing.publish(request(packs, game, MODERN, ns("ns_a", map("a", "新值"), Map.of())));
		assertTrue(r.success(), () -> "新包已生效，备份清理失败不应导致发布失败: " + r.issues());
		assertTrue(r.issues().stream().anyMatch(s -> s.contains("备份清理失败")), () -> r.issues().toString());
		assertEquals(map("a", "新值"), readFlat(packDir.resolve("assets/ns_a/lang/zh_cn.json")));
		assertTrue(backupDeleteAttempts.get() >= 2, "首次清理 + finally 重试应至少各尝试一次: " + backupDeleteAttempts.get());

		// 备份被保留在 stagingParent（game）下，且内容是旧包
		List<String> leftovers = leftoverTempNames(game);
		assertEquals(1, leftovers.size(), () -> "expected one leftover backup but got " + leftovers);
		assertTrue(leftovers.get(0).startsWith(ResourcePackGenerator.BACKUP_PREFIX));
		assertEquals(map("a", "旧值"), readFlat(game.resolve(leftovers.get(0)).resolve("assets/ns_a/lang/zh_cn.json")));
		assertTrue(leftoverTempNames(packs).isEmpty());

		// 测试自行清理（使用真实文件操作）
		ResourcePackGenerator.PackFileOps.system().deleteRecursively(game.resolve(leftovers.get(0)));
		assertTrue(leftoverTempNames(game).isEmpty());
	}
}
