package xyz.moeluoyu.mouserelease;

import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import org.joml.Vector2i;
import org.joml.Vector2ic;

/**
 * 聊天 tooltip 定位器：优先放在光标上方，且底边不得越过"最新一条聊天消息的底边"
 * （原版 HUD 聊天块底部 = 屏幕高 - 40，即必须向上避让，绝不压住聊天文字下方区域/热键栏）。
 */
public final class ChatAvoidingTooltipPositioner implements ClientTooltipPositioner {
	public static final ClientTooltipPositioner INSTANCE = new ChatAvoidingTooltipPositioner();

	/** 与原版 ChatComponent 的聊天块底部偏移一致 */
	private static final int CHAT_BOTTOM_MARGIN = 40;

	@Override
	public Vector2ic positionTooltip(int screenWidth, int screenHeight, int mouseX, int mouseY, int tooltipWidth, int tooltipHeight) {
		int boundary = screenHeight - CHAT_BOTTOM_MARGIN;

		// 默认放光标上方（间距 6px）
		int x = mouseX + 12;
		int y = mouseY - tooltipHeight - 6;

		// 底边硬性不越过最新一条消息的底边：向下越界则整体上移
		if (y + tooltipHeight > boundary) {
			y = boundary - tooltipHeight;
		}
		// 右侧越界收回（与原版 DefaultTooltipPositioner 同风格的回退）
		if (x + tooltipWidth > screenWidth) {
			x = Math.max(mouseX - tooltipWidth - 12, 4);
		}
		// 顶部贴屏幕（聊天很多时 tooltip 可能高过可用空间）
		if (y < 4) {
			y = 4;
		}
		return new Vector2i(x, y);
	}
}
