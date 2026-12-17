package com.aimodlocalizer.pack;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * 生成资源包 {@code pack.mcmeta} 的 JSON 文本。
 *
 * <ul>
 *   <li>{@link PackFormatSpec.Modern}（26.4 等）：{@code {"pack":{"description":...,"min_format":[major,minor],"max_format":...}}}；
 *       26.4 只认 {@code min_format}/{@code max_format}，旧的 {@code pack_format}/{@code supported_formats} 对格式 &gt; 64 无效，
 *       因此这里<b>不写</b> {@code pack_format}。其中 {@code max_format}：{@code maxMinor == 0} 时写整数 {@code maxMajor}
 *       （表示 {@code maxMajor.*} 任意次版本）；{@code maxMinor > 0} 时写数组 {@code [maxMajor, maxMinor]}。</li>
 *   <li>{@link PackFormatSpec.Legacy}（格式 ≤ 64）：恒写 {@code "pack_format":n}，<b>不写</b> {@code min_format}/{@code max_format}；
 *       {@code supported_formats:[min,max]} 仅在 {@code pack_format >= 18}（1.20.2+ 才引入该字段）时写出——
 *       1.20.1（格式 15）只写 {@code pack_format}。</li>
 * </ul>
 *
 * 输出为 UTF-8 友好、可读的 pretty JSON（无 BOM；HTML 字符不转义，中文原样输出）。
 */
public final class PackMetadataWriter {

	private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private PackMetadataWriter() {
	}

	/**
	 * 生成 {@code pack.mcmeta} 内容。
	 *
	 * @param spec        资源包格式描述（不能为 null）
	 * @param description 资源包描述（null 视为空串；必填字段）
	 * @return JSON 字符串（UTF-8 文本，不含 BOM）
	 */
	public static String toJson(PackFormatSpec spec, String description) {
		return PRETTY_GSON.toJson(toJsonObject(spec, description)) + "\n";
	}

	/**
	 * 生成 {@code pack.mcmeta} 的 JSON 对象结构（便于测试与后续扩展）。
	 */
	public static JsonObject toJsonObject(PackFormatSpec spec, String description) {
		if (spec == null) {
			throw new IllegalArgumentException("spec 不能为 null");
		}
		JsonObject pack = new JsonObject();
		pack.addProperty("description", description == null ? "" : description);

		if (spec instanceof PackFormatSpec.Modern modern) {
			JsonArray min = new JsonArray();
			min.add(modern.minMajor());
			min.add(modern.minMinor());
			pack.add("min_format", min);
			if (modern.maxMinor() == 0) {
				// maxMinor == 0：写整数，表示该主版本下的任意次版本（maxMajor.*）
				pack.addProperty("max_format", modern.maxMajor());
			} else {
				// maxMinor > 0：写精确的 [maxMajor, maxMinor]
				JsonArray max = new JsonArray();
				max.add(modern.maxMajor());
				max.add(modern.maxMinor());
				pack.add("max_format", max);
			}
		} else if (spec instanceof PackFormatSpec.Legacy legacy) {
			pack.addProperty("pack_format", legacy.packFormat());
			if (legacy.packFormat() >= 18) {
				// supported_formats 自 1.20.2（格式 18）起才被识别；1.20.1（格式 15）只写 pack_format
				JsonArray supported = new JsonArray();
				supported.add(legacy.supportedFormatsMin());
				supported.add(legacy.supportedFormatsMax());
				pack.add("supported_formats", supported);
			}
		} else {
			throw new IllegalArgumentException("不支持的 PackFormatSpec: " + spec.getClass().getName());
		}

		JsonObject root = new JsonObject();
		root.add("pack", pack);
		return root;
	}
}
