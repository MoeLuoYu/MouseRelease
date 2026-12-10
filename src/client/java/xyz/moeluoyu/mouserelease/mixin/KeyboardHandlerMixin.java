package xyz.moeluoyu.mouserelease.mixin;

import xyz.moeluoyu.mouserelease.GuiScreenAccess;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

	/**
	 * keyPress 已被 Gui.screen() 的 cloak 天然放行（遮罩视作无界面 → handlesGameInput=true，
	 * 键盘全部走游戏键位），这里只需反向补文字/输入法通道：
	 * charTyped / textEditing 里的 screen() 读取还原成真实屏幕，
	 * 让遮罩里第三方控件的文本输入框仍可打字。
	 */
	@Redirect(method = {"charTyped", "textEditing"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;screen()Lnet/minecraft/client/gui/screens/Screen;", ordinal = 0))
	private Screen mouserelease$revealOverlayForText(Gui gui) {
		Screen real = ((GuiScreenAccess) Minecraft.getInstance().gui).mouserelease$getRealScreen();
		return real != null ? real : gui.screen();
	}
}
