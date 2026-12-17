package com.aimodlocalizer.pack;

/**
 * 资源包格式描述（两种族），用于生成对应 Minecraft 版本的 {@code pack.mcmeta} 的 {@code pack} 段。
 *
 * <ul>
 *   <li>{@link Legacy}：旧格式（资源包格式号 ≤ 64，如 1.20.1 ~ 1.21.8）。写 {@code pack_format}；1.20.2+
 *       （格式号 ≥ 18）另写 {@code supported_formats: [min, max]}；1.20.1（格式 15）不支持该字段，只写 {@code pack_format}。</li>
 *   <li>{@link Modern}：新格式（资源包格式号带次版本，如 1.21.9+ / 26.x）。Minecraft 26.4 只认
 *       {@code min_format} / {@code max_format}，旧的 {@code pack_format} 对格式 &gt; 64 无效。
 *       {@code min_format} 写 {@code [minMajor, minMinor]}；{@code max_format} 写整数 {@code maxMajor}
 *       （整数上界等价于该主版本的任意次版本，即 {@code maxMajor.*}）。</li>
 * </ul>
 *
 * <p>创建时会校验数值范围：{@code Legacy} 要求各格式号 ≥ 1 且 max ≥ min；{@code Modern} 要求主版本 ≥ 1、次版本 ≥ 0，
 * 且上界不小于下界。</p>
 */
public sealed interface PackFormatSpec permits PackFormatSpec.Legacy, PackFormatSpec.Modern {

	/**
	 * 旧版格式描述。
	 *
	 * @param packFormat           {@code pack_format} 数值
	 * @param supportedFormatsMin  {@code supported_formats} 下界
	 * @param supportedFormatsMax  {@code supported_formats} 上界（≥ 下界）
	 */
	record Legacy(int packFormat, int supportedFormatsMin, int supportedFormatsMax) implements PackFormatSpec {
		public Legacy {
			if (packFormat < 1) {
				throw new IllegalArgumentException("packFormat 必须 >= 1: " + packFormat);
			}
			if (supportedFormatsMin < 1 || supportedFormatsMax < supportedFormatsMin) {
				throw new IllegalArgumentException("非法的 supported_formats 范围: [" + supportedFormatsMin + ", " + supportedFormatsMax + "]");
			}
		}

		/** 构造只支持单个格式号、{@code supported_formats = [format, format]} 的旧版描述。 */
		public static Legacy of(int packFormat) {
			return new Legacy(packFormat, packFormat, packFormat);
		}
	}

	/**
	 * 新版格式描述（带主/次版本）。
	 *
	 * <p>{@code pack.mcmeta} 写出规则（见 {@link PackMetadataWriter}）：{@code min_format} 恒写
	 * {@code [minMajor, minMinor]}；{@code max_format} 根据 {@code maxMinor} 决定形态——</p>
	 * <ul>
	 *   <li>{@code maxMinor == 0}：写整数 {@code maxMajor}，语义为该主版本下的任意次版本（{@code maxMajor.*}）；</li>
	 *   <li>{@code maxMinor &gt; 0}：写 {@code [maxMajor, maxMinor]}。</li>
	 * </ul>
	 *
	 * @param minMajor {@code min_format} 主版本
	 * @param minMinor {@code min_format} 次版本
	 * @param maxMajor {@code max_format} 主版本（不得小于 {@code minMajor}）
	 * @param maxMinor {@code max_format} 次版本；{@code 0} 表示该主版本通配上界（{@code maxMajor.*}），{@code > 0} 表示精确次版本上界
	 */
	record Modern(int minMajor, int minMinor, int maxMajor, int maxMinor) implements PackFormatSpec {
		public Modern {
			if (minMajor < 1 || minMinor < 0) {
				throw new IllegalArgumentException("非法的 min_format: [" + minMajor + ", " + minMinor + "]");
			}
			if (maxMajor < 1 || maxMinor < 0) {
				throw new IllegalArgumentException("非法的 max_format: [" + maxMajor + ", " + maxMinor + "]");
			}
			if (maxMajor < minMajor) {
				throw new IllegalArgumentException("max_format 主版本不能小于 min_format 主版本");
			}
			// maxMinor == 0 表示 maxMajor.* 通配上界，必然覆盖同主版本的任意 minMinor；否则需 maxMinor >= minMinor
			if (maxMajor == minMajor && maxMinor != 0 && maxMinor < minMinor) {
				throw new IllegalArgumentException("max_format 不能小于 min_format");
			}
		}

		/** 构造只覆盖单个主/次版本的 Modern 描述（例如 26.4 → Modern(104, 0, 104, 0)）。 */
		public static Modern of(int major, int minor) {
			return new Modern(major, minor, major, minor);
		}
	}
}
