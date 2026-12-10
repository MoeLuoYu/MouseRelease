package xyz.moeluoyu.mouserelease;

import net.minecraft.client.gui.screens.Screen;

/**
 * 读写 Gui 的原始 screen 字段（绕过我们的"隐形 cloak"）。
 * 注意：此接口绝不能放进 mixin 包（com.moelu...mixin.*）——它会被合并进 vanilla 的 Gui，
 * 任何反射 Gui 的模组（如 JE Characters）都会因 mixin 包禁止直接加载而崩溃。
 */
public interface GuiScreenAccess {
	Screen mouserelease$getRealScreen();

	void mouserelease$setRealScreen(Screen screen);
}
