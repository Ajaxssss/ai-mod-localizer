package com.aimodlocalizer.client;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.pack.ResourcePackPublisher;
import com.aimodlocalizer.scanner.ModScanner;
import com.aimodlocalizer.scanner.ScanLogger;
import com.aimodlocalizer.scanner.model.ScanResult;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

/**
 * AI Mod Localizer 的客户端入口（client entrypoint）。
 *
 * <p>位于 {@code src/client} 源集，只在客户端环境中存在并执行；
 * 因为 build.gradle 启用了 {@code splitEnvironmentSourceSets()}，
 * 这里的类不会出现在服务端类路径中。</p>
 *
 * <p>当前职责：</p>
 * <ul>
 *   <li>Phase 1：在客户端初始化时扫描 Fabric Loader 已加载的全部 Mod 的语言文件（只读、不联网、不接 AI、不做 GUI），
 *       把扫描结果打印到日志并保存在 {@link #getLastScanResult()} 中；</li>
 *   <li>Phase 2：注册 {@link ClientLifecycleEvents#CLIENT_STARTED}，在客户端启动就绪后调用
 *       {@link ResourcePackPublisher#publishAndActivate()}：读取翻译输入 → 发布/更新外部资源包
 *       {@code <gameDir>/resourcepacks/AI_Mod_Localizer} → 置顶启用 → 重载资源并记录回退探针日志。
 *       若输入目录不存在则完全 no-op。</li>
 * </ul>
 * 两阶段都有兜底 try/catch，任何失败都不会让客户端初始化崩溃。
 */
@Environment(EnvType.CLIENT)
public class AiModLocalizerClient implements ClientModInitializer {

	/** 最近一次扫描结果的不可变快照（volatile 保证多线程可见）；后续 GUI 直接读取此字段。 */
	private static volatile ScanResult lastScanResult;

	/**
	 * 返回最近一次 Mod 语言扫描的结果快照（不可变）；若尚未扫描或扫描初始化失败则为 {@code null}。
	 */
	public static ScanResult getLastScanResult() {
		return lastScanResult;
	}

	@Override
	public void onInitializeClient() {
		// 客户端专用初始化：在 Minecraft 客户端实例构建完成、Fabric Loader 加载完客户端模组后调用。
		AiModLocalizer.LOGGER.info("[AI Mod Localizer] client entrypoint initialized (environment: {})", EnvType.CLIENT);
		try {
			ScanResult result = new ModScanner().scan();
			lastScanResult = result;
			ScanLogger.log(result);
		} catch (Throwable t) {
			// 保底：扫描/日志阶段任何异常都不允许拖垮客户端初始化
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] mod language scan failed during client initialization", t);
		}

		// Phase 2：客户端启动就绪（初始资源加载完成）后发布/启用资源包并重载
		try {
			ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> ResourcePackPublisher.publishAndActivate());
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] failed to register resource pack publisher", t);
		}
	}
}
