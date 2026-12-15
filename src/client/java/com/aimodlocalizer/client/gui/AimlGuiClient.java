package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.client.version.GuiAccess;

import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.ai.AIConfig;
import com.aimodlocalizer.ai.AIProviderType;
import com.aimodlocalizer.ai.CredentialStore;
import com.aimodlocalizer.ai.FileCredentialStore;
import com.aimodlocalizer.ai.OpenAICompatibleProvider;
import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.ai.TranslationManager;
import com.aimodlocalizer.client.AiModLocalizerClient;
import com.aimodlocalizer.gui.AiSettingsStore;
import com.aimodlocalizer.gui.AiTranslationStore;
import com.aimodlocalizer.gui.AutomationMode;
import com.aimodlocalizer.gui.AutomationOrchestrator;
import com.aimodlocalizer.gui.EffectiveTranslations;
import com.aimodlocalizer.gui.GuiState;
import com.aimodlocalizer.gui.IgnoreStore;
import com.aimodlocalizer.gui.IncrementalPlanner;
import com.aimodlocalizer.gui.ModDiffs;
import com.aimodlocalizer.gui.ModFilters;
import com.aimodlocalizer.gui.ModStateStore;
import com.aimodlocalizer.gui.ScanAnalysis;
import com.aimodlocalizer.gui.TranslationCoordinator;
import com.aimodlocalizer.pack.ResourcePackPublisher;
import com.aimodlocalizer.pack.TranslationInputLoader;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Phase 4/5 GUI 入口（client entrypoint）：注册客户端命令 {@code /aiml}，并持有各单例
 * （{@link GuiState} / {@link IgnoreStore} / {@link AiSettingsStore} / {@link CredentialStore} / {@link ModStateStore} /
 * {@link TranslationManager} / {@link TranslationCoordinator} / {@link AutomationOrchestrator}）。
 *
 * <h2>Phase 5d 线程模型（Y4：渲染线程零哈希/零读盘）</h2>
 * <ul>
 *   <li>扫描在后台 {@code aiml-scan-worker}；扫描完成后在后台线程（{@code aiml-gui-worker}）统一计算
 *       {@link ScanAnalysis}（读 translations/、SHA-256、diff、有效翻译、增量待译计数）并执行
 *       {@link AutomationOrchestrator#evaluate(ScanAnalysis, AutomationMode, boolean, boolean, boolean, long)}（含清理与状态归档），
 *       随后 {@code mc.execute(...)} 只把结果（缓存快照、通知横幅、询问屏/提交队列）应用到 UI；</li>
 *   <li>UI（ModManagement/ModDetail 等）只读 {@link #currentAnalysis()} 缓存，不再读文件/算哈希；提交翻译的待译数检查也用缓存；</li>
 *   <li>R1：ASK 模式若扫描完成时当前屏不可弹询问（非标题/空屏/Mod 管理页）或加载覆盖层未消失，则挂起 {@link PendingPrompt}
 *       （不占用决策去重），{@code ClientTick} 里一旦进入标题界面/空屏/打开 Mod 管理页就自动补弹并 markPromptDelivered；</li>
 *   <li>Y5：翻译队列运行期间到达的扫描结果延后评估（{@link #deferredScan}），队列空闲后的 tick 再在后台计算评估。</li>
 * </ul>
 */
public class AimlGuiClient implements ClientModInitializer {

	private static final String CRED_SERVICE = "ai_mod_localizer";
	private static final String CRED_ACCOUNT = "openai";

	private static final GuiState GUI_STATE = new GuiState();
	private static final TranslationCache TRANSLATION_CACHE = new TranslationCache();

	private static volatile CredentialStore credentialStore;
	private static volatile IgnoreStore ignoreStore;
	private static volatile AiSettingsStore settingsStore;
	private static volatile ModStateStore modStateStore;
	private static volatile AutomationOrchestrator orchestrator;
	private static volatile ScanResult scanResult;
	/** Y4：最近一次后台计算的扫描分析缓存（diff/有效翻译/待译计数/全局 ns 键），UI 只读。 */
	private static volatile ScanAnalysis lastAnalysis;
	private static volatile TranslationManager translationManager;
	private static volatile AIConfig lastConfig;
	private static volatile TranslationCoordinator coordinator;
	private static volatile boolean initialized;
	private static volatile ExecutorService worker;
	/** {@code /aiml} 注册时捕获的客户端命令分发器；仅开发冒烟用（验证命令真实可执行），生产逻辑不读它。 */
	private static volatile CommandDispatcher<FabricClientCommandSource> clientCommands;
	private static final ManagerTranslator TRANSLATOR = new ManagerTranslator();

	/** R1：待补弹的询问（决策指纹 + 候选差异快照）；不占用编排器 seenDecisionIds，真正弹屏时再登记。 */
	private record PendingPrompt(String decisionId, List<ModDiffs.ModDiff> diffs) {
	}

	private static volatile PendingPrompt pendingPrompt;
	/** Y5：翻译队列运行期间到达的扫描结果，延后到队列空闲时再后台评估。 */
	private static volatile ScanResult deferredScan;
	/** 手动重扫期间的忙碌文案（如「正在重新检查…」）与 UI 完成回调（Y6）。 */
	private static volatile String rescanBusyMessage = "正在扫描 Mod…";
	private static volatile Runnable afterRescanUiAction;

	/** 必须为 {@code public} 无参构造（Fabric Loader 反射实例化 entrypoint）。 */
	public AimlGuiClient() {
	}

	@Override
	public void onInitializeClient() {
		initialize();
		// P7：本机持久化凭据在后台预热（DPAPI 解密不占主线程）
		runOffThread(() -> {
			try {
				credentialStore().preload();
				if (!credentialStore().lastError().isEmpty()) {
					AiModLocalizer.LOGGER.warn("[AI Mod Localizer] credential preload: {}", credentialStore().lastError());
				}
			} catch (Throwable t) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] credential preload failed: {}", t.getClass().getSimpleName());
			}
		});
		// Fabric API 在客户端命令树建立时（进入世界/连接服务器）回调；回调里统一走 registerCommands。
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> registerCommands(dispatcher));
		// Phase 5：CLIENT_STARTED 后等待后台扫描完成，再在后台线程计算分析 + 评估，最后只在主线程应用 UI 结果
		try {
			ClientLifecycleEvents.CLIENT_STARTED.register(mc -> {
				AiModLocalizerClient.getScanFuture().whenCompleteAsync((result, error) -> {
					if (error != null || result == null) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] startup scan unavailable for automation: {}",
								error == null ? "null result" : error.getClass().getSimpleName());
						return;
					}
					if (coordinator().isActive()) {
						deferredScan = result; // Y5：翻译中先不评估/清理
						AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | scan arrived while translation queue is active; deferred");
						return;
					}
					ScanAnalysis analysis = computeAnalysisSafe(result);
					AutomationOrchestrator.Decision d = evaluateSafe(analysis);
					try {
						mc.execute(() -> applyScanOutcome(mc, result, analysis, d));
					} catch (Throwable t) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] automation UI apply failed: {}", t.getClass().getSimpleName());
					}
				}, worker());
			});
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] failed to register automation lifecycle hook", t);
		}
		// 通用 tick：补弹挂起的询问屏（R1）、处理延后的扫描评估（Y5）
		ClientTickEvents.END_CLIENT_TICK.register(AimlGuiClient::onClientTick);
		registerSmokeIfRequested();
	}

	/** 翻译输入目录 {@code config/ai_mod_localizer/translations}。 */
	static Path translationsDir() {
		return FabricLoader.getInstance().getConfigDir().resolve("ai_mod_localizer").resolve("translations");
	}

	// ------------------------------------------------------------------
	// 后台计算 / UI 应用（Y4）
	// ------------------------------------------------------------------

	/** 在后台线程调用：计算扫描分析（heavy：读输入文件 + SHA-256）；异常回退到仅扫描数据不崩。 */
	static ScanAnalysis computeAnalysisSafe(ScanResult scan) {
		initialize();
		try {
			ScanAnalysis analysis = ScanAnalysis.compute(scan, translationsDir(), modStateStore);
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] scan analysis | thread={} mods={} (background, off render thread)",
					Thread.currentThread().getName(), analysis.all().size());
			return analysis;
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.warn("[AI Mod Localizer] scan analysis failed (fallback to scan-only): {}", t.getClass().getSimpleName());
			try {
				return ScanAnalysis.computeWith(scan, null, modStateStore, Map.of());
			} catch (Throwable ignored) {
				return ScanAnalysis.empty();
			}
		}
	}

	/** 在后台线程调用：按当前自动化配置评估（清理/状态归档也在后台完成；canPromptNow 恒为 false，询问由 UI tick 补弹）。 */
	static AutomationOrchestrator.Decision evaluateSafe(ScanAnalysis analysis) {
		initialize();
		AutomationMode mode = settingsStore.get().automationMode();
		boolean hasKey = !apiKey().isEmpty();
		boolean queueActive = coordinator().isActive();
		return orchestrator().evaluate(analysis, mode, hasKey, queueActive, false, System.currentTimeMillis());
	}

	/** 仅在客户端主线程调用：把后台评估结果应用到缓存/通知/询问屏/自动翻译队列。 */
	private static void applyScanOutcome(Minecraft mc, ScanResult scan, ScanAnalysis analysis,
			AutomationOrchestrator.Decision d) {
		scanResult = scan;
		// N6：首启播种 markDone / 静默清理归档后，把缓存 diff 同步刷为「无更新」，当次列表不再显示「新 Mod」
		if (!d.seededModIds().isEmpty() || !d.cleanedModIds().isEmpty()) {
			List<String> doneIds = new ArrayList<>(d.seededModIds());
			doneIds.addAll(d.cleanedModIds());
			analysis = analysis.withModsDone(doneIds);
		}
		lastAnalysis = analysis;
		GUI_STATE.setScanning(false);
		if (GUI_STATE.message().equals(rescanBusyMessage)) {
			GUI_STATE.clearMessage();
		}
		for (String n : d.notices()) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | {}", n);
		}
		if (d.seededDone() > 0) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | seeded {} already-translated new mod(s) as done", d.seededDone());
		}
		AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | mode={} new={} updated={} versionOnly={} silentCleaned={} candidates={} auto={} notify={}",
				d.mode(), d.newMods().size(), d.updatedMods().size(), d.versionOnlyMods().size(), d.silentCleaned().size(),
				d.candidates().size(), d.autoTranslate(), d.notifyOnly());

		if (d.autoTranslate() && !d.autoTranslateMods().isEmpty()) {
			GUI_STATE.clearNotice();
			boolean started = submitTranslations(d.autoTranslateMods(), false);
			if (!started) {
				GUI_STATE.setNotice("自动翻译未能启动: " + GUI_STATE.message());
			}
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | auto-translate started={} mods={}",
					started, d.autoTranslateMods().size());
		} else if (d.prompt() && !d.promptMods().isEmpty()) {
			orchestrator().markPromptDelivered(d.id());
			GUI_STATE.clearNotice();
			GuiAccess.setScreen(mc, new NewModPromptScreen(GuiAccess.screen(mc), d.promptMods()));
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | prompt shown for {} mod(s)", d.promptMods().size());
		} else if (d.notifyOnly() && d.mode() == AutomationMode.ASK && !d.candidates().isEmpty()) {
			// R1：先挂起，由 tick 在标题/空屏/Mod 管理页且无加载覆盖层/无队列时补弹；当前先显示通知横幅
			pendingPrompt = new PendingPrompt(d.id(), d.candidates());
			GUI_STATE.setNotice(d.noticeMessage());
			tryDeliverPendingPrompt(mc);
		} else if (!d.notices().isEmpty()) {
			if (d.notifyOnly() && !d.noticeMessage().isEmpty()) {
				GUI_STATE.setNotice(d.noticeMessage());
			} else {
				GUI_STATE.setNotice(ModListEntry.trimWithEllipsis(mc.font, String.join("；", d.notices()),
						Math.max(120, mc.getWindow().getGuiScaledWidth() - 24)));
			}
		} else if (d.candidates().isEmpty() && pendingPrompt == null) {
			GUI_STATE.clearNotice();
		}

		if (GuiAccess.screen(mc) instanceof ModManagementScreen s) {
			s.refreshFromClient();
		}
		Runnable cb = afterRescanUiAction;
		afterRescanUiAction = null;
		if (cb != null) {
			try {
				cb.run();
			} catch (Throwable t) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] after-rescan UI callback failed: {}", t.getClass().getSimpleName());
			}
		}
	}

	/**
	 * R1：若存在挂起的 ASK 询问且当前处于可弹屏状态（标题界面 / 空屏 / Mod 管理页，且加载覆盖层已消失、无翻译队列在跑），
	 * 立即弹出询问屏并登记决策已交付。
	 */
	private static void tryDeliverPendingPrompt(Minecraft mc) {
		PendingPrompt p = pendingPrompt;
		if (p == null || mc == null || coordinator().isActive() || GuiAccess.overlay(mc) != null) {
			return;
		}
		Screen cur = GuiAccess.screen(mc);
		boolean deliverable = cur == null || cur instanceof TitleScreen || cur instanceof ModManagementScreen;
		if (!deliverable) {
			return;
		}
		pendingPrompt = null;
		orchestrator().markPromptDelivered(p.decisionId());
		GUI_STATE.clearNotice();
		GUI_STATE.clearMessage();
		GuiAccess.setScreen(mc, new NewModPromptScreen(cur, p.diffs()));
		AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | pending prompt delivered at {} (mods={})",
				cur == null ? "null-screen" : cur.getClass().getSimpleName(), p.diffs().size());
	}

	/** 通用客户端 tick：补弹挂起询问（R1）与延后扫描评估（Y5）。 */
	private static void onClientTick(Minecraft mc) {
		if (mc == null) {
			return;
		}
		ScanResult def = deferredScan;
		if (def != null && !coordinator().isActive()) {
			deferredScan = null;
			runOffThread(() -> {
				ScanAnalysis analysis = computeAnalysisSafe(def);
				AutomationOrchestrator.Decision d = evaluateSafe(analysis);
				Minecraft m = Minecraft.getInstance();
				if (m != null) {
					try {
						m.execute(() -> applyScanOutcome(m, def, analysis, d));
					} catch (Throwable t) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] deferred scan apply failed: {}", t.getClass().getSimpleName());
					}
				}
			});
			return;
		}
		tryDeliverPendingPrompt(mc);
	}

	/** 兼容入口（旧调用）：在当前扫描结果上重新执行评估（兼容用；主路径已改为扫描完成后自动评估）。 */
	public static void runAutomation(Minecraft mc, ScanResult scan) {
		if (mc == null || scan == null) {
			return;
		}
		runOffThread(() -> {
			ScanAnalysis analysis = computeAnalysisSafe(scan);
			AutomationOrchestrator.Decision d = evaluateSafe(analysis);
			mc.execute(() -> applyScanOutcome(mc, scan, analysis, d));
		});
	}

	/** 手动「重新扫描」：后台线程重扫，完成后后台计算/评估，主线程应用并刷新当前屏。 */
	public static void rescanAndRunAutomation() {
		rescanAndRunAutomation("正在扫描 Mod…", null);
	}

	/**
	 * 手动重扫（Y6）：可指定忙碌文案（如「正在重新检查…」）与 UI 完成回调（回调用最新缓存重建详情页/列表并设置完成提示）。
	 */
	public static void rescanAndRunAutomation(String busyMessage, Runnable onDoneUi) {
		initialize();
		String busy = busyMessage == null || busyMessage.isBlank() ? "正在扫描 Mod…" : busyMessage;
		if (AiModLocalizerClient.isScanning()) {
			GUI_STATE.setMessage(busy);
			return;
		}
		rescanBusyMessage = busy;
		afterRescanUiAction = onDoneUi;
		GUI_STATE.setScanning(true);
		GUI_STATE.clearNotice();
		GUI_STATE.setMessage(busy);
		AiModLocalizerClient.rescanAsync().whenCompleteAsync((result, error) -> {
			Minecraft mc = Minecraft.getInstance();
			if (error != null || result == null) {
				String err = error == null ? "无结果"
						: (error.getCause() != null && error.getCause().getMessage() != null
						? error.getCause().getMessage() : String.valueOf(error.getMessage()));
				if (mc != null) {
					mc.execute(() -> {
						GUI_STATE.setScanning(false);
						GUI_STATE.setError("扫描失败: " + err);
						Runnable cb = afterRescanUiAction;
						afterRescanUiAction = null;
						if (cb != null) {
							cb.run();
						}
					});
				}
				return;
			}
			if (coordinator().isActive()) {
				// Y5：翻译队列运行中（每批在写 zh_cn.ai.json）→ 不并发清理，延后到队列结束后评估
				if (mc != null) {
					mc.execute(() -> {
						GUI_STATE.setScanning(false);
						GUI_STATE.setMessage("翻译任务进行中，扫描结果将在任务结束后评估…");
						deferredScan = result;
					});
				}
				return;
			}
			ScanAnalysis analysis = computeAnalysisSafe(result);
			AutomationOrchestrator.Decision d = evaluateSafe(analysis);
			if (mc != null) {
				mc.execute(() -> applyScanOutcome(mc, result, analysis, d));
			}
		}, worker());
	}

	// ------------------------------------------------------------------
	// 开发期冒烟支架（仅 AIML_GUI_SMOKE=1 生效）
	// ------------------------------------------------------------------

	private static void registerSmokeIfRequested() {
		if (!"1".equals(System.getenv("AIML_GUI_SMOKE"))) {
			return;
		}
		AiModLocalizer.LOGGER.info("[smoke] AIML_GUI_SMOKE=1, registering GUI smoke harness");
		AtomicInteger tick = new AtomicInteger();
		AtomicInteger waitTicks = new AtomicInteger();
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			boolean loading = GuiAccess.overlay(mc) != null || GuiAccess.screen(mc) == null;
			if (loading && waitTicks.incrementAndGet() < 600) {
				return;
			}
			int t = tick.incrementAndGet();
			switch (t) {
				case 2 -> {
					// R1 验收：干净状态下启动后，后台扫描完成 → 标题界面应自动补弹询问屏；这里先截一张自动弹屏证据
					if (GuiAccess.screen(mc) instanceof NewModPromptScreen) {
						GuiAccess.grabScreenshot(mc);
						AiModLocalizer.LOGGER.info("[smoke] screenshot 0: auto NewModPromptScreen at title (R1)");
					} else {
						AiModLocalizer.LOGGER.info("[smoke] no auto prompt at title yet (screen={}, pending still waiting?)",
								GuiAccess.screen(mc) == null ? "null" : GuiAccess.screen(mc).getClass().getSimpleName());
					}
				}
				case 20 -> {
					boolean ok = runAimlCommand(mc);
					if (!ok || !(GuiAccess.screen(mc) instanceof ModManagementScreen)) {
						AiModLocalizer.LOGGER.warn("[smoke] /aiml did not open ModManagementScreen (ok={}, screen={}), falling back to direct open",
								ok, GuiAccess.screen(mc));
						GuiAccess.setScreen(mc, new ModManagementScreen(null));
					}
					AiModLocalizer.LOGGER.info("[smoke] opened ModManagementScreen via /aiml (screen={})", GuiAccess.screen(mc));
				}
				case 32 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 1: ModManagementScreen");
				}
				case 40 -> {
					GuiAccess.setScreen(mc, new TranslationTaskScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] opened TranslationTaskScreen");
				}
				case 52 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 2: TranslationTaskScreen");
				}
				case 60 -> {
					GuiAccess.setScreen(mc, new AISettingsScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] opened AISettingsScreen");
				}
				case 72 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 3: AISettingsScreen");
				}
				case 80 -> {
					ScanResult sr = scanResult();
					ModInfo chosen = null;
					if (sr != null && !sr.mods().isEmpty()) {
						chosen = sr.mods().get(0);
						for (ModInfo candidate : sr.mods()) {
							if (candidate.englishKeyCount() > 0 && !ModFilters.isBuiltin(candidate)) {
								chosen = candidate;
								break;
							}
						}
					}
					if (chosen != null) {
						// Bug1 验收路径：先打开 Mod 管理页（初始化一次）→ 再打开详情（parent=该管理页实例）→ 后续 ESC 返回走 repositionElements
						ModManagementScreen mgmt = new ModManagementScreen(null);
						GuiAccess.setScreen(mc, mgmt);
						GuiAccess.setScreen(mc, new ModDetailScreen(mgmt, chosen));
						AiModLocalizer.LOGGER.info("[smoke] opened ModManagementScreen then ModDetailScreen for {}", chosen.id());
					} else {
						AiModLocalizer.LOGGER.warn("[smoke] no mods available for ModDetailScreen");
					}
				}
				case 92 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 4: ModDetailScreen");
				}
				case 96 -> {
					// Bug1 验收：在详情页按 ESC（Screen.keyPressed → onClose → switchScreen(parent)）返回同一个 Mod 管理页实例；
					// 已初始化过的屏 Screen.init 只调 repositionElements（旧代码 4 参 updateSizeAndPosition 会把列表移到屏幕外）
					Screen cur = GuiAccess.screen(mc);
					if (cur instanceof ModDetailScreen) {
						// 版本兼容：GuiAccess.pressEscape 内部按各 MC 版本构造 KeyEvent（26.4 四参 / 26.3- 三参），
						// input()=41 → Screen.keyPressed 的 ESC → onClose 分支
						GuiAccess.pressEscape(cur);
					}
					Screen back = GuiAccess.screen(mc);
					AiModLocalizer.LOGGER.info("[smoke] back-nav: after ESC from ModDetailScreen -> screen={}",
							back == null ? "null" : back.getClass().getSimpleName());
				}
				case 100 -> {
					Screen s = GuiAccess.screen(mc);
					if (s instanceof ModManagementScreen ms) {
						int visible = ms.countVisibleListRows();
						AiModLocalizer.LOGGER.info("[smoke] back-nav: ModManagementScreen visible list rows after returning = {}", visible);
						if (visible <= 0) {
							AiModLocalizer.LOGGER.error("[smoke] BUG1 REGRESSION: list has no visible rows after returning to ModManagementScreen");
						}
					} else {
						AiModLocalizer.LOGGER.warn("[smoke] back-nav check: screen is {}", s == null ? "null" : s.getClass().getSimpleName());
					}
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 4b: ModManagementScreen after returning from ModDetailScreen (ESC)");
				}
				case 108 -> {
					ScanResult sr = scanResult();
					List<ModDiffs.ModDiff> diffList = new ArrayList<>();
					if (sr != null && !sr.mods().isEmpty()) {
						ModInfo picked = null;
						for (ModInfo m : sr.mods()) {
							if (ModFilters.isBuiltin(m)) {
								continue;
							}
							ModDiffs.ModDiff d = modDiffOf(m);
							if (d.state() == ModDiffs.State.NEW || d.state() == ModDiffs.State.UPDATED) {
								picked = m;
								break;
							}
						}
						if (picked == null) {
							for (ModInfo m : sr.mods()) {
								if (!ModFilters.isBuiltin(m)) {
									picked = m;
									break;
								}
							}
						}
						if (picked != null) {
							diffList.add(modDiffOf(picked));
						}
					}
					GuiAccess.setScreen(mc, new NewModPromptScreen(new ModManagementScreen(null), diffList));
					AiModLocalizer.LOGGER.info("[smoke] opened NewModPromptScreen");
				}
				case 120 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 5: NewModPromptScreen");
				}
				case 128 -> {
					GuiAccess.setScreen(mc, new ModManagementScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] returned to ModManagementScreen (all screens switched OK)");
				}
				case 136 -> {
					GuiAccess.grabScreenshot(mc);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 6: ModManagementScreen (again)");
				}
				case 148 -> {
					AiModLocalizer.LOGGER.info("[smoke] SMOKE COMPLETE - stopping client");
					mc.stop();
				}
				default -> {
				}
			}
		});
	}

	private static boolean runAimlCommand(Minecraft mc) {
		CommandDispatcher<FabricClientCommandSource> dispatcher = clientCommands;
		if (dispatcher == null) {
			AiModLocalizer.LOGGER.info("[smoke] client command callback not fired yet (no world); verifying /aiml via fresh dispatcher");
			dispatcher = new CommandDispatcher<>();
			registerCommands(dispatcher);
		}
		FabricClientCommandSource source = (FabricClientCommandSource) Proxy.newProxyInstance(
				AimlGuiClient.class.getClassLoader(), new Class<?>[]{FabricClientCommandSource.class},
				(proxy, method, args) -> {
					switch (method.getName()) {
						case "getClient":
							return mc;
						case "sendFeedback":
							AiModLocalizer.LOGGER.info("[smoke] /aiml feedback: {}", args[0]);
							return null;
						case "sendError":
							AiModLocalizer.LOGGER.warn("[smoke] /aiml error: {}", args[0]);
							return null;
						case "attended":
							return true;
						case "toString":
							return "AimlSmokeCommandSource";
						case "hashCode":
							return System.identityHashCode(proxy);
						case "equals":
							return proxy == args[0];
						default:
							break;
					}
					Class<?> rt = method.getReturnType();
					if (rt == boolean.class) {
						return false;
					}
					if (rt == int.class) {
						return 0;
					}
					if (rt == long.class) {
						return 0L;
					}
					if (rt == double.class) {
						return 0.0;
					}
					if (rt == float.class) {
						return 0F;
					}
					if (rt == List.class || rt == Set.class || rt == java.util.Collection.class) {
						return List.of();
					}
					if (rt == java.util.stream.Stream.class) {
						return java.util.stream.Stream.empty();
					}
					return null;
				});
		try {
			int result = dispatcher.execute("aiml", source);
			AiModLocalizer.LOGGER.info("[smoke] executed client command /aiml -> result={}", result);
			return result > 0;
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.warn("[smoke] /aiml execution threw", t);
			return false;
		}
	}

	/**
	 * 注册 {@code /aiml} 客户端命令：打开 {@link ModManagementScreen}。
	 * 正常由 {@link ClientCommandRegistrationCallback} 回调触发；开发冒烟也用同一方法注册到临时分发器以验证命令本身。
	 */
	static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
		clientCommands = dispatcher;
		dispatcher.register(ClientCommands.literal("aiml").executes(c -> {
			Minecraft mc = c.getSource().getClient();
			GuiAccess.setScreen(mc, new ModManagementScreen(null));
			// R1：打开 Mod 管理页后若存在挂起询问，下一个 tick 由 tryDeliverPendingPrompt 补弹（此处仅尝试立即补弹）
			tryDeliverPendingPrompt(mc);
			return 1;
		}));
	}

	// ------------------------------------------------------------------
	// 单例访问 / 缓存读取
	// ------------------------------------------------------------------

	public static GuiState guiState() {
		return GUI_STATE;
	}

	public static CredentialStore credentialStore() {
		initialize();
		return credentialStore;
	}

	public static String apiKey() {
		return credentialStore().get(CRED_SERVICE, CRED_ACCOUNT).orElse("");
	}

	public static void saveApiKey(String key) {
		if (key != null && !key.isBlank()) {
			credentialStore().store(CRED_SERVICE, CRED_ACCOUNT, key);
		}
	}

	public static void clearApiKey() {
		credentialStore().clear(CRED_SERVICE, CRED_ACCOUNT);
	}

	public static IgnoreStore ignoreStore() {
		initialize();
		return ignoreStore;
	}

	public static AiSettingsStore settingsStore() {
		initialize();
		return settingsStore;
	}

	public static ModStateStore modStateStore() {
		initialize();
		return modStateStore;
	}

	public static AutomationOrchestrator orchestrator() {
		initialize();
		AutomationOrchestrator o = orchestrator;
		if (o == null) {
			synchronized (AimlGuiClient.class) {
				if (orchestrator == null) {
					orchestrator = new AutomationOrchestrator(ignoreStore, modStateStore,
							new AutomationOrchestrator.RemovedKeyCleaner() {
								@Override
								public int cleanupRemovedKeys(ModInfo mod, EffectiveTranslations.ModEffective eff) {
									ScanAnalysis a = lastAnalysis;
									Map<String, Set<String>> g = a != null ? a.globalEnKeys() : Map.of();
									return AimlGuiClient.cleanupRemovedKeys(mod, eff, g);
								}

								@Override
								public int cleanupRemovedKeys(ModInfo mod, EffectiveTranslations.ModEffective eff,
										Map<String, Set<String>> globalEnKeys) {
									return AimlGuiClient.cleanupRemovedKeys(mod, eff, globalEnKeys);
								}
							}, ResourcePackPublisher::publishAndActivate);
				}
				o = orchestrator;
			}
		}
		return o;
	}

	/** Y2/Y1：全局英文键并集口径的删除键清理（跳过内置 Mod / minecraft 等受保护命名空间；不动人工 zh_cn.json）。 */
	static int cleanupRemovedKeys(ModInfo mod, EffectiveTranslations.ModEffective effective,
			Map<String, Set<String>> globalEnKeysByNs) {
		if (mod == null || ModFilters.isBuiltin(mod)) {
			return 0;
		}
		TreeSet<String> allNs = new TreeSet<>();
		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns != null && ns.namespace() != null && !ModFilters.isProtectedNamespace(ns.namespace())) {
					allNs.add(ns.namespace());
				}
			}
		}
		ModStateStore guarantee = modStateStore();
		ModStateStore.ModRecord baseline = guarantee.get(mod.id()).orElse(null);
		if (baseline != null) {
			for (String ns : baseline.namespaces().keySet()) {
				if (!ModFilters.isProtectedNamespace(ns)) {
					allNs.add(ns);
				}
			}
		}
		AiTranslationStore store = new AiTranslationStore(translationsDir());
		int removed = 0;
		for (String ns : allNs) {
			Set<String> valid = globalEnKeysByNs == null ? Set.of()
					: globalEnKeysByNs.getOrDefault(ns, Set.of());
			try {
				removed += store.retainKeys(ns, valid).size();
			} catch (java.io.IOException e) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] retainKeys failed for {}/{}: {}", mod.id(), ns, e.getClass().getSimpleName());
			}
		}
		return removed;
	}

	/** 读取某 Mod 各 namespace 的机译元数据（key→英文 sourceHash），供增量规划判断 modified 键是否已对应当前英文（Y3）。 */
	static Map<String, Map<String, String>> metaHashesFor(ModInfo mod) {
		Map<String, Map<String, String>> out = new java.util.TreeMap<>();
		if (mod == null || mod.namespaces() == null) {
			return out;
		}
		AiTranslationStore store = new AiTranslationStore(translationsDir());
		for (NamespaceInfo ns : mod.namespaces()) {
			if (ns != null && ns.namespace() != null && !out.containsKey(ns.namespace())) {
				out.put(ns.namespace(), store.readSourceHashes(ns.namespace()));
			}
		}
		return out;
	}

	/** Phase 5：队列规划（在 aiml-translation-queue 后台线程执行）：有效翻译 + 基线 modified + 元数据 sidecar + force。 */
	static List<TranslationCoordinator.NamespaceJob> planJobs(ModInfo mod, boolean force) {
		if (mod == null || ModFilters.isBuiltin(mod)) {
			return List.of();
		}
		initialize();
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(translationsDir());
		ModStateStore.ModRecord baseline = modStateStore.get(mod.id()).orElse(null);
		ScanResult curScan = scanResult();
		Map<String, Set<String>> global = curScan != null ? EffectiveTranslations.globalEnKeys(curScan)
				: EffectiveTranslations.globalEnKeysOf(mod);
		EffectiveTranslations.ModEffective eff = EffectiveTranslations.forMod(mod, loaded, baseline, global);
		Set<String> modified = new TreeSet<>();
		for (Set<String> keys : ModDiffs.modifiedKeysByNamespace(mod, baseline).values()) {
			modified.addAll(keys);
		}
		return IncrementalPlanner.plan(mod, eff, modified, force, metaHashesFor(mod));
	}

	/** 后台预计算的最近扫描分析（只读缓存）；尚未完成时为 {@code null}。 */
	public static ScanAnalysis currentAnalysis() {
		return lastAnalysis;
	}

	/** 某 Mod 的 diff（优先读后台分析缓存；无缓存时兜底现算）。 */
	public static ModDiffs.ModDiff modDiffOf(ModInfo mod) {
		ScanAnalysis a = lastAnalysis;
		if (a != null) {
			ModDiffs.ModDiff d = a.diff(mod);
			if (d != null) {
				return d;
			}
		}
		initialize();
		return ModDiffs.diff(mod, modStateStore.get(mod.id()).orElse(null));
	}

	/** 某 Mod 的有效翻译（优先读后台分析缓存；无缓存返回 null，由调用方兜底）。 */
	public static EffectiveTranslations.ModEffective effectiveOf(ModInfo mod) {
		ScanAnalysis a = lastAnalysis;
		return a == null ? null : a.effective(mod);
	}

	/** 最近一次扫描结果；尚未扫描时为 {@code null}。 */
	public static ScanResult scanResult() {
		initialize();
		if (scanResult == null) {
			scanResult = AiModLocalizerClient.getLastScanResult();
		}
		return scanResult;
	}

	/** 切屏并清掉上一屏残留的提示消息（导航/返回时用；提交动作失败需保留新错误消息时不要调用它）。 */
	public static void switchScreen(Screen target) {
		GUI_STATE.clearMessage();
		Minecraft mc = Minecraft.getInstance();
		if (mc != null) {
			GuiAccess.setScreen(mc, target);
		}
	}

	// ------------------------------------------------------------------
	// 翻译任务：提交 / 暂停 / 继续 / 取消（全部经 TranslationCoordinator 队列）
	// ------------------------------------------------------------------

	public static TranslationManager translationManager() {
		initialize();
		AiSettingsStore.Settings s = settingsStore.get();
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, s.baseUrl(), apiKey(), s.model(),
				s.temperature(), s.maxTokens(), s.timeoutSeconds(), s.maxRetries(), s.batchSize(), s.concurrency());
		TranslationManager mgr = translationManager;
		if (mgr == null || lastConfig == null || !cfg.equals(lastConfig)) {
			if (mgr != null && mgr.isRunning()) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] AI settings changed while a task is running; cancelling the old task");
				mgr.cancel();
			}
			mgr = buildManager(cfg);
			translationManager = mgr;
			lastConfig = cfg;
			TRANSLATOR.setManager(mgr);
		}
		return mgr;
	}

	private static TranslationManager buildManager(AIConfig cfg) {
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider(cfg.baseUrl(), cfg.apiKey());
		return new TranslationManager(provider, cfg, TRANSLATION_CACHE);
	}

	public static boolean submitTranslation(ModInfo mod, boolean force) {
		return mod != null && submitTranslations(List.of(mod), force);
	}

	public static boolean submitTranslations(List<ModInfo> mods, boolean force) {
		initialize();
		if (mods == null || mods.isEmpty()) {
			GUI_STATE.setMessage("没有需要翻译的条目");
			return false;
		}
		List<ModInfo> withWork = new ArrayList<>();
		for (ModInfo mod : mods) {
			if (mod != null && !ModFilters.isBuiltin(mod)) {
				withWork.add(mod);
			}
		}
		if (withWork.isEmpty()) {
			GUI_STATE.setMessage("没有需要翻译的条目");
			return false;
		}
		TranslationCoordinator c = coordinator();
		if (c.isActive()) {
			GUI_STATE.setError("已有翻译任务正在运行，请先在「翻译任务」页等待完成或取消");
			return false;
		}
		// Y4：待译数检查只读后台分析缓存（渲染线程不读盘/不算哈希）；无缓存时交给队列线程规划
		ScanAnalysis a = lastAnalysis;
		if (a != null) {
			boolean allKnown = true;
			for (ModInfo m : withWork) {
				if (a.of(m.id()) == null) {
					allKnown = false;
					break;
				}
			}
			if (allKnown && a.plannedCount(withWork, force) == 0) {
				GUI_STATE.setMessage("没有需要翻译的条目");
				return false;
			}
		}
		GUI_STATE.clearMessage();
		TranslationManager mgr = translationManager();
		TRANSLATOR.setManager(mgr);
		CompletableFuture<Void> run = c.start(withWork, force, settingsStore.get().model());
		return run != null;
	}

	public static void pauseTranslation() {
		coordinator().pause();
	}

	public static void resumeTranslation() {
		coordinator().resume();
	}

	public static void cancelTranslation() {
		coordinator().cancel();
	}

	public static boolean isTranslationActive() {
		return coordinator().isActive();
	}

	private static TranslationCoordinator coordinator() {
		initialize();
		TranslationCoordinator c = coordinator;
		if (c == null) {
			synchronized (AimlGuiClient.class) {
				if (coordinator == null) {
					Path dir = translationsDir();
					AiTranslationStore store = new AiTranslationStore(dir);
					TranslationCoordinator created = new TranslationCoordinator(GUI_STATE, TRANSLATOR,
							new TranslationCoordinator.OutputSink() {
								@Override
								public int merge(String ns, Map<String, String> tr) throws Exception {
									return store.mergeAndWrite(ns, tr).totalKeys();
								}

								@Override
								public int merge(String ns, Map<String, String> tr, Map<String, String> keySourceHashes) throws Exception {
									return store.mergeAndWrite(ns, tr, keySourceHashes).totalKeys();
								}
							},
							ResourcePackPublisher::publishAndActivate,
							AimlGuiClient::planJobs);
					created.setModRunListener((finishedMod, ok) -> {
						if (ok && finishedMod != null) {
							modStateStore.markDone(finishedMod.id(), finishedMod.version(),
									ModStateStore.snapshotsOf(finishedMod), System.currentTimeMillis());
						}
					});
					coordinator = created;
				}
				c = coordinator;
			}
		}
		return c;
	}

	/** 在后台 daemon 线程执行（文件扫描 / 分析 / 网络测试连接等）。 */
	public static void runOffThread(Runnable task) {
		CompletableFuture.runAsync(task, worker());
	}

	private static ExecutorService worker() {
		ExecutorService w = worker;
		if (w == null) {
			synchronized (AimlGuiClient.class) {
				if (worker == null) {
					worker = Executors.newCachedThreadPool(r -> {
						Thread t = new Thread(r, "aiml-gui-worker");
						t.setDaemon(true);
						return t;
					});
				}
				w = worker;
			}
		}
		return w;
	}

	// ------------------------------------------------------------------
	// 初始化
	// ------------------------------------------------------------------

	private static synchronized void initialize() {
		if (initialized) {
			return;
		}
		Path dir = FabricLoader.getInstance().getConfigDir().resolve("ai_mod_localizer");
		credentialStore = FileCredentialStore.create(dir.resolve("credentials.dat"));
		ignoreStore = IgnoreStore.load(dir.resolve("ignored_mods.json"));
		settingsStore = AiSettingsStore.load(dir.resolve("ai_config.json"));
		modStateStore = ModStateStore.load(dir.resolve("mod_state.json"));
		initialized = true;
	}

	/** 把 {@link TranslationManager} 适配成 {@link TranslationCoordinator.Translator}（持有当前一轮队列使用的 manager 实例）。 */
	private static final class ManagerTranslator implements TranslationCoordinator.Translator {
		private volatile TranslationManager manager;
		private volatile Consumer<TranslationManager.BatchProgress> batchListener;

		void setManager(TranslationManager manager) {
			this.manager = manager;
			TranslationManager m = manager;
			Consumer<TranslationManager.BatchProgress> l = batchListener;
			if (m != null && l != null) {
				m.setBatchProgressListener(l::accept);
			}
			Consumer<TranslationManager.Activity> a = activityListener;
			if (m != null && a != null) {
				m.setActivityListener(a::accept);
			}
		}

		private volatile Consumer<TranslationManager.Activity> activityListener;

		@Override
		public void setActivityListener(Consumer<TranslationManager.Activity> listener) {
			this.activityListener = listener;
			TranslationManager m = manager;
			if (m != null) {
				m.setActivityListener(p -> {
					Consumer<TranslationManager.Activity> l = activityListener;
					if (l != null) {
						l.accept(p);
					}
				});
			}
		}

		@Override
		public void reset() {
			TranslationManager m = manager;
			if (m != null) {
				m.reset();
			}
		}

		@Override
		public CompletableFuture<TranslationManager.TranslateResult> translate(String modId, String namespace,
				java.util.Map<String, String> entries, boolean force) {
			TranslationManager m = manager;
			if (m == null) {
				return CompletableFuture.failedFuture(new IllegalStateException("TranslationManager 未初始化"));
			}
			return m.translate(new TranslationManager.TranslateRequest(modId, namespace, "zh_cn", entries), force);
		}

		@Override
		public void setBatchListener(Consumer<TranslationManager.BatchProgress> listener) {
			this.batchListener = listener;
			TranslationManager m = manager;
			if (m != null) {
				m.setBatchProgressListener(p -> {
					Consumer<TranslationManager.BatchProgress> l = batchListener;
					if (l != null) {
						l.accept(p);
					}
				});
			}
		}

		@Override
		public void cancel() {
			TranslationManager m = manager;
			if (m != null) {
				m.cancel();
			}
		}

		@Override
		public void pause() {
			TranslationManager m = manager;
			if (m != null) {
				m.pause();
			}
		}

		@Override
		public void resume() {
			TranslationManager m = manager;
			if (m != null) {
				m.resume();
			}
		}
	}
}
