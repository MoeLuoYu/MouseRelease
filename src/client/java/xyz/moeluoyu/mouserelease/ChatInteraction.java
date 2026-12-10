package xyz.moeluoyu.mouserelease;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Style;

/**
 * HUD 聊天区命中测试与点击语义。完全复用原版 26.4 的 ActiveTextCollector 命中架构
 * （ChatScreen 点击聊天文本走的就是 captureClickableText）。
 */
public final class ChatInteraction {

	/** 返回光标 (sx,sy)（GUI 缩放坐标）下 HUD 聊天文本的 Style，未命中返回 null。 */
	public static Style styleAt(Minecraft client, int sx, int sy, boolean debug) {
		if (client.player == null) {
			return null;
		}
		ChatTextFinder finder = new ChatTextFinder(client.font, sx, sy);
		client.gui.hud.getChat().captureClickableText(
				finder,
				client.getWindow().getGuiScaledHeight(),
				client.gui.hud.getGuiTicks(),
				ChatComponent.DisplayMode.BACKGROUND);
		Style style = finder.result();
		if (debug) {
			MouseReleaseMod.LOGGER.info("[mouserelease] chat hit-test ({},{}): style={}, clickEvent={}, hoverEvent={}, insertion={}",
					sx, sy,
					style == null ? "null" : "found",
					style == null ? "-" : (style.getClickEvent() == null ? "null" : style.getClickEvent().getClass().getSimpleName()),
					style == null ? "-" : (style.getHoverEvent() == null ? "null" : style.getHoverEvent().action()),
					style == null ? "-" : String.valueOf(style.getInsertion()));
		}
		return style;
	}

	/**
	 * 点击聊天文本：
	 * - shift+有插入文本 → 打开聊天栏并插入；
	 * - clickEvent：队列展开按钮原地执行；SUGGEST 打开聊天栏预填；其余走原版执行链；
	 * - 普通文本（无 clickEvent）→ 打开聊天栏。
	 */
	public static void onClick(Style style, Minecraft client) {
		if (client.hasShiftDown() && style.getInsertion() != null) {
			MouseReleaseMod.LOGGER.info("[mouserelease] chat click -> shift-insertion");
			client.gui.openChatAndAddText(ChatComponent.ChatMethod.MESSAGE, style.getInsertion());
			return;
		}
		ClickEvent event = style.getClickEvent();
		if (event == null) {
			MouseReleaseMod.LOGGER.info("[mouserelease] chat click -> open chat (plain text)");
			client.gui.openChatScreen(ChatComponent.ChatMethod.MESSAGE);
			return;
		}
		if (event instanceof ClickEvent.Custom custom) {
			if (custom.id().equals(ChatComponent.QUEUE_EXPAND_ID)) {
				// "还有 N 条消息"按钮：原地展开一条，不打开聊天栏（复刻 ChatScreen 行为）
				MouseReleaseMod.LOGGER.info("[mouserelease] chat click -> queue expand");
				if (client.gui.chatListener().queueSize() > 0) {
					client.gui.chatListener().acceptNextDelayedMessage();
				}
				return;
			}
		}
		if (event instanceof ClickEvent.SuggestCommand suggest) {
			MouseReleaseMod.LOGGER.info("[mouserelease] chat click -> suggest: {}", suggest.command());
			client.gui.openChatAndAddText(ChatComponent.ChatMethod.MESSAGE, suggest.command());
			return;
		}
		MouseReleaseMod.LOGGER.info("[mouserelease] chat click -> bridge exec: {}", event.getClass().getSimpleName());
		ScreenClickBridge.handle(event, client, null);
	}

	private ChatInteraction() {
	}
}
