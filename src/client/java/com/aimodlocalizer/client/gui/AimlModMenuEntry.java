package com.aimodlocalizer.client.gui;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Mod Menu 集成入口（独立于 {@link AimlGuiClient}）。
 *
 * <p>Mod Menu 在本项目里只是开发期 {@code runtimeOnly}（另加 {@code compileOnly} 供编译）的可选依赖，不在 fabric.mod.json
 * 的 depends 里。只有 {@code fabric.mod.json} 的 {@code modmenu} entrypoint 指向本类：未安装 Mod Menu 的整合包根本不会加载
 * 这个类，因此不会出现「client entrypoint 直接 implements ModMenuApi 导致 NoClassDefFoundError」的风险。</p>
 */
public class AimlModMenuEntry implements ModMenuApi {

	/** 必须 public 无参构造（Mod Menu 通过 Fabric Loader entrypoint 反射实例化）。 */
	public AimlModMenuEntry() {
	}

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new ModManagementScreen(parent);
	}
}
