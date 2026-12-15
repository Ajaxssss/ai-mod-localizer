package com.aimodlocalizer;

import net.fabricmc.api.ModInitializer;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * AI Mod Localizer 的公共入口（main entrypoint）。
 *
 * <p>在专用服务端与客户端都会执行；但本 Mod 在 fabric.mod.json 中声明为
 * {@code "environment": "client"}，因此实际上只会在客户端环境加载。</p>
 *
 * <p>当前阶段（Phase 2）只做最小骨架：注册日志器并打印一条初始化日志，
 * 用于验证 Fabric Loader 确实加载并执行了本 Mod 的入口点。
 * 不包含任何 AI / 翻译 / GUI 逻辑。</p>
 */
public class AiModLocalizer implements ModInitializer {
	/** Mod ID，必须与 fabric.mod.json 中的 id 以及 build.gradle 中 loom.mods 的键一致。 */
	public static final String MOD_ID = "ai_mod_localizer";

	/** 以 Mod ID 命名的日志器，日志会同时输出到控制台与 run/logs/latest.log。 */
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// Fabric Loader 完成模组发现后会调用这里；此时游戏尚未进入世界。
		LOGGER.info("[AI Mod Localizer] main entrypoint initialized (mod id: {})", MOD_ID);
	}

	/**
	 * 生成属于本 Mod 命名空间的资源标识符（后续注册方块/物品/界面等资源时复用）。
	 *
	 * @param path 资源路径，例如 {@code "icon.png"}
	 * @return {@code ai_mod_localizer:<path>} 对应的 Identifier
	 */
	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
