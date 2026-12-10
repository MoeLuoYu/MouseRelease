package xyz.moeluoyu.mouserelease.mixin;

import xyz.moeluoyu.mouserelease.MouseReleaseMod;
import xyz.moeluoyu.mouserelease.ChatAvoidingTooltipPositioner;
import com.mojang.blaze3d.platform.cursor.CursorTypes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Objects;

@Mixin(Hud.class)
public abstract class HudChatHoverMixin {

	@Unique
	private String mouserelease$lastGate = "init";

	/** 每帧驱动状态机（含自愈重挂）：松开 Alt 后抓回鼠标的延迟降到帧级。 */
	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void mouserelease$frameTick(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		MouseReleaseMod.frameTick(Minecraft.getInstance());
	}

	/**
	 * 自由光标悬停 HUD 聊天富文本时显示 hover tooltip
	 * （原版只在 ChatScreen 打开时才有此行为）。注入在 HUD 提取渲染状态末尾。
	 */
	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void mouserelease$chatHoverTooltip(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		String gate = MouseReleaseMod.hoverGateStatus();
		if (!Objects.equals(gate, this.mouserelease$lastGate)) {
			this.mouserelease$lastGate = gate;
			MouseReleaseMod.LOGGER.info("[mouserelease] hover gate: {}", gate == null ? "PASS" : gate);
		}
		if (gate != null) {
			return;
		}
		Style style = MouseReleaseMod.hoverStyle();
		HoverEvent hover = style == null ? null : style.getHoverEvent();
		if (hover == null) {
			return;
		}
		Minecraft client = Minecraft.getInstance();
		int x = (int) MouseReleaseMod.hoverX();
		int y = (int) MouseReleaseMod.hoverY();
		// 统一使用避让定位器：tooltip 优先光标上方，底边不越过最新一条消息底边
		if (hover instanceof HoverEvent.ShowText showText) {
			graphics.setTooltipForNextFrame(client.font,
					List.of(showText.value().getVisualOrderText()),
					ChatAvoidingTooltipPositioner.INSTANCE, x, y, false);
		} else if (hover instanceof HoverEvent.ShowItem showItem) {
			graphics.setTooltipForNextFrame(client.font, showItem.item().create(),
					ChatAvoidingTooltipPositioner.INSTANCE, x, y);
		} else if (hover instanceof HoverEvent.ShowEntity showEntity) {
			graphics.setTooltipForNextFrame(client.font,
					showEntity.entity().getTooltipLines().stream().map(Component::getVisualOrderText).toList(),
					ChatAvoidingTooltipPositioner.INSTANCE, x, y, false);
		}
		// 可点击组件悬停时显示"手"光标（原版只在打开的界面里这样做）
		if (style.getClickEvent() != null) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
		}
		// 关键：无界面的纯 HUD 帧里，原版不会调用 extractDeferredElements()，
		// 排队的 tooltip Runnable 永远不会执行 —— 由我们自己冲刷。
		graphics.extractDeferredElements();
	}
}
