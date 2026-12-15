package com.aimodlocalizer.client.gui;

import com.aimodlocalizer.client.version.GuiAccess;

import com.aimodlocalizer.client.version.GuiCompat;
import com.aimodlocalizer.client.version.VersionSelectionEntry;
import com.aimodlocalizer.gui.AutomationOrchestrator;
import com.aimodlocalizer.scanner.model.ModInfo;
import com.aimodlocalizer.scanner.model.ScanResult;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ContainerObjectSelectionList;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import com.aimodlocalizer.client.version.AimlScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * M6/N5：忽略名单可视化管理页（分「本次跳过（内存，不落盘）」+「永久忽略（落盘）」两段）。
 *
 * <p>每行提供「取消忽略」（{@code ignoreStore.unignore} 并清掉内存跳过）与「重新检查」
 * （只对单个 Mod 重跑扫描 + 自动化评估，<b>不解除忽略</b>——P4）。</p>
 */
public class IgnoredModsScreen extends AimlScreen {

	private final ModManagementScreen parent;
	private IgnoreList list;

	public IgnoredModsScreen(ModManagementScreen parent) {
		super(Component.literal("忽略名单"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		addRenderableWidget(Button.builder(Component.literal("返回"), b -> onClose())
				.bounds(width - 60, 8, 52, 20).build());
		addRenderableWidget(Button.builder(Component.literal("全部重新检查"), b -> AimlGuiClient.rescanAndRunAutomation(
						"正在重新检查…", () -> {
							if (GuiAccess.screen(minecraft) == this) {
								rebuildList();
								AimlGuiClient.guiState().setMessage("全部重新检查完成（不解除忽略状态）");
							}
						}))
				.bounds(8, 8, 100, 20).build());
		this.list = new IgnoreList(minecraft, width, height, 34, 24);
		rebuildList();
		addRenderableWidget(list);
	}

	/**
	 * 窗口缩放时重新布局。26.4 必须用 3 参 {@code updateSizeAndPosition(width, height, y)}（旧 4 参会被解释为 (w,h,x,y) 把列表移出屏幕）；
	 * 「返回」「全部重新检查」两个按钮按新宽度重新定位。
	 */
	@Override
	protected void repositionElements() {
		if (list != null) {
			list.updateSizeAndPosition(width, height, 34);
		}
		int idx = 0;
		for (var child : children()) {
			if (child instanceof Button b && b.getY() == 8) {
				if (idx == 0) {
					b.setX(width - 60);
					b.setWidth(52);
				} else if (idx == 1) {
					b.setX(8);
					b.setWidth(100);
				}
				b.setHeight(20);
				idx++;
			}
		}
	}

	private void rebuildList() {
		List<Row> rows = new ArrayList<>();
		Set<String> session = new TreeSet<>(AimlGuiClient.orchestrator().sessionSkipped());
		Set<String> permanent = new TreeSet<>(AimlGuiClient.ignoreStore().permanentIgnored());
		ScanResult sr = AimlGuiClient.scanResult();
		Map<String, String> names = new HashMap<>();
		if (sr != null && sr.mods() != null) {
			for (ModInfo m : sr.mods()) {
				if (m != null) {
					names.put(m.id(), m.name());
				}
			}
		}
		// 两段：内存型「本次跳过」在前，永久忽略在后
		rows.add(Row.section("本次跳过（仅内存，重启后失效再询问）"));
		if (session.isEmpty()) {
			rows.add(Row.empty("（无）"));
		} else {
			for (String id : session) {
				rows.add(Row.mod(id, names.getOrDefault(id, id), false));
			}
		}
		rows.add(Row.section("永久忽略（已落盘 ignored_mods.json）"));
		if (permanent.isEmpty()) {
			rows.add(Row.empty("（无）"));
		} else {
			for (String id : permanent) {
				rows.add(Row.mod(id, names.getOrDefault(id, id), true));
			}
		}
		list.replaceEntries(rows.stream().map(r -> new RowEntry(r)).toList());
	}

	@Override
	protected void renderContent(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		g.centeredText(font, title, width / 2, 12, 0xFFFFFFFF);
		String msg = AimlGuiClient.guiState().message();
		if (!msg.isEmpty()) {
			g.centeredText(font, Component.literal(ModListEntry.trimWithEllipsis(font, msg, Math.max(80, width - 24))),
					width / 2, 23, AimlGuiClient.guiState().isErrorMessage() ? 0xFFFF5555 : 0xFFFFFF55);
		}
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return true;
	}

	@Override
	public void onClose() {
		AimlGuiClient.switchScreen(parent);
	}

	/** 列表行模型（section / empty / mod）。 */
	record Row(int kind, String modId, String label, boolean permanent) {
		static Row section(String label) {
			return new Row(0, "", label, false);
		}

		static Row empty(String label) {
			return new Row(1, "", label, false);
		}

		static Row mod(String id, String name, boolean permanent) {
			return new Row(2, id, name + " (" + id + ")", permanent);
		}
	}

	private final class RowEntry extends VersionSelectionEntry<RowEntry> {
		private final Row row;
		private final Button unignoreButton;
		private final Button recheckButton;

		RowEntry(Row row) {
			this.row = row;
			this.unignoreButton = Button.builder(Component.literal("取消忽略"), b -> unignore(row).run()).build();
			this.recheckButton = Button.builder(Component.literal("重新检查"), b -> recheck(row).run()).build();
			unignoreButton.setWidth(56);
			unignoreButton.setHeight(18);
			recheckButton.setWidth(56);
			recheckButton.setHeight(18);
		}

		@Override
		public List<? extends GuiEventListener> children() {
			return row.kind() == 2 ? List.of(unignoreButton, recheckButton) : List.of();
		}

		@Override
		public List<? extends NarratableEntry> narratables() {
			return row.kind() == 2 ? List.of(unignoreButton, recheckButton) : List.of();
		}

		@Override
		protected void renderEntry(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float partialTick) {
			Font font = getFont();
			int x = getContentX();
			int y = getContentY();
			int right = getContentRight();
			switch (row.kind()) {
				case 0 -> g.text(font, row.label(), x, y + 4, 0xFFFFFF55);
				case 1 -> g.text(font, row.label(), x + 8, y + 4, 0xFF888888);
				default -> {
					int textMax = Math.max(40, right - 2 * 56 - 2 - x - 6);
					g.text(font, ModListEntry.trimWithEllipsis(font, row.label(), textMax), x, y + 5, 0xFFFFFFFF);
					unignoreButton.setX(right - 2 * 56 - 2);
					unignoreButton.setY(y + 2);
					recheckButton.setX(right - 56);
					recheckButton.setY(y + 2);
					GuiCompat.renderWidget(unignoreButton, g, mouseX, mouseY, partialTick);
					GuiCompat.renderWidget(recheckButton, g, mouseX, mouseY, partialTick);
				}
			}
		}

		private Font getFont() {
			return IgnoredModsScreen.this.font;
		}

		private Runnable unignore(Row row) {
			return () -> {
				// P4：「重新检查」不解除忽略；但「取消忽略」是可反悔入口，移除内存跳过与永久忽略并刷新
				AimlGuiClient.ignoreStore().unignore(row.modId());
				AimlGuiClient.orchestrator().clearSessionSkipped(row.modId());
				AimlGuiClient.guiState().setMessage("已取消忽略 " + row.modId() + "（下次处理时重新纳入）");
				rebuildList();
			};
		}

		private Runnable recheck(Row row) {
			return () -> {
				// P4/Y6：先显示「正在重新检查…」，后台重扫+评估完成后回调重建列表并显示完成提示（被忽略 Mod 仍被编排器跳过，不解除忽略）
				final String checkedId = row.modId();
				AimlGuiClient.rescanAndRunAutomation("正在重新检查 " + checkedId + "…", () -> {
					Minecraft mc = Minecraft.getInstance();
					if (GuiAccess.screen(mc) == IgnoredModsScreen.this) {
						rebuildList();
						AimlGuiClient.guiState().setMessage("重新检查完成 " + checkedId + "（不解除忽略状态）");
					}
				});
			};
		}
	}

	private class IgnoreList extends ContainerObjectSelectionList<RowEntry> {
		IgnoreList(Minecraft minecraft, int width, int height, int y, int itemHeight) {
			super(minecraft, width, height, y, itemHeight);
		}

		@Override
		public int getRowWidth() {
			return Math.max(220, IgnoredModsScreen.this.width - 36);
		}
	}
}
