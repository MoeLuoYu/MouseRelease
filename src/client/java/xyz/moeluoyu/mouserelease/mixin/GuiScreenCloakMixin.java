package xyz.moeluoyu.mouserelease.mixin;

import xyz.moeluoyu.mouserelease.MouseReleaseMod;
import xyz.moeluoyu.mouserelease.GuiScreenAccess;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 核心"隐形化"：Gui.screen() 是全游戏（含第三方模组）判断"是否打开了界面"的统一探针。
 * 遮罩在场时让它返回 null（Xaero/WAILA 正常画 HUD、IMBlocker/DynamicFPS 不误判进菜单、
 * 原版滚轮/挖掘/键盘门控天然放行）；Gui 自身渲染/生命周期读的是 screen 字段，不受影响。
 *
 * 另：屏蔽外部在我们自由期间对遮罩的 setScreen(null)——cloak 后很多"顺手关界面"的
 * 逻辑（自动清理、解锁、保存提示类）会以为没界面而把遮罩关掉，引发 开→关→重开 抖动循环。
 */
@Mixin(Gui.class)
public abstract class GuiScreenCloakMixin implements GuiScreenAccess {

	@Shadow
	private Screen screen;

	@Accessor("screen")
	@Override
	public abstract Screen mouserelease$getRealScreen();

	@Accessor("screen")
	@Override
	public abstract void mouserelease$setRealScreen(Screen screen);

	@Inject(method = "screen", at = @At("HEAD"), cancellable = true)
	private void mouserelease$cloakOurOverlay(CallbackInfoReturnable<Screen> cir) {
		// 自愈：外部直写字段清空遮罩时，任何探针读取都会顺手重挂
		MouseReleaseMod.reassertIfCleared(net.minecraft.client.Minecraft.getInstance());
		// 上下文精准 cloak：MouseHandler 输入分发帧与 polyfrost/PolyCompose 系框架帧
		// 看到真实遮罩（HUD 交互门/渲染管线需要），其余调用方看到 null。
		if (MouseReleaseMod.isOurOverlay(this.screen) && !MouseReleaseMod.overlayVisibleToCaller()) {
			cir.setReturnValue(null);
		}
	}

	@Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
	private void mouserelease$protectOverlay(Screen newScreen, CallbackInfo ci) {
		if (newScreen == null && MouseReleaseMod.isOurOverlay(this.screen)
				&& !MouseReleaseMod.isSelfClosing()) {
			MouseReleaseMod.logOverlayCloseAttempt();
			ci.cancel();
		}
	}
}
