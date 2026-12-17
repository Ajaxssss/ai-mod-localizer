package com.aimodlocalizer.pack;

import com.aimodlocalizer.AiModLocalizer;

import net.minecraft.SharedConstants;
import net.minecraft.WorldVersion;
import net.minecraft.server.packs.PackType;

import java.util.Optional;

/**
 * 客户端侧当前资源包格式解析（legacy 1.21.6–1.21.8 形态）：
 * <ol>
 *   <li>优先用 {@code SharedConstants.getCurrentVersion().name()} 查 {@link PackFormatRegistry}；</li>
 *   <li>注册表未收录时，用运行时 {@code packVersion(PackType.CLIENT_RESOURCES)}（1.21.6 起 WorldVersion 为
 *       record 风格 {@code name()}/{@code packVersion(PackType)}，但此处仍返回单一 int 格式号）构造 {@code Legacy}
 *       兜底，并打一条 WARN。</li>
 * </ol>
 */
public final class PackFormatProvider {

	private PackFormatProvider() {
	}

	/**
	 * 解析结果。
	 *
	 * @param spec               资源包格式规格
	 * @param minecraftVersion   运行时版本名（如 {@code 1.21.6}）
	 * @param fallbackToRuntime  是否走了运行时 PackFormat 兜底（注册表未收录该版本）
	 */
	public record Resolved(PackFormatSpec spec, String minecraftVersion, boolean fallbackToRuntime) {
	}

	/** 解析当前运行中的 Minecraft 版本对应的资源包格式。 */
	public static Resolved resolveCurrent() {
		WorldVersion version = SharedConstants.getCurrentVersion();
		String name = version == null ? "" : String.valueOf(version.name());
		Optional<PackFormatSpec> known = PackFormatRegistry.find(name);
		if (known.isPresent()) {
			PackFormatSpec spec = known.get();
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack format | version={} spec={} fallback=false", name, describe(spec));
			return new Resolved(spec, name, false);
		}

		int packFormat = 0;
		if (version != null) {
			packFormat = version.packVersion(PackType.CLIENT_RESOURCES);
		}
		PackFormatSpec.Legacy fallback = PackFormatSpec.Legacy.of(Math.max(1, packFormat));
		AiModLocalizer.LOGGER.warn("[AI Mod Localizer] pack format | 注册表未收录该版本，按运行时 PackFormat 兜底: version={} pack_format={} fallback=true",
				name, fallback.packFormat());
		return new Resolved(fallback, name, true);
	}

	private static String describe(PackFormatSpec spec) {
		if (spec instanceof PackFormatSpec.Modern m) {
			return "Modern(min=[" + m.minMajor() + "," + m.minMinor() + "], max=" + m.maxMajor() + ")";
		}
		if (spec instanceof PackFormatSpec.Legacy l) {
			return "Legacy(pack_format=" + l.packFormat() + ", supported=[" + l.supportedFormatsMin() + "," + l.supportedFormatsMax() + "])";
		}
		return String.valueOf(spec);
	}
}
