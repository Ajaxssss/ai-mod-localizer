package com.aimodlocalizer.gui;

/**
 * P6：自动化模式（同时作用于「新 Mod」与「有内容变化的旧 Mod」）。
 *
 * <ul>
 *   <li>{@link #ASK}（默认）：发现待处理 Mod 且不在忽略/本次跳过时弹询问屏（若当前不在标题界面/空屏，则改走通知横幅，不抢屏）；</li>
 *   <li>{@link #AUTO_TRANSLATE}：不询问直接提交增量翻译队列；若未配置 API Key 或队列忙 → 降级为仅通知并提示原因；</li>
 *   <li>{@link #NOTIFY_ONLY}：不弹窗、不翻译，只在 {@link GuiState#notice()}（列表页横幅）+ 日志里提示。</li>
 * </ul>
 */
public enum AutomationMode {

	ASK("每次询问"),
	AUTO_TRANSLATE("自动翻译"),
	NOTIFY_ONLY("仅通知");

	private final String label;

	AutomationMode(String label) {
		this.label = label;
	}

	public String label() {
		return label;
	}

	/** 宽松解析（配置文件缺字段/大小写/未知值一律回落默认 ASK）。 */
	public static AutomationMode parse(String raw) {
		if (raw == null) {
			return ASK;
		}
		String s = raw.trim();
		for (AutomationMode m : values()) {
			if (m.name().equalsIgnoreCase(s)) {
				return m;
			}
		}
		return ASK;
	}
}
