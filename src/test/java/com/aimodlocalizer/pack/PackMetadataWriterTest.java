package com.aimodlocalizer.pack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link PackMetadataWriter} 的 pack.mcmeta 生成测试。 */
class PackMetadataWriterTest {

	private static final String DESCRIPTION = "AI Mod Localizer 中文翻译资源包";

	@Test
	void modernWritesMinAndMaxFormatWithoutPackFormat() {
		String json = PackMetadataWriter.toJson(new PackFormatSpec.Modern(104, 0, 104, 0), DESCRIPTION);

		assertTrue(json.contains("\"min_format\""), json);
		assertTrue(json.contains("\"max_format\""), json);
		assertFalse(json.contains("\"pack_format\""), json);
		assertFalse(json.contains("supported_formats"), json);
		assertTrue(json.contains(DESCRIPTION), "中文描述应原样输出、不转义: " + json);

		JsonObject root = JsonParser.parseString(json).getAsJsonObject();
		JsonObject pack = root.getAsJsonObject("pack");
		assertNotNull(pack);
		assertEquals(DESCRIPTION, pack.get("description").getAsString());
		JsonArray min = pack.getAsJsonArray("min_format");
		assertEquals(2, min.size());
		assertEquals(104, min.get(0).getAsInt());
		assertEquals(0, min.get(1).getAsInt());
		assertTrue(pack.get("max_format").isJsonPrimitive());
		assertTrue(pack.get("max_format").getAsJsonPrimitive().isNumber());
		assertEquals(104, pack.get("max_format").getAsInt());
		assertFalse(pack.has("pack_format"));
	}

	@Test
	void modernWithMinorVersionWritesArrayMinAndArrayMax() {
		// maxMinor > 0（97.1）：min_format 写 [97, 1]，max_format 写 [97, 1]
		String json = PackMetadataWriter.toJson(new PackFormatSpec.Modern(97, 1, 97, 1), DESCRIPTION);
		JsonObject pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
		JsonArray min = pack.getAsJsonArray("min_format");
		assertEquals(97, min.get(0).getAsInt());
		assertEquals(1, min.get(1).getAsInt());
		assertTrue(pack.get("max_format").isJsonArray(), json);
		JsonArray max = pack.getAsJsonArray("max_format");
		assertEquals(97, max.get(0).getAsInt());
		assertEquals(1, max.get(1).getAsInt());
		assertFalse(pack.has("pack_format"));
	}

	@Test
	void legacyWritesPackFormatAndSupportedFormatsWithoutMinFormat() {
		String json = PackMetadataWriter.toJson(PackFormatSpec.Legacy.of(34), DESCRIPTION);

		assertTrue(json.contains("\"pack_format\""), json);
		assertTrue(json.contains("\"supported_formats\""), json);
		assertFalse(json.contains("\"min_format\""), json);
		assertFalse(json.contains("\"max_format\""), json);

		JsonObject pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
		assertEquals(DESCRIPTION, pack.get("description").getAsString());
		assertEquals(34, pack.get("pack_format").getAsInt());
		JsonArray supported = pack.getAsJsonArray("supported_formats");
		assertEquals(2, supported.size());
		assertEquals(34, supported.get(0).getAsInt());
		assertEquals(34, supported.get(1).getAsInt());
		assertFalse(pack.has("min_format"));
		assertFalse(pack.has("max_format"));
	}

	@Test
	void legacy15OmitsUnsupportedSupportedFormats() {
		// 1.20.1（格式 15）：supported_formats 自 1.20.2 才引入，只写 pack_format
		String json = PackMetadataWriter.toJson(new PackFormatSpec.Legacy(15, 15, 15), DESCRIPTION);

		assertTrue(json.contains("\"pack_format\""), json);
		assertFalse(json.contains("supported_formats"), json);
		assertFalse(json.contains("\"min_format\""), json);
		assertFalse(json.contains("\"max_format\""), json);

		JsonObject pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
		assertEquals(15, pack.get("pack_format").getAsInt());
		assertFalse(pack.has("supported_formats"));
		assertFalse(pack.has("min_format"));
		assertFalse(pack.has("max_format"));
	}

	@Test
	void modernWithPositiveMaxMinorWritesArrayMaxFormat() {
		// maxMinor > 0 → max_format 写 [maxMajor, maxMinor]
		String json = PackMetadataWriter.toJson(new PackFormatSpec.Modern(97, 1, 97, 2), DESCRIPTION);
		JsonObject pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
		JsonArray min = pack.getAsJsonArray("min_format");
		assertEquals(97, min.get(0).getAsInt());
		assertEquals(1, min.get(1).getAsInt());
		assertTrue(pack.get("max_format").isJsonArray(), json);
		JsonArray max = pack.getAsJsonArray("max_format");
		assertEquals(2, max.size());
		assertEquals(97, max.get(0).getAsInt());
		assertEquals(2, max.get(1).getAsInt());
		assertFalse(pack.has("pack_format"));
		assertTrue(json.contains("\"max_format\""), json);

		// maxMinor == 0 时仍写整数 maxMajor（26.4 的输出保持不变）
		String json264 = PackMetadataWriter.toJson(new PackFormatSpec.Modern(104, 0, 104, 0), DESCRIPTION);
		JsonObject pack264 = JsonParser.parseString(json264).getAsJsonObject().getAsJsonObject("pack");
		assertTrue(pack264.get("max_format").isJsonPrimitive());
		assertEquals(104, pack264.get("max_format").getAsInt());
		assertFalse(pack264.has("pack_format"));
	}

	@Test
	void modernSpecValidationMatchesMaxFormatSemantics() {
		// maxMinor == 0 表示 maxMajor.* 通配上界，可覆盖同主版本更高的 minMinor
		assertDoesNotThrow(() -> new PackFormatSpec.Modern(104, 1, 104, 0));
		// 正常范围：maxMinor >= minMinor
		assertDoesNotThrow(() -> new PackFormatSpec.Modern(97, 1, 97, 2));
		assertDoesNotThrow(() -> new PackFormatSpec.Modern(97, 1, 98, 0));
		// 非法：max 小于 min
		assertThrows(IllegalArgumentException.class, () -> new PackFormatSpec.Modern(104, 3, 104, 2));
		assertThrows(IllegalArgumentException.class, () -> new PackFormatSpec.Modern(104, 0, 103, 0));
		assertThrows(IllegalArgumentException.class, () -> new PackFormatSpec.Modern(0, 0, 1, 0));
		assertThrows(IllegalArgumentException.class, () -> new PackFormatSpec.Modern(104, -1, 104, 0));
		assertThrows(IllegalArgumentException.class, () -> new PackFormatSpec.Modern(104, 0, 104, -1));
	}

	@Test
	void descriptionIsAlwaysPresentAndEscapedCorrectly() {
		String tricky = "A \"B\" <C> & D";
		String json = PackMetadataWriter.toJson(new PackFormatSpec.Modern(104, 0, 104, 0), tricky);
		JsonObject pack = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("pack");
		assertEquals(tricky, pack.get("description").getAsString());
		// disableHtmlEscaping：不把 < & 转成 \u003c 等
		assertFalse(json.contains("\\u003c"), json);

		// null 描述写为空串（description 字段仍存在）
		JsonObject packNull = JsonParser.parseString(PackMetadataWriter.toJson(PackFormatSpec.Legacy.of(46), null)).getAsJsonObject().getAsJsonObject("pack");
		assertTrue(packNull.has("description"));
		assertEquals("", packNull.get("description").getAsString());

		// 输出必须可被 Gson 重新解析为对象
		JsonElement reparsed = JsonParser.parseString(json);
		assertTrue(reparsed.isJsonObject());
	}
}
