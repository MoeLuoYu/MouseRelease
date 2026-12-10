package xyz.moeluoyu.mouserelease;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * 释放鼠标期间的隐形遮罩层。它在 Gui.screen() 探针上按上下文隐形
 * （见 GuiScreenCloakMixin：渲染/轮询上下文返回 null，MouseHandler 输入分发
 * 上下文返回真实实例），因此：
 * - 第三方 HUD 框架（如 OneConfig/EvergreenHUD 的播放器，其输入门
 *   "screen != null 才派发鼠标"）能正常收到点击与移动；
 * - Xaero/WAILA 类"有界面就不画"的 HUD 正常显示；
 * - IMBlocker 类"进菜单抓鼠"不触发（其抓取另有 InputConstants 层熔断兜底）。
 * 打开方式为直写 screen 字段 + init()（见 MouseReleaseMod#pushOverlay），
 * 避免 Gui.setScreen 的 releaseAll/stopDestroyBlock/事件重播副作用。
 * 标志照 ChatScreen 配置：非暂停、无背景变暗/模糊、全透明。
 */
public final class MouseReleaseOverlayScreen extends Screen {

	public MouseReleaseOverlayScreen() {
		super(Component.empty());
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics) {
		// 全透明：不变暗、不模糊（与 ChatScreen 一致）
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public boolean isAllowedInPortal() {
		return true;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		// 先过我们自己的 HUD 认领（热键栏/聊天文本），命中即接管
		if (event.isLeftMouse() && MouseReleaseMod.hudOwnPress(this.minecraft, (int) event.x(), (int) event.y())) {
			return true;
		}
		// 交回标准控件分发：第三方框架注入的按钮/滑块在此收到事件
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		return super.mouseReleased(event);
	}

	@Override
	public void removed() {
		MouseReleaseMod.onOverlayRemoved("removed()");
		super.removed();
	}

	@Override
	public void onClose() {
		MouseReleaseMod.onOverlayRemoved("onClose()");
		super.onClose();
	}
}
