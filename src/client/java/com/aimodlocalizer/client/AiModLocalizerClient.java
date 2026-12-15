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

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

	/** Phase 5：最近一次异步扫描 future（后台 daemon 单线程 {@code aiml-scan-worker} 执行，M1 不卡主线程）。 */
	private static volatile CompletableFuture<ScanResult> scanFuture;

	/** 扫描专用后台线程（单线程串行，避免并发扫描/哈希争抢 CPU；daemon 不阻止退出）。 */
	private static final ExecutorService SCAN_WORKER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "aiml-scan-worker");
		t.setDaemon(true);
		return t;
	});

	/**
	 * 返回最近一次 Mod 语言扫描的结果快照（不可变）；若尚未扫描或扫描初始化失败则为 {@code null}。
	 */
	public static ScanResult getLastScanResult() {
		return lastScanResult;
	}

	/** Phase 5：当前（最近一次提交的）扫描 future；尚未开始时返回已完成 null 的 future。 */
	public static CompletableFuture<ScanResult> getScanFuture() {
		CompletableFuture<ScanResult> f = scanFuture;
		return f == null ? CompletableFuture.completedFuture(lastScanResult) : f;
	}

	/** 是否正在后台扫描（M1：界面显示「正在扫描 Mod…」）。 */
	public static boolean isScanning() {
		CompletableFuture<ScanResult> f = scanFuture;
		return f != null && !f.isDone();
	}

	/**
	 * 在后台线程重新扫描（M1/M8）：只读扫描 Mod 语言文件 + 打印扫描日志；完成后更新 {@link #lastScanResult}。
	 * 任何异常以 failed future 返回，不拖垮调用方/客户端。
	 */
	public static CompletableFuture<ScanResult> rescanAsync() {
		CompletableFuture<ScanResult> future = CompletableFuture.supplyAsync(() -> {
			try {
				ScanResult result = new ModScanner().scan();
				lastScanResult = result;
				ScanLogger.log(result);
				return result;
			} catch (Throwable t) {
				AiModLocalizer.LOGGER.error("[AI Mod Localizer] mod language scan failed in background", t);
				throw new CompletionException(t);
			}
		}, SCAN_WORKER);
		scanFuture = future;
		return future;
	}

	@Override
	public void onInitializeClient() {
		// 客户端专用初始化：在 Minecraft 客户端实例构建完成、Fabric Loader 加载完客户端模组后调用。
		AiModLocalizer.LOGGER.info("[AI Mod Localizer] client entrypoint initialized (environment: {})", EnvType.CLIENT);
		try {
			// Phase 5 M1：扫描移到后台线程，不阻塞客户端启动；结果经 future 回流给自动化编排器
			rescanAsync();
		} catch (Throwable t) {
			// 保底：扫描阶段任何异常都不允许拖垮客户端初始化
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] failed to schedule background language scan", t);
		}

		// Phase 2：客户端启动就绪（初始资源加载完成）后发布/启用资源包并重载
		try {
			ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> ResourcePackPublisher.publishAndActivate());
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] failed to register resource pack publisher", t);
		}
	}
}
