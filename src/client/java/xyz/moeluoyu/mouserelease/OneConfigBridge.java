package xyz.moeluoyu.mouserelease;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * OneConfig（EvergreenHUD 等 polyfrost 系 HUD 的宿主框架）桥接：
 * 其 ScreenOpenEvent 挂在 Gui.setScreen HEAD 且可被订阅者取消——实测我们的遮罩
 * setScreen 会被无声取消（每 tick 重推数百次、遮罩从未真正打开）。
 * 这里用反射补发事件（无编译期依赖；OneConfig 不在场时静默跳过），
 * 配合"直写字段 + init"的兜底开屏，保证 HUD 框架能进入交互模式。
 */
final class OneConfigBridge {
	private static final String EVENT_MANAGER = "org.polyfrost.oneconfig.api.event.v1.EventManager";
	private static final String SCREEN_OPEN_EVENT = "org.polyfrost.oneconfig.api.event.v1.events.ScreenOpenEvent";

	private static Boolean available = null;
	private static Object managerInstance = null;
	private static Method postMethod = null;
	private static java.lang.reflect.Constructor<?> eventCtor = null;
	private static Field cancelledField = null;

	private OneConfigBridge() {
	}

	private static boolean init() {
		if (available != null) {
			return available;
		}
		try {
			Class<?> managerClass = Class.forName(EVENT_MANAGER);
			Class<?> eventClass = Class.forName(SCREEN_OPEN_EVENT);
			managerInstance = managerClass.getField("INSTANCE").get(null);
			eventCtor = eventClass.getConstructor(Object.class);
			for (Method m : managerClass.getMethods()) {
				if (m.getName().equals("post") && m.getParameterCount() == 1) {
					postMethod = m;
					break;
				}
			}
			Class<?> c = eventClass;
			while (c != null && cancelledField == null) {
				try {
					cancelledField = c.getField("cancelled");
				} catch (NoSuchFieldException e) {
					c = c.getSuperclass();
				}
			}
			available = postMethod != null;
		} catch (Throwable t) {
			available = false;
		}
		return available;
	}

	/**
	 * 补发 ScreenOpenEvent（screen 可为 null 表示关闭）。
	 * @return 事件是否被订阅者标记为 cancelled（仅供诊断日志）；未发出返回 null。
	 */
	static Boolean postScreenOpen(Object screen) {
		if (!init()) {
			return null;
		}
		try {
			Object event = eventCtor.newInstance(screen);
			postMethod.invoke(managerInstance, event);
			if (cancelledField != null) {
				return cancelledField.getBoolean(event);
			}
		} catch (Throwable t) {
			MouseReleaseMod.LOGGER.warn("[mouserelease] OneConfig ScreenOpenEvent post failed", t);
		}
		return null;
	}

	static boolean isPresent() {
		return init();
	}
}
