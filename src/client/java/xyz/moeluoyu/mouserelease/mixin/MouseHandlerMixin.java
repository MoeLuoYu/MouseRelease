package xyz.moeluoyu.mouserelease.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import xyz.moeluoyu.mouserelease.MouseReleaseMod;
import xyz.moeluoyu.mouserelease.MouseReleaseOverlayScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

	/**
	 * 自由期间禁止 MouseHandler 层面的重新捕获（遮罩在场时原版不会触发；
	 * 主要拦真实界面关闭路径 Gui.setScreen(null) 的自动抓鼠）。
	 */
	@Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
	private void mouserelease$blockGrab(CallbackInfo ci) {
		if (MouseReleaseMod.isCursorFree()) {
			ci.cancel();
		}
	}

	/** 手势引擎入口（早于原版分发）。 */
	@Inject(method = "onButton", at = @At("HEAD"))
	private void mouserelease$gestureButton(long window, MouseButtonInfo info, int action, CallbackInfo ci) {
		MouseReleaseMod.onButtonRaw(info, action == 1);
	}

	/** 光标坐标缓存 + 拖动/悬停跟踪。 */
	@Inject(method = "onMove", at = @At("HEAD"))
	private void mouserelease$gestureMove(long window, double xpos, double ypos, double xrel, double yrel, CallbackInfo ci) {
		MouseReleaseMod.onMoveRaw(xpos, ypos, xrel, yrel);
	}

	/**
	 * 滚轮路由第一处 screen() 读取：遮罩视作无界面 → 原版滚轮切快捷栏照常
	 * （输入上下文内 cloak 虽然放行，但这里保持"游戏优先"语义）。
	 */
	@Redirect(method = "onScroll", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;screen()Lnet/minecraft/client/gui/screens/Screen;", ordinal = 0))
	private Screen mouserelease$scrollAsNoScreen(Gui gui) {
		Screen screen = gui.screen();
		return screen instanceof MouseReleaseOverlayScreen ? null : screen;
	}

	/**
	 * Screen#mouseClicked 消费回报。遮罩场景按"游戏内点击优先"默认不作废手势
	 * （WIDGET_CONSUME_ABORTS_GAME_CLICK=true 时才交还给控件优先）。
	 */
	@Redirect(method = "onButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"))
	private boolean mouserelease$screenClick(Screen screen, MouseButtonEvent event, boolean doubleClick, long window, MouseButtonInfo info, int action) {
		boolean consumed = screen.mouseClicked(event, doubleClick);
		if (MouseReleaseMod.isCursorFree()) {
			if (info.button() == InputConstants.MOUSE_BUTTON_LEFT) {
				MouseReleaseMod.logScreenDispatchResult(screen, consumed);
				boolean overlayCtx = screen instanceof MouseReleaseOverlayScreen;
				if (consumed && (!overlayCtx || MouseReleaseMod.widgetClicksAbortGame())) {
					MouseReleaseMod.onScreenPressConsumed();
				}
			} else if (!consumed) {
				MouseReleaseMod.passthroughGameButton(info.button(), true);
			}
		}
		return consumed;
	}

	/** Screen#mouseReleased 回报（遮罩默认游戏优先；真实界面消费则不穿透）。 */
	@Redirect(method = "onButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;mouseReleased(Lnet/minecraft/client/input/MouseButtonEvent;)Z"))
	private boolean mouserelease$screenRelease(Screen screen, MouseButtonEvent event, long window, MouseButtonInfo info, int action) {
		boolean consumed = screen.mouseReleased(event);
		if (MouseReleaseMod.isCursorFree()) {
			if (info.button() == InputConstants.MOUSE_BUTTON_LEFT) {
				boolean gamePriority = screen instanceof MouseReleaseOverlayScreen
						&& !MouseReleaseMod.widgetClicksAbortGame();
				MouseReleaseMod.onScreenRelease(consumed, gamePriority);
			} else if (!consumed) {
				MouseReleaseMod.passthroughGameButton(info.button(), false);
			}
		}
		return consumed;
	}

	/** 自由模式左键：抑制原版尾部的 KeyMapping.set（改由手势引擎延迟提交）。 */
	@Redirect(method = "onButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;set(Lcom/mojang/blaze3d/platform/InputConstants$Key;Z)V"))
	private void mouserelease$gateTailSet(InputConstants.Key key, boolean pressed, long window, MouseButtonInfo info, int action) {
		if (!MouseReleaseMod.suppressVanillaTail(info.button())) {
			KeyMapping.set(key, pressed);
		}
	}

	/** 自由模式左键：抑制原版尾部的 KeyMapping.click。 */
	@Redirect(method = "onButton", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"))
	private void mouserelease$gateTailClick(InputConstants.Key key, long window, MouseButtonInfo info, int action) {
		if (!MouseReleaseMod.suppressVanillaTail(info.button())) {
			KeyMapping.click(key);
		}
	}

	/** 仅"纯拖动"手势放行原版转视角。 */
	@Redirect(method = "handleAccumulatedMovement", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MouseHandler;isMouseGrabbed()Z"))
	private boolean mouserelease$allowDragTurn(MouseHandler handler) {
		return handler.isMouseGrabbed() || MouseReleaseMod.isCameraDragActive();
	}
}
