package com.aimodlocalizer.pack;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.pack.ResourcePackGenerator.PublishRequest;
import com.aimodlocalizer.pack.ResourcePackGenerator.PublishResult;
import com.aimodlocalizer.pack.TranslationInputLoader.LoadResult;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 客户端资源包发布/启用/重载流程编排（Phase 2）。
 *
 * <h2>自动流程（客户端启动就绪后调用一次）</h2>
 * <ol>
 *   <li>读输入目录 {@code <configDir>/ai_mod_localizer/translations}；目录不存在 → 完全 no-op（不发布、不启用、不重载）；</li>
 *   <li>{@link TranslationInputLoader} 读取人工/机器译文；</li>
 *   <li>{@link ResourcePackGenerator} 发布/更新到 {@code <gameDir>/resourcepacks/AI_Mod_Localizer}（暂存父目录 = gameDir，位于 resourcepacks 之外）；</li>
 *   <li>发布成功 → 把 {@code file/AI_Mod_Localizer} 放到 {@code options.resourcePacks} <b>末尾</b>（越靠后优先级越高）并保存；</li>
 *   <li>渲染线程调用 {@code mc.reloadResourcePacks()}，在 future 完成时打日志并执行 {@link FallbackProbe}。</li>
 * </ol>
 *
 * <p>激活逻辑（实测发现 {@code options.updateResourcePacks(repo)} 会把 Fabric API 注入的 required 内置包
 * {@code vanilla} 也写进 {@code options.resourcePacks} 造成污染，因此改用备选方案——直接维护 options）：
 * {@code PackRepository.reload()} 重新扫描 resourcepacks → {@code removePack}/{@code addPack} 把本包追加到仓库选中列表末尾
 * → 直接维护 {@code options.resourcePacks}：保留用户已有资源包、剔除会被游戏自动选中的 required 内置包（如 Fabric 的 {@code vanilla}）、
 * 去掉旧的 {@code file/AI_Mod_Localizer} 后追加到末尾并 {@code save()} → {@code options.loadSelectedResourcePacks(repo)}
 * 用这份干净的列表同步仓库选中状态（required 内置包会自动补回选中列表前端，本包保持在末尾）→ 再调用
 * {@link #reloadResources()}（若已有 pending reload 会直接返回同一个 future）并记录结果。</p>
 *
 * <h2>可靠性保护</h2>
 * <ul>
 *   <li><b>single-flight</b>：{@link #publishAndActivate()} 正在执行（含等待 reload 完成期间）若被再次调用，直接跳过并记录
 *       {@code pack publish | skipped: another publish/reload is in progress}，不会并发换目录或复用 pendingReload；</li>
 *   <li><b>重载超时看门狗</b>：请求重载时把 {@code CompletableFuture} 保存在局部变量/回调里（不会被后续调用覆盖）；
 *       若 {@value #RELOAD_TIMEOUT_SECONDS}s 后该 future 仍未完成（例如游戏在资源重载失败时执行了回滚恢复、原 future 永不完成），
 *       记录 {@code pack reload | timeout after 30s (future not completed; the game may have rolled back resource packs)} 并释放 single-flight 锁；
 *       future 正常完成/异常时打掉标记，看门狗到点发现已完成则静默。</li>
 * </ul>
 *
 * <p>发布失败只记 error 日志，<b>不启用、不重载</b>，保证旧包与 options 不被破坏；任何异常都在本类内兜底，不会影响游戏启动。</p>
 */
public final class ResourcePackPublisher {

	/** 资源包 id：{@code file/AI_Mod_Localizer}（区分大小写）。 */
	public static final String PACK_ID = ResourcePackGenerator.PACK_ID;
	/** 资源包描述（写入 pack.mcmeta）。 */
	public static final String PACK_DESCRIPTION = "AI Mod Localizer 中文翻译资源包";
	/** 翻译输入目录（相对 configDir）：{@code config/ai_mod_localizer/translations}。 */
	public static final String TRANSLATIONS_DIR_NAME = "ai_mod_localizer/translations";
	/** 重载看门狗超时（秒）：超过该时间 reload future 仍未完成即记 error 日志并释放 single-flight 锁。 */
	public static final long RELOAD_TIMEOUT_SECONDS = 30L;

	/** single-flight 标记：publish/publish→reload 整个流程进行中为 true，防止重复触发并发换目录或复用 pendingReload。 */
	private static final AtomicBoolean IN_FLIGHT = new AtomicBoolean(false);

	private ResourcePackPublisher() {
	}

	/**
	 * 发布并激活资源包（供 {@code ClientLifecycleEvents.CLIENT_STARTED} 调用）。
	 * 若当前不在渲染线程，会调度回渲染线程执行；若已有一次发布/重载正在进行则直接跳过；任何异常只记日志，不向外抛。
	 */
	public static void publishAndActivate() {
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc == null) {
				AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack publish | skipped: Minecraft instance is null");
				return;
			}
			if (!mc.isSameThread()) {
				mc.execute(ResourcePackPublisher::publishAndActivate);
				return;
			}
			if (!IN_FLIGHT.compareAndSet(false, true)) {
				AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack publish | skipped: another publish/reload is in progress");
				return;
			}
			boolean handedOff = false;
			try {
				// handedOff == true 表示已请求重载并把 IN_FLIGHT 的释放交给 reload future / 看门狗，不能在此处提前释放
				handedOff = doPublishAndActivate(mc);
			} finally {
				if (!handedOff) {
					IN_FLIGHT.set(false);
				}
			}
		} catch (Throwable t) {
			IN_FLIGHT.set(false);
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack publish/activate failed unexpectedly: {}", describe(t), t);
		}
	}

	/**
	 * 同步执行 读取输入 → 发布 → 激活 → 请求重载。
	 *
	 * @return true 表示已请求重载并把 single-flight 锁的释放交给 reload future / 看门狗；false 表示本轮已结束（no-op / 失败），调用方应立即释放锁
	 */
	private static boolean doPublishAndActivate(Minecraft mc) {
		FabricLoader loader = FabricLoader.getInstance();
		Path gameDir = loader.getGameDir();
		Path configDir = loader.getConfigDir();
		Path translationsDir = configDir.resolve("ai_mod_localizer").resolve("translations");

		// 没有翻译输入目录 → no-op（不发布、不启用、不重载），但打印一行 INFO 说明（不静默）：
		// 若上一次生成的资源包仍在 resourcepacks 下，行尾标注 note=existing-pack-remains-enabled（旧包保持启用，不会被本模组停用/删除）
		if (!Files.isDirectory(translationsDir)) {
			boolean existingPackExists = false;
			try {
				existingPackExists = Files.exists(gameDir.resolve("resourcepacks").resolve(ResourcePackGenerator.PACK_FOLDER_NAME));
			} catch (Exception ignored) {
				// 判断旧包是否存在失败时按不存在处理，不影响 skipped 日志
			}
			if (existingPackExists) {
				AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack publish | skipped reason=translations-dir-missing note=existing-pack-remains-enabled");
			} else {
				AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack publish | skipped reason=translations-dir-missing");
			}
			return false;
		}

		LoadResult loaded = new TranslationInputLoader().load(translationsDir);
		for (String issue : loaded.issues()) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] pack issue | {}", issue);
		}
		if (loaded.namespaces().isEmpty()) {
			// 目录存在但没有可用输入（空目录 / 只有空文件 {} / 根下散落文件无合法 namespace 目录）：no-op，不动旧包与设置
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack publish | skipped reason=no-usable-inputs");
			return false;
		}

		PackFormatProvider.Resolved format = PackFormatProvider.resolveCurrent();
		Path resourcePacksDir = gameDir.resolve("resourcepacks");
		ResourcePackGenerator generator = new ResourcePackGenerator();
		PublishResult result = generator.publish(new PublishRequest(resourcePacksDir, gameDir, format.spec(), PACK_DESCRIPTION, loaded.namespaces()));

		for (String issue : result.issues()) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] pack issue | {}", issue);
		}
		int issueCount = loaded.issues().size() + result.issues().size();

		if (result.success()) {
			AiModLocalizer.LOGGER.info(
					"[AI Mod Localizer] pack publish | inputs={} namespaces={} success=true path={} keys={} human={} generated={} keptPrev={} issues={}",
					loaded.namespaces().size(), result.namespaceCount(), result.packDir(), result.totalKeys(), result.fromHuman(),
					result.fromGenerated(), result.keptFromPrevious(), issueCount);
		} else {
			AiModLocalizer.LOGGER.error(
					"[AI Mod Localizer] pack publish | inputs={} namespaces=0 success=false path=- keys=0 human=0 generated=0 keptPrev=0 issues={}",
					loaded.namespaces().size(), issueCount);
			return false; // 发布失败：不启用、不重载
		}

		try {
			return activate(mc, result.packDir());
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack activate failed: {}", describe(t), t);
			return false;
		}
	}

	/**
	 * 把本资源包追加到启用列表末尾（最高优先级）并保存 options，然后触发重载。
	 *
	 * @return true 表示已请求重载并挂好完成回调/看门狗（single-flight 锁由它们释放）；false 表示激活未走到重载请求，调用方应释放锁
	 */
	private static boolean activate(Minecraft mc, Path packDir) {
		Options options = mc.options;
		PackRepository repository = mc.getResourcePackRepository();
		if (options == null || repository == null) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack activate | id={} position=missing selected=[] error=options-or-repository-unavailable", PACK_ID);
			return false;
		}
		repository.reload(); // 重新扫描 resourcepacks，使新发布/更新的目录包出现在 available 中
		if (!repository.isAvailable(PACK_ID)) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack activate | id={} position=missing selected={} error=pack-not-discovered-after-repository-reload", PACK_ID, options.resourcePacks);
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] pack issue | 资源包未被游戏资源包仓库识别（file/AI_Mod_Localizer），请确认目录位于游戏 resourcepacks 下");
			return false;
		}
		// 先移除旧位置，再追加到选中列表末尾 = 最高优先级
		repository.removePack(PACK_ID);
		boolean added = repository.addPack(PACK_ID);
		if (!added) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack activate | id={} position=missing selected={} error=repository-addPack-returned-false", PACK_ID, options.resourcePacks);
			return false;
		}

		// 直接维护 options.resourcePacks（备选方案）。
		// 实测 options.updateResourcePacks(repo) 会把 Fabric API 注入的 required 内置包 "vanilla" 也写进 options.resourcePacks 造成污染，
		// 因此这里自己重建启用列表：保留用户已有资源包；去掉旧的本包 id；剔除 required 内置包（游戏会在 setSelected 时自动补回选中列表前端）。
		List<String> updated = new ArrayList<>();
		int droppedRequired = 0;
		for (String id : options.resourcePacks) {
			if (PACK_ID.equals(id)) {
				continue;
			}
			Pack pack = repository.getPack(id);
			if (pack != null && pack.isRequired()) {
				droppedRequired++;
				continue; // 例如 Fabric 的 vanilla / programmer_art / high_contrast（required=true）：自动选中，不应写入 options
			}
			updated.add(id);
		}
		updated.add(PACK_ID); // 追加到末尾 = 最高优先级
		options.resourcePacks.clear();
		options.resourcePacks.addAll(updated);
		// 用这份干净的 options.resourcePacks 同步仓库选中状态（required 内置包会自动补回选中列表前端，本包保持在末尾），然后保存 options
		options.loadSelectedResourcePacks(repository);
		options.save();

		List<String> selected = new ArrayList<>(options.resourcePacks);
		int index = selected.lastIndexOf(PACK_ID);
		String position = index < 0 ? "missing" : (index == selected.size() - 1 ? "end" : String.valueOf(index));
		List<String> selectedSnapshot = List.copyOf(selected);
		if ("end".equals(position)) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack activate | id={} position={} selected={}", PACK_ID, position, selectedSnapshot);
		} else {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack activate | id={} position={} selected={} error=pack-not-at-tail", PACK_ID, position, selectedSnapshot);
		}
		if (droppedRequired > 0) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack activate | cleaned required builtin packs from options.resourcePacks: count={}", droppedRequired);
		}

		// 触发重载并记录结果
		CompletableFuture<Void> reloadFuture;
		try {
			reloadFuture = reloadResources();
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack reload | requested=true success=false error={}", describe(t), t);
			return false;
		}
		if (reloadFuture == null) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack reload | requested=true success=false error=null-future");
			return false;
		}
		// 把本次请求的 future 固定在局部变量中（回调、看门狗都只引用这一个引用，不会被后续调用覆盖）
		final CompletableFuture<Void> requested = reloadFuture;
		// 一次性判定标记：完成回调与看门狗都用 compareAndSet(false, true) 抢占，只有抢占成功的一方负责打日志 / 调度探针 / 释放锁；
		// 保证同一次重载最终只会出现 success（或 failure）与 timeout 之一，不会在 future 恰好于间隙完成时先后打两条。
		final AtomicBoolean timedOut = new AtomicBoolean(false);

		AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack reload | requested=true selected={}", selectedSnapshot);

		requested.whenComplete((ignored, error) -> {
			if (!timedOut.compareAndSet(false, true)) {
				return; // 看门狗已先判定超时并记过 error / 释放锁，本次迟到的完成不再重复打日志
			}
			IN_FLIGHT.set(false); // 正常完成/异常完成：释放 single-flight 锁
			if (error != null) {
				AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack reload | requested=true success=false error={}", describe(error), error);
				return;
			}
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] pack reload | requested=true success=true");
			// 重载完成后，在渲染线程执行回退探针
			try {
				mc.execute(() -> FallbackProbe.probeAndLog(packDir));
			} catch (Throwable t) {
				AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack fallback probe scheduling failed: {}", describe(t), t);
			}
		});

		// 超时看门狗：MC 26.4 的资源包回滚（selected>1 时清空 resourcePacks 并发起恢复重载）可能让原 future 永不完成，
		// whenComplete 的 error 分支也就不会触发；到点检查 requested.isDone()，仍未完成且抢占成功才记 error 并释放锁。
		CompletableFuture.delayedExecutor(RELOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS).execute(() -> {
			if (!requested.isDone() && timedOut.compareAndSet(false, true)) {
				IN_FLIGHT.set(false);
				AiModLocalizer.LOGGER.error("[AI Mod Localizer] pack reload | timeout after {}s (future not completed; the game may have rolled back resource packs)", RELOAD_TIMEOUT_SECONDS);
			}
		});

		return true;
	}

	/**
	 * 请求 Minecraft 重载资源包（供自动流程及后续 GUI/命令复用）。
	 *
	 * <p>必须在渲染线程调用 {@code mc.reloadResourcePacks()}；若当前线程不是渲染线程，则通过 {@code mc.execute} 调度到渲染线程，
	 * 并把内部 future 的结果桥接到返回的 {@link CompletableFuture}。</p>
	 *
	 * <p><b>注意</b>：本方法只是底层重载入口，<b>不参与</b> {@link #publishAndActivate()} 的 single-flight 互斥；
	 * 后续 GUI / 命令若直接调用本方法，应由调用方自行保证同一时间只有一个重载在进行（避免与自动流程并发触发
	 * {@code reloadResourcePacks()} 复用 pendingReload 或产生意外交互）。</p>
	 *
	 * @return 重载完成的 future（失败时以异常完成）；Minecraft 实例不可用时返回已失败的 future
	 */
	public static CompletableFuture<Void> reloadResources() {
		Minecraft mc = Minecraft.getInstance();
		if (mc == null) {
			return CompletableFuture.failedFuture(new IllegalStateException("Minecraft instance is unavailable"));
		}
		if (mc.isSameThread()) {
			CompletableFuture<Void> inner = mc.reloadResourcePacks();
			return inner == null ? CompletableFuture.failedFuture(new IllegalStateException("reloadResourcePacks returned null")) : inner;
		}
		CompletableFuture<Void> scheduled = new CompletableFuture<>();
		mc.execute(() -> {
			try {
				CompletableFuture<Void> inner = mc.reloadResourcePacks();
				if (inner == null) {
					scheduled.completeExceptionally(new IllegalStateException("reloadResourcePacks returned null"));
					return;
				}
				inner.whenComplete((ignored, error) -> {
					if (error != null) {
						scheduled.completeExceptionally(error);
					} else {
						scheduled.complete(null);
					}
				});
			} catch (Throwable t) {
				scheduled.completeExceptionally(t);
			}
		});
		return scheduled;
	}

	private static String describe(Throwable t) {
		if (t == null) {
			return "unknown";
		}
		Throwable cause = t.getCause();
		String message = t.getMessage();
		String text = t.getClass().getSimpleName() + (message == null || message.isBlank() ? "" : ": " + message.replaceAll("\\s+", " ").trim());
		if (cause != null && cause != t) {
			String causeMessage = cause.getMessage();
			text += " <- " + cause.getClass().getSimpleName() + (causeMessage == null || causeMessage.isBlank() ? "" : ": " + causeMessage.replaceAll("\\s+", " ").trim());
		}
		return text.length() > 400 ? text.substring(0, 400) + "…" : text;
	}
}
