package com.aimodlocalizer.client.version;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** 跨版本客户端命令构造（legacy 1.21.11 形态：Fabric API {@code ClientCommandManager}，无 {@code ClientCommands}）。 */
public final class AimlCommands {
	private AimlCommands() { }

	public static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
		return ClientCommandManager.literal(name);
	}
}
