package xyz.moeluoyu.mouserelease;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 按住绑定按键（默认左 Alt，可在「选项 -> 按键绑定」修改）期间：
 * <ul>
 *   <li>释放系统鼠标光标；</li>
 *   <li>盖一层"隐形"透明遮罩（见 GuiScreenCloakMixin）：对全游戏的 Gui.screen() 探针
 *       不可见，但控件系统照常渲染/分发 —— 第三方模组的可交互 HUD 可点，
 *       Xaero/WAILA 这类"有界面就不画"的 HUD 正常显示，IMBlocker 类不会来抢鼠标；</li>
 *   <li>左键手势互斥：空白点击=游戏内左键；按住不动=连续挖掘；拖动=纯转视角；</li>
 *   <li>我们自己的 HUD 认领优先：热键栏（单击切换/双击开背包）、聊天（普通开聊天栏、
 *       富文本原地执行、hover tooltip 向上避让）；</li>
 *   <li>松开按键：一切恢复原版。</li>
 * </ul>
 */
public final class MouseReleaseMod implements ClientModInitializer {
	public static final String MOD_ID = "mouserelease";
	public static final Logger LOGGER = LoggerFactory.getLogger(MouseReleaseMod.class);

	/** 判定"拖动"的累计位移阈值（窗口像素） */
	private static final double DRAG_THRESHOLD_PX = 4.0;
	/** 按住超过此时长且未拖动 → 判定为"按住挖掘/使用"（毫秒） */
	private static final long HOLD_COMMIT_MS = 150;
	/** 热键栏/遮罩控件双击间隔（毫秒，与原版判定一致） */
	private static final long DOUBLE_CLICK_MS = 250;

	/**
	 * 遮罩下第三方控件消费了点击时是否作废游戏内点击。
	 * false（默认，用户选型）= 游戏内点击优先；true = 控件优先。
	 */
	public static final boolean WIDGET_CONSUME_ABORTS_GAME_CLICK = false;

	/** 左键手势：互斥，一次按压只可能演化成其中一种 */
	public enum Gesture { NONE, PENDING, DRAG, HOLD, BLOCKED }

	private static boolean cursorFree = false;
	private static Gesture gesture = Gesture.NONE;
	private static boolean leftHeld = false;
	private static boolean rightHeld = false;
	/** 本次按压是否已进入“拖动转视角”（与动作决策正交：长按挖掘中拖动 = 边挖边转） */
	private static boolean dragging = false;
	private static double dragAccum = 0.0;
	private static long pressTime = 0L;

	/** 缓存的缩放后（GUI 单位）光标坐标，来自 MouseHandler#onMove */
	private static double cursorSX = 0.0;
	private static double cursorSY = 0.0;

	/** 热键栏双击检测（毫秒时间戳 + 槽位；-1=未使用过） */
	private static long lastHotbarClickMs = 0L;
	private static int lastHotbarClickSlot = -1;

	/** 悬停命中（仅自由模式、HUD 上下文、未按键时更新） */
	private static Style hoverStyle = null;

	private static MouseReleaseOverlayScreen overlay = null;
	private static boolean selfClosing = false;
	private static int closeAttemptLogs = 0;
	private static int rawGrabLogs = 0;
	private static int forceOpenLogs = 0;

	private static KeyMapping releaseCursorKey;
	private static boolean holding = false;
	private static long downLostSince = 0L;
	private static boolean overlayInitialized = false;
	private static int reassertLogs = 0;
	private static int repushLogs = 0;
	private static String overlayRemoveInfo = null;

	/**
	 * 打开遮罩。优先走标准 Gui.setScreen（触发 ScreenOpenEvent/ScreenEvents 全套事件）；
	 * 若被某个订阅者取消（实测 OneConfig ScreenOpenEvent 链会无声取消我们的遮罩），
	 * 兜底：直写 screen 字段 + init，并反射补发 ScreenOpenEvent 让 HUD 框架进入交互模式。
	 */
	private static void pushOverlay(Minecraft client) {
		if (overlay == null) {
			overlay = new MouseReleaseOverlayScreen();
		}
		client.gui.setScreen(overlay);
		if (realScreen(client) == overlay) {
			KeyMapping.setAll();
			releaseCursorKey.setDown(true); // releaseAll 可能清掉 Alt 自身，强制恢复
			LOGGER.info("[mouserelease] overlay opened via setScreen");
			return;
		}
		// setScreen 被取消 → 强制开屏
		((GuiScreenAccess) client.gui).mouserelease$setRealScreen(overlay);
		Window window = client.getWindow();
		overlay.init(window.getGuiScaledWidth(), window.getGuiScaledHeight());
		Boolean cancelled = OneConfigBridge.postScreenOpen(overlay);
		KeyMapping.setAll();
		releaseCursorKey.setDown(true);
		if (forceOpenLogs++ < 3) {
			LOGGER.info("[mouserelease] setScreen was cancelled; overlay force-opened (OneConfig present={}, event cancelled={})",
					OneConfigBridge.isPresent(), cancelled);
		}
	}

	/** 遮罩被移除时的取证（removed()/onClose() 调用栈）。 */
	public static void onOverlayRemoved(String via) {
		if (repushLogs < 5) {
			overlayRemoveInfo = via + callerStack();
		}
	}

	/** 诊断：点击位置下遮罩控件树的完整快照。 */
	private static String describeOverlayChildren() {
		if (overlay == null) {
			return "children=n/a";
		}
		try {
			var children = overlay.children();
			StringBuilder sb = new StringBuilder("children(").append(children.size()).append("):");
			int i = 0;
			for (GuiEventListener child : children) {
				if (i++ >= 12) {
					sb.append("\n     ...");
					break;
				}
				sb.append("\n     ").append(child.getClass().getName());
				if (child instanceof AbstractWidget w) {
					sb.append(" [x=").append(w.getX()).append(" y=").append(w.getY())
							.append(" w=").append(w.getWidth()).append(" h=").append(w.getHeight())
							.append(" visible=").append(w.isVisible()).append(" active=").append(w.isActive())
							.append(" over=").append(w.isMouseOver(cursorSX, cursorSY)).append(']');
				}
			}
			return sb.toString();
		} catch (Throwable t) {
			return "children? " + t;
		}
	}

	/** 诊断：Screen 分发返回值（谁消费了这次点击）。 */
	public static void logScreenDispatchResult(Screen screen, boolean consumed) {
		LOGGER.info("[mouserelease] screen.mouseClicked -> consumed={} screen={}", consumed,
				screen.getClass().getName());
	}

	// ===== 生命周期 =====

	@Override
	public void onInitializeClient() {
		releaseCursorKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key." + MOD_ID + ".release_cursor",
				InputConstants.KEY_LALT,
				new KeyMapping.Category(Identifier.fromNamespaceAndPath(MOD_ID, "main"))
		));

		ClientTickEvents.END_CLIENT_TICK.register(MouseReleaseMod::frameTick);
	}

	/**
	 * 主状态机。除 END_CLIENT_TICK 外，还被每帧的 Hud.extractRenderState HEAD 调用，
	 * 保证松开 Alt 后抓回鼠标的延迟是帧级（~16ms）+ 防抖窗口，而不是 tick 级。
	 */
	public static void frameTick(Minecraft client) {
		if (releaseCursorKey == null || client.mouseHandler == null) {
			return;
		}

		if (releaseCursorKey.isDown()) {
			downLostSince = 0L;
			if (!cursorFree) {
				cursorFree = true;
				resetGesture();
				client.mouseHandler.resyncMousePosition();
			}
			client.mouseHandler.releaseMouse();
			holding = true;

			if (realScreen(client) == null && client.gui.overlay() == null
					&& client.level != null && client.player != null && !client.player.isDeadOrDying()) {
				if (overlayInitialized && overlay != null) {
					// 被外部直写字段清空 → 静默重挂（不重走 setScreen，避免事件风暴/控件重建）
					((GuiScreenAccess) client.gui).mouserelease$setRealScreen(overlay);
					if (reassertLogs++ < 5) {
						LOGGER.info("[mouserelease] overlay re-asserted (screen field was cleared externally; suspect direct write, e.g. PolyCompose/OneConfig screen manager)");
					}
				} else {
					pushOverlay(client);
					overlayInitialized = true;
				}
			}

			// PENDING 按住足够久且没动 → 演化为 HOLD（开始连续挖掘/使用）
			if (gesture == Gesture.PENDING && leftHeld && hudContext(client)
					&& Util.getMillis() - pressTime > HOLD_COMMIT_MS) {
				gesture = Gesture.HOLD;
				clickGameButton(InputConstants.MOUSE_BUTTON_LEFT);
			}
		} else if (holding) {
			// 防抖：持续 50ms 检测不到按下才真正关闭（免疫外部 releaseAll 瞬时清空），
			// 帧级轮询下延迟仅 ~50ms+1帧
			if (downLostSince == 0L) {
				downLostSince = Util.getMillis();
				return;
			}
			if (Util.getMillis() - downLostSince < 50L) {
				return;
			}
			holding = false;
			downLostSince = 0L;
			if (cursorFree) {
				setGameButton(InputConstants.MOUSE_BUTTON_LEFT, false);
				Screen real = realScreen(client);
				resetGesture();
				overlayInitialized = false;
				reassertLogs = 0;
				repushLogs = 0;
				overlayRemoveInfo = null;
				if (real == overlay && client.level != null) {
					// 我们自己的关闭走正规 setScreen(null)；selfClosing 绕过防护注入。
					// 此时 cursorFree 仍为 true：关闭过程中的 grabMouse 会被熔断，避免闪烁。
					selfClosing = true;
					try {
						client.gui.setScreen(null);
					} finally {
						selfClosing = false;
					}
					if (realScreen(client) == overlay) {
						// 关闭也被取消了 → 强制收屏
						((GuiScreenAccess) client.gui).mouserelease$setRealScreen(null);
						OneConfigBridge.postScreenOpen(null);
					}
				}
				cursorFree = false;
				if (realScreen(client) == null) {
					client.mouseHandler.grabMouse();
				}
			}
		}
	}

	// ===== 真实/隐形屏幕 =====

	/** 绕过 cloak 读取真实界面（本模组内部判定用）。 */
	public static Screen realScreen(Minecraft client) {
		if (client == null || client.gui == null) {
			return null;
		}
		return ((GuiScreenAccess) client.gui).mouserelease$getRealScreen();
	}

	/** GuiScreenCloakMixin 用：是否是我们的遮罩实例。 */
	public static boolean isOurOverlay(Screen s) {
		return s != null && s == overlay;
	}

	/** 防护注入用：我们自己在 Alt 松开时关遮罩的瞬间放行。 */
	public static boolean isSelfClosing() {
		return selfClosing;
	}

	/** 被防护拦下的外部 setScreen(null)（带调用方，便于定位"关我者"）。 */
	public static void logOverlayCloseAttempt() {
		if (closeAttemptLogs++ < 3) {
			LOGGER.info("[mouserelease] suppressed external setScreen(null) on overlay (#{}) callers:{}",
					closeAttemptLogs, callerStack());
		}
	}

	/** 被熔断的底层抓鼠（带调用方，便于定位"抓我者"）。 */
	public static void logRawGrabBlock() {
		if (rawGrabLogs++ < 3) {
			LOGGER.info("[mouserelease] suppressed raw InputConstants.grabMouse (#{}) callers:{}",
					rawGrabLogs, callerStack());
		}
	}

	private static String callerStack() {
		StackTraceElement[] st = Thread.currentThread().getStackTrace();
		StringBuilder sb = new StringBuilder();
		for (int i = 4; i < Math.min(st.length, 11); i++) {
			sb.append("\n    at ").append(st[i]);
		}
		return sb.toString();
	}

	/** "HUD 可交互上下文"：没有界面、或只有我们的遮罩（按真实屏幕判断）。 */
	public static boolean hudContext(Minecraft client) {
		Screen screen = realScreen(client);
		return screen == null || screen == overlay;
	}

	private static final StackWalker WALKER = StackWalker.getInstance();

	/**
	 * 调用栈是否应看到真实遮罩：MouseHandler 输入分发帧（含合并进该类的第三方回调），
	 * 或 polyfrost/PolyCompose 系框架帧（OneConfig HUD 交互/渲染管线）。
	 * Xaero/Jade/IMBlocker 等其余调用方看到 null。
	 */
	public static boolean overlayVisibleToCaller() {
		if (overlay == null) {
			return false;
		}
		return WALKER.walk(s -> s.limit(28).anyMatch(f -> {
			String c = f.getClassName();
			return c.equals("net.minecraft.client.MouseHandler")
					|| c.startsWith("org.polyfrost.")
					|| c.startsWith("com.polyfrost.")
					|| c.startsWith("cc.polyfrost.")
					|| c.startsWith("androidx.compose.")
					|| c.startsWith("androidx.navigation.");
		}));
	}

	/** 自愈：外部直写清空 screen 字段时重挂（供 cloak 探针与渲染前置调用）。 */
	public static void reassertIfCleared(Minecraft client) {
		if (cursorFree && overlayInitialized && overlay != null && client != null && client.gui != null
				&& realScreen(client) == null) {
			((GuiScreenAccess) client.gui).mouserelease$setRealScreen(overlay);
		}
	}

	// ===== Mixin 钩子 =====

	/** MouseHandler#onButton 头部调用（早于原版分发）。 */
	public static void onButtonRaw(MouseButtonInfo info, boolean pressed) {
		int button = info.button();
		Minecraft client = Minecraft.getInstance();
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			leftHeld = pressed;
		} else if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
			rightHeld = pressed;
		}
		if (!cursorFree) {
			return;
		}

		Screen real = realScreen(client);

		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			if (pressed) {
				dragAccum = 0.0;
				dragging = false;
				pressTime = Util.getMillis();
				LOGGER.info("[mouserelease] press L @({},{}) on={} {}", (int) cursorSX, (int) cursorSY,
						real == overlay ? "OVERLAY" : (real == null ? "none" : real.getClass().getSimpleName()),
						describeOverlayChildren());
				if (real == null) {
					// 遮罩未盖上的兜底时序：直接做 HUD 认领
					if (!hudOwnPress(client, (int) cursorSX, (int) cursorSY)) {
						gesture = Gesture.PENDING;
						// 物理按下即同步 isDown（Keystrokes 等读 keyAttack.isDown() 的 HUD 实时点亮），
						// 实际攻击/挖掘动作仍由手势状态机延迟决定
						setGameButton(InputConstants.MOUSE_BUTTON_LEFT, true);
					}
					return;
				}
				// 有界面（遮罩或真实界面）：先按 PENDING，
				// 遮罩的 mouseClicked 会做 HUD 认领（BLOCKED），第三方控件消费由重定向判定。
				gesture = Gesture.PENDING;
				setGameButton(InputConstants.MOUSE_BUTTON_LEFT, true);
			} else {
				// 松手收尾：无界面直接完成；有界面由 mouseReleased 重定向判定
				if (real == null) {
					releaseGesture(client);
				}
			}
		}
	}

	/** MouseHandler#onMove 头部调用。 */
	public static void onMoveRaw(double xpos, double ypos, double xrel, double yrel) {
		Minecraft client = Minecraft.getInstance();
		Window window = client.getWindow();
		if (window == null) {
			return;
		}
		cursorSX = MouseHandler.getScaledXPos(window, xpos);
		cursorSY = MouseHandler.getScaledYPos(window, ypos);

		if (!cursorFree) {
			return;
		}

		// （遮罩控件的 hover/drag 由原版 handleAccumulatedMovement 在"输入上下文未 cloak"时
		//   自然分发给遮罩子控件，无需手动。）
		if (leftHeld && (gesture == Gesture.PENDING || gesture == Gesture.HOLD)) {
			dragAccum += Math.sqrt(xrel * xrel + yrel * yrel);
			if (dragAccum > DRAG_THRESHOLD_PX) {
				// 进入拖动转视角。若尚未提交长按 → 本次按压定性为“纯拖动”，永不触发点击；
				// 若已在长按挖掘（HOLD）→ 保持挖掘，叠加转视角（边挖边瞄，与原版手感一致）。
				dragging = true;
				if (gesture == Gesture.PENDING) {
					// 长按提交前的拖动 → 定性为纯转视角，本次按压不再触发点击；
					// 但键帽保持点亮（物理左键仍按着，Keystrokes 应如实显示），
					// 熄灭统一发生在松手（releaseGesture/onScreenRelease）。
					gesture = Gesture.DRAG;
				}
			}
		} else if (!leftHeld && gesture == Gesture.NONE && hudContext(client) && client.player != null) {
			// 悬停检测（聊天富文本 tooltip）
			Style prev = hoverStyle;
			hoverStyle = ChatInteraction.styleAt(client, (int) cursorSX, (int) cursorSY, false);
			if (!describeStyle(prev).equals(describeStyle(hoverStyle))) {
				LOGGER.info("[mouserelease] hover {} -> {} at ({},{})",
						describeStyle(prev), describeStyle(hoverStyle),
						(int) cursorSX, (int) cursorSY);
			}
		}
	}

	/** GuiScreenCloakMixin/重定向用：真实界面被遮罩时第三方是否作废游戏点击的开关值。 */
	public static boolean widgetClicksAbortGame() {
		return WIDGET_CONSUME_ABORTS_GAME_CLICK;
	}

	/** 真实 Screen#mouseClicked 被消费时回报。 */
	public static void onScreenPressConsumed() {
		if (gesture == Gesture.PENDING) {
			gesture = Gesture.BLOCKED;
			// HUD/控件接管了这次点击：熄灭 LMB 键态
			setGameButton(InputConstants.MOUSE_BUTTON_LEFT, false);
		}
	}

	/**
	 * 左键释放收尾。
	 * gamePriority=true：即使控件消费了释放也照常完成游戏手势（遮罩默认）；
	 * false：真实界面语义，控件消费则不穿透。
	 */
	public static void onScreenRelease(boolean consumed, boolean gamePriority) {
		Minecraft client = Minecraft.getInstance();
		if (gesture == Gesture.PENDING && (gamePriority || !consumed)) {
			releaseGesture(client);
		} else {
			setGameButton(InputConstants.MOUSE_BUTTON_LEFT, false);
			dragging = false;
			gesture = Gesture.NONE;
		}
	}

	// ===== HUD 自有认领与手势工具 =====

	/**
	 * 我们自己的 HUD 认领（与遮罩路径共用）：热键栏槽位 → 聊天文本。
	 * 命中则手势作废（BLOCKED）、动作排入 client.execute，返回 true。
	 */
	public static boolean hudOwnPress(Minecraft client, int sx, int sy) {
		int slot = hotbarSlotAt(client, sx, sy);
		if (slot >= 0) {
			gesture = Gesture.BLOCKED;
			client.execute(() -> hotbarAction(slot, client));
			return true;
		}
		Style chatStyle = ChatInteraction.styleAt(client, sx, sy, true);
		if (chatStyle != null) {
			gesture = Gesture.BLOCKED;
			client.execute(() -> ChatInteraction.onClick(chatStyle, client));
			return true;
		}
		return false;
	}

	private static String describeStyle(Style style) {
		if (style == null) {
			return "null";
		}
		return "click=" + (style.getClickEvent() == null ? "-" : style.getClickEvent().getClass().getSimpleName())
				+ ",hover=" + (style.getHoverEvent() == null ? "-" : String.valueOf(style.getHoverEvent().action()));
	}

	/** 悬停 tooltip 渲染门控诊断：返回 null 表示全部通过。 */
	public static String hoverGateStatus() {
		Minecraft client = Minecraft.getInstance();
		if (!cursorFree) {
			return "cursorFree=false";
		}
		if (gesture != Gesture.NONE) {
			return "gesture=" + gesture;
		}
		if (leftHeld) {
			return "leftHeld=true";
		}
		if (!hudContext(client)) {
			return "screen-open";
		}
		if (hoverStyle == null) {
			return "hoverStyle=null";
		}
		if (hoverStyle.getHoverEvent() == null) {
			return "hoverEvent=null";
		}
		return null;
	}

	/** onButton 尾部原版 KeyMapping.set/click 的抑制判定。 */
	public static boolean suppressVanillaTail(int button) {
		return cursorFree && button == InputConstants.MOUSE_BUTTON_LEFT;
	}

	/** handleAccumulatedMovement 门控：仅"纯拖动"时放行转视角。 */
	public static boolean isCameraDragActive() {
		return cursorFree && (dragging || (rightHeld && gesture == Gesture.NONE));
	}

	/** handleKeybinds 连续挖掘门控：仅"按住挖掘"态。 */
	public static boolean allowFreeMining() {
		return gesture == Gesture.HOLD;
	}

	public static boolean isCursorFree() {
		return cursorFree;
	}

	public static Style hoverStyle() {
		return hoverStyle;
	}

	public static double hoverX() {
		return cursorSX;
	}

	public static double hoverY() {
		return cursorSY;
	}

	// ===== 内部工具 =====

	/** 复刻原版“无界面点鼠标键”的尾部逻辑（按下=set+click，松开=set false）。 */
	public static void passthroughGameButton(int button, boolean pressed) {
		InputConstants.Key key = InputConstants.Type.MOUSE.getOrCreate(button);
		KeyMapping.set(key, pressed);
		if (pressed) {
			KeyMapping.click(key);
		}
	}

	/**
	 * 仅设置按键映射按下态（不产生 click）。
	 * 自由模式下左键按下即调用，让 Keystrokes 类 HUD（读 keyAttack.isDown()）
	 * 与物理按键同步点亮；实际攻击/挖掘仍由手势状态机决定。
	 */
	public static void setGameButton(int button, boolean pressed) {
		KeyMapping.set(InputConstants.Type.MOUSE.getOrCreate(button), pressed);
	}

	/** 仅排队一次点击事件（攻击/使用动作的触发点）。 */
	public static void clickGameButton(int button) {
		KeyMapping.click(InputConstants.Type.MOUSE.getOrCreate(button));
	}

	private static void releaseGesture(Minecraft client) {
		if (gesture == Gesture.PENDING) {
			// 快速点按：此刻才计为一次游戏内左键点击（isDown 按下时已置位）
			clickGameButton(InputConstants.MOUSE_BUTTON_LEFT);
		}
		// 任何手势结束（含 DRAG 松开）统一熄灭键帽
		setGameButton(InputConstants.MOUSE_BUTTON_LEFT, false);
		dragging = false;
		gesture = Gesture.NONE;
	}

	/** 热键栏槽位命中：几何与 Hud#renderHotbar 一致（中心-91 起，每格 20px，高 22px 贴底）。 */
	private static int hotbarSlotAt(Minecraft client, int sx, int sy) {
		if (client.player == null) {
			return -1;
		}
		Window window = client.getWindow();
		int left = window.getGuiScaledWidth() / 2 - 91;
		int top = window.getGuiScaledHeight() - 22;
		if (sx < left || sx >= left + 182 || sy < top || sy >= window.getGuiScaledHeight()) {
			return -1;
		}
		return Math.min(8, (sx - left) / 20);
	}

	private static void hotbarAction(int slot, Minecraft client) {
		if (client.player == null) {
			return;
		}
		// 单击：切换到该格（原版数字键同路径）
		client.player.getInventory().setSelectedSlot(slot);
		long now = Util.getMillis();
		if (now - lastHotbarClickMs <= DOUBLE_CLICK_MS && slot == lastHotbarClickSlot) {
			// 250ms 内点击同一格两次 → 打开背包（复刻原版 E 键逻辑）；
			// 快速连点不同格只算切槽，不触发
			lastHotbarClickMs = 0L;
			lastHotbarClickSlot = -1;
			if (client.gameMode.isServerControlledInventory()) {
				client.player.sendOpenInventory();
			} else {
				client.getTutorial().onOpenInventory();
				client.gui.setScreen(new InventoryScreen(client.player));
			}
		} else {
			lastHotbarClickMs = now;
			lastHotbarClickSlot = slot;
		}
	}

	private static void resetGesture() {
		gesture = Gesture.NONE;
		leftHeld = false;
		rightHeld = false;
		dragging = false;
		dragAccum = 0.0;
		hoverStyle = null;
	}
}
