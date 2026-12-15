package com.aimodlocalizer.client.gui;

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
import com.aimodlocalizer.gui.ModStateStore;
import com.aimodlocalizer.gui.TranslationCoordinator;
import com.aimodlocalizer.pack.ResourcePackPublisher;
import com.aimodlocalizer.pack.TranslationInputLoader;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.client.gui.screens.TitleScreen;
import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Phase 4 GUI 入口（client entrypoint）：注册客户端命令 {@code /aiml}，并持有各单例
 * （{@link GuiState} / {@link IgnoreStore} / {@link AiSettingsStore} / {@link CredentialStore} / {@link TranslationManager} /
 * {@link TranslationCoordinator}）。
 *
 * <p><b>不再实现 {@code ModMenuApi}</b>：ModMenu 是仅开发期 runtimeOnly 的可选依赖，若本类直接 implements ModMenuApi，
 * 在未安装 ModMenu 的整合包里加载 client entrypoint 时就可能抛 {@code NoClassDefFoundError}。ModMenu 入口已拆到独立类
 * {@link AimlModMenuEntry}（只有 fabric.mod.json 的 {@code modmenu} entrypoint 指向它，无 ModMenu 时不会被加载）。</p>
 *
 * <h2>任务执行模型（R2/R3 返工后）</h2>
 * <ul>
 *   <li>所有翻译提交统一进入 {@link TranslationCoordinator} 的<b>顺序队列</b>（后台 daemon 线程 {@code aiml-translation-queue}）；</li>
 *   <li>单 Mod 多 namespace：按 {@code NamespaceInfo.namespace()} 逐个请求（不再拿 modId 当 namespace），
 *       每个 namespace 完成后把 {@code TranslateResult.translations()} 合并写入
 *       {@code <configDir>/ai_mod_localizer/translations/<namespace>/zh_cn.ai.json}，再调用
 *       {@link ResourcePackPublisher#publishAndActivate()} 发布/启用/重载资源包；</li>
 *   <li>多 Mod：队列按序逐个执行，{@link GuiState} 展示当前 Mod 的聚合进度（总条目 = 所有 namespace 条目之和）；
 *       取消会取消当前 manager 并停止队列，后续 namespace/Mod 不再提交；</li>
 *   <li>界面所有后台完成后的 UI 动作都用 {@code mc.execute(...)} 包裹，绝不在渲染线程等待网络。</li>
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
	private static volatile TranslationManager translationManager;
	private static volatile AIConfig lastConfig;
	private static volatile TranslationCoordinator coordinator;
	private static volatile boolean initialized;
	private static volatile ExecutorService worker;
	/** {@code /aiml} 注册时捕获的客户端命令分发器；仅开发冒烟用（验证命令真实可执行），生产逻辑不读它。 */
	private static volatile CommandDispatcher<FabricClientCommandSource> clientCommands;
	private static final ManagerTranslator TRANSLATOR = new ManagerTranslator();

	/**
	 * 必须为 {@code public} 无参构造：Fabric Loader 的默认 entrypoint 适配器（{@code DefaultLanguageAdapter}）
	 * 会通过反射调用它来实例化 {@code client} entrypoint；若为 private 会抛 {@code IllegalAccessException} 导致启动崩溃。
	 */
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
		// Phase 5：CLIENT_STARTED 后（扫描已在后台线程跑）自动检测新 Mod / 有更新的旧 Mod 并按自动化模式分流
		try {
			ClientLifecycleEvents.CLIENT_STARTED.register(mc -> {
				AiModLocalizerClient.getScanFuture().whenComplete((result, error) -> {
					if (error != null || result == null) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] startup scan unavailable for automation: {}",
								error == null ? "null result" : error.getClass().getSimpleName());
						return;
					}
					scanResult = result;
					try {
						mc.execute(() -> runAutomation(mc, result));
					} catch (Throwable t) {
						AiModLocalizer.LOGGER.warn("[AI Mod Localizer] automation scheduling failed: {}", t.getClass().getSimpleName());
					}
				});
			});
		} catch (Throwable t) {
			AiModLocalizer.LOGGER.error("[AI Mod Localizer] failed to register automation lifecycle hook", t);
		}
		registerSmokeIfRequested();
	}

	/** 翻译输入目录 {@code config/ai_mod_localizer/translations}。 */
	static Path translationsDir() {
		return FabricLoader.getInstance().getConfigDir().resolve("ai_mod_localizer").resolve("translations");
	}

	/** 评估当前扫描并按自动化模式分流（启动自动检测与手动「重新扫描」共用同一入口）。 */
	public static void runAutomation(Minecraft mc, ScanResult scan) {
		if (mc == null || scan == null) {
			return;
		}
		initialize();
		AutomationOrchestrator orch = orchestrator();
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(translationsDir());
		AutomationMode mode = settingsStore.get().automationMode();
		boolean hasKey = !apiKey().isEmpty();
		boolean queueActive = coordinator().isActive();
		Screen current = mc.gui.screen();
		boolean canPrompt = current == null || current instanceof TitleScreen || current instanceof ModManagementScreen;
		AutomationOrchestrator.Decision d = orch.evaluate(scan, loaded, mode, hasKey, queueActive, canPrompt,
				System.currentTimeMillis());
		for (String n : d.notices()) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | {}", n);
		}
		if (d.seededDone() > 0) {
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | seeded {} already-translated new mod(s) as done", d.seededDone());
		}
		if (d.prompt() && !d.promptMods().isEmpty()) {
			GUI_STATE.clearNotice();
			mc.gui.setScreen(new NewModPromptScreen(current, d.promptMods(), 0));
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | prompt shown for {} mod(s) (mode=ASK)", d.promptMods().size());
			return;
		}
		if (d.autoTranslate() && !d.autoTranslateMods().isEmpty()) {
			GUI_STATE.clearNotice();
			boolean started = submitTranslations(d.autoTranslateMods(), false);
			if (!started) {
				GUI_STATE.setNotice("自动翻译未能启动: " + GUI_STATE.message());
			}
			AiModLocalizer.LOGGER.info("[AI Mod Localizer] automation | auto-translate started={} mods={}", started, d.autoTranslateMods().size());
			return;
		}
		if (d.notifyOnly() && !d.noticeMessage().isEmpty()) {
			GUI_STATE.setNotice(d.noticeMessage());
		} else if (!d.notices().isEmpty()) {
			String joined = String.join("；", d.notices());
			GUI_STATE.setNotice(ModListEntry.trimWithEllipsis(mc.font, joined, Math.max(120, mc.getWindow().getGuiScaledWidth() - 24)));
		}
	}

	/** 手动「重新扫描」：后台线程重扫，完成回到主线程后刷新缓存并跑同一套自动化评估。 */
	public static void rescanAndRunAutomation() {
		initialize();
		if (AiModLocalizerClient.isScanning()) {
			GUI_STATE.setMessage("正在扫描 Mod…");
			return;
		}
		GUI_STATE.setScanning(true);
		GUI_STATE.setMessage("正在扫描 Mod…");
		AiModLocalizerClient.rescanAsync().whenComplete((result, error) -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc == null) {
				GUI_STATE.setScanning(false);
				return;
			}
			mc.execute(() -> {
				GUI_STATE.setScanning(false);
				if (error != null) {
					GUI_STATE.setError("扫描失败: " + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage()));
					return;
				}
				if (result == null) {
					GUI_STATE.setError("扫描失败: 无结果");
					return;
				}
				scanResult = result;
				runAutomation(mc, result);
				if (GUI_STATE.message().equals("正在扫描 Mod…")) {
					GUI_STATE.clearMessage();
				}
			});
		});
	}

	/**
	 * 注册 {@code /aiml} 客户端命令：打开 {@link ModManagementScreen}。
	 * 正常由 {@link ClientCommandRegistrationCallback} 回调触发；开发冒烟也用同一方法注册到临时分发器以验证命令本身。
	 */
	static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
		clientCommands = dispatcher;
		dispatcher.register(ClientCommands.literal("aiml").executes(c -> {
			Minecraft mc = c.getSource().getClient();
			mc.gui.setScreen(new ModManagementScreen(null));
			return 1;
		}));
	}

	// ------------------------------------------------------------------
	// 开发期冒烟支架（仅 AIML_GUI_SMOKE=1 生效）
	// ------------------------------------------------------------------

	/**
	 * 开发期冒烟支架：仅当环境变量 {@code AIML_GUI_SMOKE=1} 时注册，等待启动加载覆盖层消失后自动依次打开各 Screen 并截图，
	 * 首个界面通过真实执行 {@code /aiml} 打开，最后 {@code mc.stop()} 退出；正常游玩完全不生效。
	 */
	private static void registerSmokeIfRequested() {
		if (!"1".equals(System.getenv("AIML_GUI_SMOKE"))) {
			return;
		}
		AiModLocalizer.LOGGER.info("[smoke] AIML_GUI_SMOKE=1, registering GUI smoke harness");
		AtomicInteger tick = new AtomicInteger();
		AtomicInteger waitTicks = new AtomicInteger();
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			// 等待启动加载覆盖层（Mojang 标志）消失再开始，否则截图会被覆盖层遮挡；最多等 30s 兜底强行开始。
			boolean loading = mc.gui.overlay() != null || mc.gui.screen() == null;
			if (loading && waitTicks.incrementAndGet() < 600) {
				return;
			}
			int t = tick.incrementAndGet();
			switch (t) {
				case 20 -> {
					// 通过真实客户端命令分发器执行 /aiml，验证命令注册 + 打开主界面整条链路
					boolean ok = runAimlCommand(mc);
					if (!ok || !(mc.gui.screen() instanceof ModManagementScreen)) {
						AiModLocalizer.LOGGER.warn("[smoke] /aiml did not open ModManagementScreen (ok={}, screen={}), falling back to direct open",
								ok, mc.gui.screen());
						mc.gui.setScreen(new ModManagementScreen(null));
					}
					AiModLocalizer.LOGGER.info("[smoke] opened ModManagementScreen via /aiml (screen={})", mc.gui.screen());
				}
				case 32 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 1: ModManagementScreen");
				}
				case 40 -> {
					mc.gui.setScreen(new TranslationTaskScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] opened TranslationTaskScreen");
				}
				case 52 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 2: TranslationTaskScreen");
				}
				case 60 -> {
					mc.gui.setScreen(new AISettingsScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] opened AISettingsScreen");
				}
				case 72 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 3: AISettingsScreen");
				}
				case 80 -> {
					ScanResult sr = scanResult();
					if (sr != null && !sr.mods().isEmpty()) {
						ModInfo chosen = sr.mods().get(0);
						for (ModInfo candidate : sr.mods()) {
							if (candidate.englishKeyCount() > 0) {
								chosen = candidate;
								break;
							}
						}
						mc.gui.setScreen(new ModDetailScreen(null, chosen));
						AiModLocalizer.LOGGER.info("[smoke] opened ModDetailScreen for {}", chosen.id());
					} else {
						AiModLocalizer.LOGGER.warn("[smoke] no mods available for ModDetailScreen");
					}
				}
				case 92 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 4: ModDetailScreen");
				}
				case 100 -> {
					ScanResult sr = scanResult();
					List<ModDiffs.ModDiff> diffList = new ArrayList<>();
					if (sr != null && !sr.mods().isEmpty()) {
						ModInfo picked = sr.mods().get(0);
						for (ModInfo m : sr.mods()) {
							ModDiffs.ModDiff d = modDiffOf(m);
							if (d.state() == ModDiffs.State.NEW || d.state() == ModDiffs.State.UPDATED) {
								picked = m;
								break;
							}
						}
						diffList.add(modDiffOf(picked));
					}
					mc.gui.setScreen(new NewModPromptScreen(new ModManagementScreen(null), diffList, 0));
					AiModLocalizer.LOGGER.info("[smoke] opened NewModPromptScreen");
				}
				case 112 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 5: NewModPromptScreen");
				}
				case 120 -> {
					mc.gui.setScreen(new ModManagementScreen(null));
					AiModLocalizer.LOGGER.info("[smoke] returned to ModManagementScreen (all screens switched OK)");
				}
				case 128 -> {
					Screenshot.grab(mc, false);
					AiModLocalizer.LOGGER.info("[smoke] screenshot 6: ModManagementScreen (again)");
				}
				case 140 -> {
					AiModLocalizer.LOGGER.info("[smoke] SMOKE COMPLETE - stopping client");
					mc.stop();
				}
				default -> {
				}
			}
		});
	}

	/**
	 * 开发冒烟辅助：用动态代理构造一个最小 {@link FabricClientCommandSource}（仅 {@code getClient} 有实际值），
	 * 在已捕获（或新建并现场注册）的客户端命令分发器上真实执行 {@code /aiml}。执行过程只读取 source.getClient()，故代理足够。
	 */
	private static boolean runAimlCommand(Minecraft mc) {
		CommandDispatcher<FabricClientCommandSource> dispatcher = clientCommands;
		if (dispatcher == null) {
			// 标题界面尚未进入世界，Fabric 的 ClientCommandRegistrationCallback 还没回调（进世界才建立命令树）；
			// 这里用同一 registerCommands 注册到临时分发器，验证 /aiml 命令注册与执行逻辑本身。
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

	// ------------------------------------------------------------------
	// 单例访问
	// ------------------------------------------------------------------

	public static GuiState guiState() {
		return GUI_STATE;
	}

	/** P7：凭据存储（Windows 上为 DPAPI 加密落盘的 {@link FileCredentialStore}，否则降级内存实现）。 */
	public static CredentialStore credentialStore() {
		initialize();
		return credentialStore;
	}

	/** 当前已保存的 API key（不存在返回空串）。 */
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

	/** M2：Mod 状态档案（本机持久化）。 */
	public static ModStateStore modStateStore() {
		initialize();
		return modStateStore;
	}

	/** Phase 5 自动化编排器（P1 本次跳过集合 / 决策去重 / 删除键清理钩子）。 */
	public static AutomationOrchestrator orchestrator() {
		initialize();
		AutomationOrchestrator o = orchestrator;
		if (o == null) {
			synchronized (AimlGuiClient.class) {
				if (orchestrator == null) {
					orchestrator = new AutomationOrchestrator(ignoreStore, modStateStore,
							AimlGuiClient::cleanupRemovedKeys, ResourcePackPublisher::publishAndActivate);
				}
				o = orchestrator;
			}
		}
		return o;
	}

	/**
	 * 删除键清理（P5）：对 Mod 当前与基线中的全部 namespace，把 {@code zh_cn.ai.json} 中不在当前英文键全集里的机译删掉
	 * （{@code retainKeys} 只保留交集、不新增不覆盖）；人工 {@code zh_cn.json} 绝不改动。返回移除的机译键数。
	 */
	static int cleanupRemovedKeys(ModInfo mod, EffectiveTranslations.ModEffective effective) {
		if (mod == null) {
			return 0;
		}
		java.util.Map<String, java.util.Set<String>> validByNs = new java.util.TreeMap<>();
		if (mod.namespaces() != null) {
			for (NamespaceInfo ns : mod.namespaces()) {
				if (ns == null || ns.namespace() == null) {
					continue;
				}
				java.util.Set<String> keys = new java.util.TreeSet<>();
				for (com.aimodlocalizer.scanner.model.LanguageEntry e : ns.entries()) {
					keys.add(e.key());
				}
				validByNs.put(ns.namespace(), keys);
			}
		}
		ModStateStore.ModRecord baseline = modStateStore.get(mod.id()).orElse(null);
		java.util.Set<String> allNs = new java.util.TreeSet<>(validByNs.keySet());
		if (baseline != null) {
			allNs.addAll(baseline.namespaces().keySet());
		}
		AiTranslationStore store = new AiTranslationStore(translationsDir());
		int removed = 0;
		for (String ns : allNs) {
			try {
				removed += store.retainKeys(ns, validByNs.getOrDefault(ns, java.util.Set.of())).size();
			} catch (java.io.IOException e) {
				AiModLocalizer.LOGGER.warn("[AI Mod Localizer] retainKeys failed for {}/{}: {}", mod.id(), ns, e.getClass().getSimpleName());
			}
		}
		return removed;
	}

	/** Phase 5 增量规划：有效翻译（人工/jar/generated）+ 基线 modified 键 + force 语义；见 {@link IncrementalPlanner}。 */
	static List<TranslationCoordinator.NamespaceJob> planJobs(ModInfo mod, boolean force) {
		if (mod == null) {
			return List.of();
		}
		initialize();
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(translationsDir());
		ModStateStore.ModRecord baseline = modStateStore.get(mod.id()).orElse(null);
		EffectiveTranslations.ModEffective eff = EffectiveTranslations.forMod(mod, loaded, baseline);
		java.util.Set<String> modified = new java.util.TreeSet<>();
		for (java.util.Set<String> keys : ModDiffs.modifiedKeysByNamespace(mod, baseline).values()) {
			modified.addAll(keys);
		}
		return IncrementalPlanner.plan(mod, eff, modified, force);
	}

	/** 某 Mod 当前（相对状态基线）的差异（GUI 列表/详情用；不修改状态）。 */
	public static ModDiffs.ModDiff modDiffOf(ModInfo mod) {
		initialize();
		ModStateStore.ModRecord baseline = modStateStore.get(mod.id()).orElse(null);
		return ModDiffs.diff(mod, baseline);
	}

	/** 对当前扫描结果计算每个 Mod 的有效翻译（覆盖人工 zh_cn.json 与机译 ai.json）。 */
	public static java.util.Map<String, EffectiveTranslations.ModEffective> effectiveMap(ScanResult scan) {
		initialize();
		TranslationInputLoader.LoadResult loaded = new TranslationInputLoader().load(translationsDir());
		return EffectiveTranslations.forScan(scan, loaded, modStateStore);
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
			mc.gui.setScreen(target);
		}
	}

	// ------------------------------------------------------------------
	// 翻译任务：提交 / 暂停 / 继续 / 取消（全部经 TranslationCoordinator 队列）
	// ------------------------------------------------------------------

	/**
	 * 按当前（最新）设置构建可复用的 TranslationManager。若设置已变更且旧 manager 仍在跑任务，
	 * 先取消旧任务（其 future 以 cancelled 结束 → 协调器停止队列），避免出现「任务挂在旧 manager 上失联」。
	 */
	public static TranslationManager translationManager() {
		initialize();
		AiSettingsStore.Settings s = settingsStore.get();
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, s.baseUrl(), apiKey(), s.model(),
				s.temperature(), s.maxTokens(), s.timeoutSeconds(), s.maxRetries(), s.batchSize());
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

	/**
	 * 提交单个 Mod 的翻译任务（进入顺序队列，后台执行）。
	 *
	 * @param force {@code true} 强制重译（非手工锁的已译键也重译；手工锁键始终保护）
	 * @return {@code true} 已入队；{@code false} 没有可译条目或已有任务在运行（界面消息已说明原因）
	 */
	public static boolean submitTranslation(ModInfo mod, boolean force) {
		return mod != null && submitTranslations(List.of(mod), force);
	}

	/**
	 * 提交一批 Mod 的翻译任务：按列表顺序逐个执行（多 Mod 排队），同一时刻只允许一个队列。
	 *
	 * @return 是否成功启动队列
	 */
	public static boolean submitTranslations(List<ModInfo> mods, boolean force) {
		initialize();
		if (mods == null || mods.isEmpty()) {
			GUI_STATE.setMessage("没有需要翻译的条目");
			return false;
		}
		List<ModInfo> withWork = new ArrayList<>();
		for (ModInfo mod : mods) {
			if (mod != null) {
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
		// 增量口径：没有待译/变更键（或全被人工/jar 保护）→ 不入队，不花钱
		if (c.countPlannedEntries(withWork, force) == 0) {
			GUI_STATE.setMessage("没有需要翻译的条目");
			return false;
		}
		GUI_STATE.clearMessage();
		TranslationManager mgr = translationManager();
		TRANSLATOR.setManager(mgr);
		CompletableFuture<Void> run = c.start(withWork, force, settingsStore.get().model());
		return run != null;
	}

	/** 暂停当前翻译任务（当前批次结束后生效）。 */
	public static void pauseTranslation() {
		coordinator().pause();
	}

	/** 继续被暂停的翻译任务。 */
	public static void resumeTranslation() {
		coordinator().resume();
	}

	/** 取消当前翻译任务并停止后续队列；已成功写出的部分译文保留。 */
	public static void cancelTranslation() {
		coordinator().cancel();
	}

	/** 当前是否有翻译队列在运行。 */
	public static boolean isTranslationActive() {
		return coordinator().isActive();
	}

	private static TranslationCoordinator coordinator() {
		initialize();
		TranslationCoordinator c = coordinator;
		if (c == null) {
			synchronized (AimlGuiClient.class) {
				if (coordinator == null) {
					Path translationsDir = translationsDir();
					AiTranslationStore store = new AiTranslationStore(translationsDir);
					TranslationCoordinator created = new TranslationCoordinator(GUI_STATE, TRANSLATOR,
							(ns, tr) -> store.mergeAndWrite(ns, tr).totalKeys(),
							ResourcePackPublisher::publishAndActivate,
							AimlGuiClient::planJobs);
					// 队列完成每个 Mod（无失败/取消/写盘错误）即 markDone 基线：下次启动不再询问/重译已完成部分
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

	/** 在后台 daemon 线程执行（文件扫描 / 网络测试连接等）。 */
	public static void runOffThread(Runnable task) {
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
		CompletableFuture.runAsync(task, w);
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

	/**
	 * 把 {@link TranslationManager} 适配成 {@link TranslationCoordinator.Translator}。
	 * 持有当前一轮队列使用的 manager 实例（设置变更重建 manager 时旧实例会被取消，协调器据此停止队列）。
	 */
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
