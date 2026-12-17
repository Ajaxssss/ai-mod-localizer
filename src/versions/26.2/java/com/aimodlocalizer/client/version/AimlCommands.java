package com.aimodlocalizer.client.version;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

/** 跨版本客户端命令构造（26.x 形态：Fabric API {@code ClientCommands}）。 */
public final class AimlCommands {
	private AimlCommands() { }

	public static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
		return ClientCommands.literal(name);
	}
}
