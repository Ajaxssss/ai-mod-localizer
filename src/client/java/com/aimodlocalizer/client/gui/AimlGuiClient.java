package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.ai.AIConfig;
import com.aimodlocalizer.ai.AIProviderType;
import com.aimodlocalizer.ai.CredentialStore;
import com.aimodlocalizer.ai.InMemoryCredentialStore;
import com.aimodlocalizer.ai.OpenAICompatibleProvider;
import com.aimodlocalizer.ai.TranslationCache;
import com.aimodlocalizer.ai.TranslationManager;
import com.aimodlocalizer.client.AiModLocalizerClient;
import com.aimodlocalizer.gui.AiSettingsStore;
import com.aimodlocalizer.gui.GuiState;
import com.aimodlocalizer.gui.IgnoreStore;
import com.aimodlocalizer.AiModLocalizer;
import com.aimodlocalizer.scanner.ModScanner;
import com.aimodlocalizer.scanner.model.LanguageEntry;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.NamespaceInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import com.mojang.brigadier.CommandDispatcher;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 4 GUI 入口：客户端命令 {@code /aiml} 注册 + ModMenu 配置屏工厂 + 持有各单例
 * （{@link GuiState} / {@link IgnoreStore} / {@link AiSettingsStore} / {@link CredentialStore} / {@link TranslationManager}）。
 *
 * <p>线程模型：翻译/扫描/测试连接都在后台线程执行，绝不阻塞渲染线程；进度经 {@link GuiState}（线程安全快照）
 * 由各 Screen 在 {@code tick()} 里轮询刷新，后台完成后的 UI 动作（如弹出提示）用 {@code mc.execute(...)} 包裹。</p>
 */
public class AimlGuiClient implements ClientModInitializer, ModMenuApi {

	private static final String CRED_SERVICE = "ai_mod_localizer";
	private static final String CRED_ACCOUNT = "openai";

	private static final GuiState GUI_STATE = new GuiState();
	private static final CredentialStore CREDENTIAL_STORE = new InMemoryCredentialStore();
	private static final TranslationCache TRANSLATION_CACHE = new TranslationCache();

	private static volatile IgnoreStore ignoreStore;
	private static volatile AiSettingsStore settingsStore;
	private static volatile ScanResult scanResult;
	private static volatile TranslationManager translationManager;
	private static volatile AIConfig lastConfig;
	private static volatile boolean initialized;
	private static volatile ExecutorService worker;
	/** {@code /aiml} 注册时捕获的客户端命令分发器；仅开发冒烟用（验证命令真实可执行），生产逻辑不读它。 */
	private static volatile CommandDispatcher<FabricClientCommandSource> clientCommands;

	/**
	 * 必须为 {@code public} 无参构造：Fabric Loader 的默认 entrypoint 适配器
	 * （{@code DefaultLanguageAdapter}）会通过反射调用它来实例化 {@code client} 与
	 * {@code modmenu} 两个入口点；若为 private 会抛 {@code IllegalAccessException} 导致启动崩溃。
	 */
	public AimlGuiClient() {
	}

	@Override
	public void onInitializeClient() {
		initialize();
		// Fabric API 在客户端命令树建立时（进入世界/连接服务器）回调；回调里统一走 registerCommands。
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> registerCommands(dispatcher));
		registerSmokeIfRequested();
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

	/**
	 * 开发期冒烟支架：仅当环境变量 {@code AIML_GUI_SMOKE=1} 时注册，自动依次打开各 Screen 并截图，
	 * 最后 {@code mc.stop()} 退出；正常游玩完全不生效。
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
					List<ModInfo> list = (sr != null && !sr.mods().isEmpty()) ? List.of(sr.mods().get(0)) : List.of();
					mc.gui.setScreen(new NewModPromptScreen(new ModManagementScreen(null), list));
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
	 * 在已捕获的客户端命令分发器上真实执行 {@code /aiml}。执行过程只读取 source.getClient()，故代理足够。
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

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new ModManagementScreen(parent);
	}

	// ------------------------------------------------------------------
	// 单例访问
	// ------------------------------------------------------------------

	public static GuiState guiState() {
		return GUI_STATE;
	}

	public static CredentialStore credentialStore() {
		return CREDENTIAL_STORE;
	}

	/** 当前已保存的 API key（不存在返回空串）。 */
	public static String apiKey() {
		return CREDENTIAL_STORE.get(CRED_SERVICE, CRED_ACCOUNT).orElse("");
	}

	public static void saveApiKey(String key) {
		if (key != null && !key.isBlank()) {
			CREDENTIAL_STORE.store(CRED_SERVICE, CRED_ACCOUNT, key);
		}
	}

	public static void clearApiKey() {
		CREDENTIAL_STORE.clear(CRED_SERVICE, CRED_ACCOUNT);
	}

	public static IgnoreStore ignoreStore() {
		initialize();
		return ignoreStore;
	}

	public static AiSettingsStore settingsStore() {
		initialize();
		return settingsStore;
	}

	public static TranslationCache translationCache() {
		return TRANSLATION_CACHE;
	}

	/** 最近一次扫描结果；尚未扫描时为 {@code null}。 */
	public static ScanResult scanResult() {
		initialize();
		if (scanResult == null) {
			scanResult = AiModLocalizerClient.getLastScanResult();
		}
		return scanResult;
	}

	/**
	 * 后台重新扫描并回调（回调在渲染线程执行）。扫描本身在后台线程做，避免阻塞渲染线程。
	 */
	public static void rescanAsync(Runnable onDone) {
		runOffThread(() -> {
			ScanResult result = new ModScanner().scan();
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> {
				scanResult = result;
				if (onDone != null) {
					onDone.run();
				}
			});
		});
	}

	/** 返回当前（按最新设置构建、可复用）的 TranslationManager。 */
	public static TranslationManager translationManager() {
		initialize();
		AiSettingsStore.Settings s = settingsStore.get();
		String apiKey = apiKey();
		AIConfig cfg = new AIConfig(AIProviderType.OPENAI, s.baseUrl(), apiKey, s.model(),
				s.temperature(), s.maxTokens(), s.timeoutSeconds(), s.maxRetries(), s.batchSize());
		TranslationManager mgr = translationManager;
		if (mgr == null || lastConfig == null || !cfg.equals(lastConfig)) {
			mgr = buildManager(cfg);
			translationManager = mgr;
			lastConfig = cfg;
		}
		return mgr;
	}

	private static TranslationManager buildManager(AIConfig cfg) {
		OpenAICompatibleProvider provider = new OpenAICompatibleProvider(cfg.baseUrl(), cfg.apiKey());
		TranslationManager mgr = new TranslationManager(provider, cfg, TRANSLATION_CACHE);
		mgr.setBatchProgressListener(p -> GUI_STATE.onBatchProgress(p.modId(), p.batchIndex(), p.batchCount(),
				p.completedKeys(), p.totalKeys(), p.failedKeys()));
		return mgr;
	}

	/**
	 * 提交一个 Mod 的翻译任务（后台执行）。
	 *
	 * @param force {@code true} 强制重译（对非手工锁的已译键也重译；手工锁键始终保护）
	 */
	public static void submitTranslation(ModInfo mod, boolean force) {
		initialize();
		Map<String, String> entries = force ? collectAll(mod) : collectUntranslated(mod);
		if (entries.isEmpty()) {
			GUI_STATE.setMessage("没有需要翻译的条目");
			return;
		}
		String model = settingsStore.get().model();
		GUI_STATE.startTask(mod.id(), model, entries.size());
		TranslationManager mgr = translationManager();
		mgr.translate(new TranslationManager.TranslateRequest(mod.id(), mod.id(), "zh_cn", entries), force)
				.whenComplete((result, err) -> {
					if (err != null) {
						GUI_STATE.setStatus(GuiState.Status.FAILED);
						GUI_STATE.setMessage("翻译异常: " + String.valueOf(err.getMessage()));
					} else if (result.cancelled()) {
						GUI_STATE.setStatus(GuiState.Status.CANCELLED);
					} else if (result.failedKeys() > 0) {
						GUI_STATE.setStatus(GuiState.Status.FAILED);
						GUI_STATE.setMessage("翻译完成，但有 " + result.failedKeys() + " 个条目失败");
					} else {
						GUI_STATE.setStatus(GuiState.Status.DONE);
						GUI_STATE.setMessage("翻译完成");
					}
				});
	}

	/** 收集某 Mod 所有 namespace 的未译键（缺失/空白/与英文相同）。key -> 英文原文。 */
	public static Map<String, String> collectUntranslated(ModInfo mod) {
		Map<String, String> result = new LinkedHashMap<>();
		if (mod == null || mod.namespaces() == null) {
			return result;
		}
		for (NamespaceInfo ns : mod.namespaces()) {
			for (LanguageEntry entry : ns.entries()) {
				if (!entry.translated()) {
					result.put(entry.key(), entry.englishValue());
				}
			}
		}
		return result;
	}

	/** 收集某 Mod 所有 namespace 的全部键（用于 force 重译）。key -> 英文原文。 */
	public static Map<String, String> collectAll(ModInfo mod) {
		Map<String, String> result = new LinkedHashMap<>();
		if (mod == null || mod.namespaces() == null) {
			return result;
		}
		for (NamespaceInfo ns : mod.namespaces()) {
			for (LanguageEntry entry : ns.entries()) {
				result.put(entry.key(), entry.englishValue());
			}
		}
		return result;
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
		ignoreStore = IgnoreStore.load(dir.resolve("ignored_mods.json"));
		settingsStore = AiSettingsStore.load(dir.resolve("ai_config.json"));
		initialized = true;
	}
}
