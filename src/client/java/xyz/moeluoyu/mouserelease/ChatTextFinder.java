package xyz.moeluoyu.mouserelease;

import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.TextAlignment;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.ARGB;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;

import java.util.function.Consumer;

/**
 * 与原版 ActiveTextCollector.ClickableStyleFinder 同构的命中查找器，
 * 但不要求 style 携带 clickEvent —— 用于"是否点在聊天文本上"和悬停检测。
 * （逐字复刻原版 accept 的矩形/字形命中逻辑。）
 */
public final class ChatTextFinder implements ActiveTextCollector {
	private static final Parameters INITIAL = new Parameters(new Matrix3x2f());

	private final Font font;
	private final int testX;
	private final int testY;
	private Parameters defaultParameters = INITIAL;
	private Style result;
	private final Consumer<Style> scanner = style -> this.result = style;

	public ChatTextFinder(Font font, int testX, int testY) {
		this.font = font;
		this.testX = testX;
		this.testY = testY;
	}

	@Override
	public Parameters defaultParameters() {
		return this.defaultParameters;
	}

	@Override
	public void defaultParameters(Parameters newParameters) {
		this.defaultParameters = newParameters;
	}

	@Override
	public void accept(TextAlignment alignment, int anchorX, int y, Parameters parameters, FormattedCharSequence text) {
		int leftX = alignment.calculateLeft(anchorX, this.font, text);
		GuiTextRenderState renderState = new GuiTextRenderState(
				this.font, text, parameters.pose(), leftX, y,
				ARGB.white(parameters.opacity()), 0, true, true, parameters.scissor());
		ActiveTextCollector.findElementUnderCursor(renderState, this.testX, this.testY, this.scanner);
	}

	@Override
	public void acceptScrolling(Component message, int centerX, int left, int right, int top, int bottom, Parameters parameters) {
		// 滚动标题/副标题不属于聊天区，不视为命中
	}

	public Style result() {
		return this.result;
	}
}
