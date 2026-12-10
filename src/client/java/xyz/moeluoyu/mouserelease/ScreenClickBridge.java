package xyz.moeluoyu.mouserelease;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/**
 * Screen.defaultHandleGameClickEvent 是 protected static，无法从模组包直接调用；
 * 用最小 Screen 子类桥接。activeScreen 传 null：HUD 场景没有宿主界面
 * （如确认链接弹窗关闭后回到无界面，符合预期）。
 */
final class ScreenClickBridge extends Screen {
	private ScreenClickBridge() {
		super(Component.empty());
	}

	static void handle(ClickEvent event, Minecraft client, Screen activeScreen) {
		defaultHandleGameClickEvent(event, client, activeScreen);
	}
}
