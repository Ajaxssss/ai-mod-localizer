package com.aimodlocalizer.ai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import java.util.Map;
import java.util.TreeMap;

/**
 * 翻译提示词规则（内建到代码，作为常量与方法，不依赖外部配置）。
 *
 * <p>规则摘要（详见 {@link #SYSTEM_PROMPT}）：</p>
 * <ul>
 *   <li>目标语言：简体中文（{@code zh_cn}）；</li>
 *   <li>只翻译值，<b>保留 key 不变</b>；</li>
 *   <li>保留 Minecraft 格式码（{@code §a}、{@code §l}、{@code §x§R§R§G§G§B§B} 等）、占位符
 *       （{@code %s} / {@code %1$s} / {@code %d} 等）、{@code \n} 换行与其它转义字符；</li>
 *   <li>占位符精确规则：<b>无索引占位符</b>（{@code %s}/{@code %d}/{@code %f} 等）须与原文顺序一致；
 *       <b>有索引占位符</b>（{@code %1$s}/{@code %2$d} 等）可重排但须保持一致；格式码/换行数量一致；</li>
 *   <li>专有名词（物品/方块/模组名）可音译或保留英文，但同一批内必须保持一致；</li>
 *   <li>只输出一个 JSON 对象，不输出任何解释或多余文字。</li>
 * </ul>
 *
 * <p>{@link #PROMPT_VERSION} 参与 {@link TranslationCache} 的缓存键：提示词规则一旦变更应递增该版本号，
 * 使旧缓存自动失效重译。</p>
 */
public final class PromptRules {

	/** 提示词版本，参与缓存键；修改 {@link #SYSTEM_PROMPT} 或输出格式时务必 +1。 */
	public static final String PROMPT_VERSION = "v2";

	/** 默认目标语言（简体中文）。 */
	public static final String TARGET_LANG_ZH_CN = "zh_cn";

	/** 系统提示词（角色设定 + 硬性规则）。 */
	public static final String SYSTEM_PROMPT = """
			你是 Minecraft 模组本地化翻译引擎。你的唯一任务是：把给定的 Minecraft 语言条目从英文翻译成简体中文（zh_cn）。
			严格遵守以下规则：
			1. 只翻译「值」（value），绝不允许改动「键」（key）。输入与输出中的 key 必须一一对应、完全一致，不得新增、删减或重命名。
			2. 原样保留所有 Minecraft 格式码（如 §a、§l、§o、§r、§x§R§R§G§G§B§B），不得增删改。
			3. 原样保留所有占位符（如 %s、%d、%f、%1$s、%2$d、%%）：无索引占位符（%s、%d、%f 等）的顺序必须与原文一致；有索引占位符（%1$s、%2$d 等）可重排但必须全部保留。
			4. 原样保留换行符 \\n 与其它转义字符（如 \\t、\\"）。
			5. 物品名、方块名、模组名等专有名词可以音译或保留英文，但同一批条目内必须使用一致的译法。
			6. 只输出一个 JSON 对象，格式为 {"key": "译文", ...}。不要输出任何解释、注释、markdown 围栏或多余文字。
			""";

	private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

	private PromptRules() {
	}

	/**
	 * 构造发送给模型的用户消息：把待译条目序列化为 {@code {"key":"英文值"}} 的 JSON，并附上输出要求。
	 *
	 * @param entries    待译条目（key -> 英文原文）；按 key 字典序输出以保证确定性
	 * @param targetLang 目标语言代码（仅用于说明，规则本身固定为中文）
	 * @return 用户消息文本
	 */
	public static String buildUserPrompt(Map<String, String> entries, String targetLang) {
		String lang = targetLang == null || targetLang.isBlank() ? TARGET_LANG_ZH_CN : targetLang;
		JsonObject object = new JsonObject();
		new TreeMap<>(entries).forEach(object::addProperty);
		return "请将以下 Minecraft 语言条目翻译成 " + lang + "，只输出 JSON 对象：\n" + GSON.toJson(object);
	}
}
