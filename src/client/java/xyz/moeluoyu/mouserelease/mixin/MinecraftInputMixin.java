package xyz.moeluoyu.mouserelease.mixin;

import xyz.moeluoyu.mouserelease.MouseReleaseMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Minecraft.class)
public abstract class MinecraftInputMixin {

	/**
	 * handleKeybinds 中连续攻击/挖掘原本要求 isMouseGrabbed()。
	 * 自由模式下放宽为"按住挖掘"态（HOLD 手势）。
	 * （screen()==null 门控无需处理：遮罩已被 GuiScreenCloakMixin 隐形。）
	 */
	@Redirect(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MouseHandler;isMouseGrabbed()Z"))
	private boolean mouserelease$allowFreeMining(MouseHandler handler) {
		return handler.isMouseGrabbed() || MouseReleaseMod.allowFreeMining();
	}
}
