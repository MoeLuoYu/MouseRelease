package xyz.moeluoyu.mouserelease.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import xyz.moeluoyu.mouserelease.MouseReleaseMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 自由期间的底层抓鼠熔断：IMBlocker 等模组会绕过 MouseHandler 直接调
 * InputConstants.grabMouse（不置 mouseGrabbed 标志，我们的 releaseMouse 对它无效），
 * 形成"它抓我放"的拉扯。这里在最底层直接把自由期间的一切抓取请求吞掉。
 */
@Mixin(InputConstants.class)
public abstract class InputConstantsMixin {

	@Inject(method = "grabMouse(Lcom/mojang/blaze3d/platform/Window;DD)V", at = @At("HEAD"), cancellable = true)
	private static void mouserelease$blockRawGrab(Window window, double x, double y, CallbackInfo ci) {
		if (MouseReleaseMod.isCursorFree()) {
			MouseReleaseMod.logRawGrabBlock();
			ci.cancel();
		}
	}
}
