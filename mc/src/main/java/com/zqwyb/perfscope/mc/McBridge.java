package com.zqwyb.perfscope.mc;

import java.lang.reflect.Method;

/**
 * MC 版本差异的反射桥。
 *
 * <p>为什么用反射而不是直接调 MC API：</p>
 * <ul>
 *   <li>MC 1.21.1 ~ 26.3 之间渲染与设置 API 改名过多次
 *       （GuiGraphics -> DrawContext -> 26.3 又重构），
 *       直接引用会让一份源码通不过多个版本；</li>
 *   <li>反射版本差异集中在这一处，比拆 16 套源码便宜得多；</li>
 *   <li>反射失败一律返回默认值，绝不让遥测采集把游戏搞崩。</li>
 * </ul>
 *
 * <p>实测记录：1.21.x 全系有 {@code client.gui.GuiGraphics}，无 {@code DrawContext}；
 * 26.3 两者都没有（渲染 API 已重构）。所以 1.21.x 与 26.x 的 HUD 实现必须分开。</p>
 */
public final class McBridge {

    private McBridge() {
    }

    private static Method cached;
    private static Object cachedInstance;
    private static boolean cachedResolved;

    /** 拿 Minecraft.getInstance()（返回 null 表示失败）。 */
    public static Object minecraft() {
        if (cachedResolved) {
            return cachedInstance;
        }
        cachedResolved = true;
        try {
            Class<?> mc = Class.forName("net.minecraft.client.Minecraft");
            Method getInstance = mc.getMethod("getInstance");
            cached = getInstance;
            cachedInstance = getInstance.invoke(null);
        } catch (Throwable t) {
            cached = null;
            cachedInstance = null;
        }
        return cachedInstance;
    }

    /** 当前 FPS（取不到返回 -1）。 */
    public static int fps() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        try {
            Method m = mc.getClass().getMethod("getFps");
            Object v = m.invoke(mc);
            return v instanceof Number n ? n.intValue() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 当前维度名（取不到返回空串）。 */
    public static String dimension() {
        Object mc = minecraft();
        if (mc == null) {
            return "";
        }
        try {
            Object level = mc.getClass().getMethod("level").invoke(mc);
            if (level == null) {
                return "";
            }
            Object dim = level.getClass().getMethod("dimension").invoke(level);
            Method loc = dim.getClass().getMethod("location");
            Object v = loc.invoke(dim);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "";
        }
    }

    /** 渲染距离（取不到返回 -1）。 */
    public static int renderDistance() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        try {
            Object options = mc.getClass().getField("options").get(mc);
            if (options == null) {
                return -1;
            }
            Method m = options.getClass().getMethod("getEffectiveRenderDistance");
            Object v = m.invoke(options);
            return v instanceof Number n ? n.intValue() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 屏幕分辨率（取不到返回 null）。 */
    public static int[] screenSize() {
        Object mc = minecraft();
        if (mc == null) {
            return null;
        }
        try {
            Object win = mc.getClass().getMethod("getWindow").invoke(mc);
            if (win == null) {
                return null;
            }
            Method w = win.getClass().getMethod("getWidth");
            Method h = win.getClass().getMethod("getHeight");
            Object wv = w.invoke(win);
            Object hv = h.invoke(win);
            if (wv instanceof Number wn && hv instanceof Number hn) {
                return new int[] {wn.intValue(), hn.intValue()};
            }
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 是否开了光影（取不到返回 false）。 */
    public static boolean shadersOn() {
        Object mc = minecraft();
        if (mc == null) {
            return false;
        }
        try {
            Object opts = mc.getClass().getField("options").get(mc);
            if (opts == null) {
                return false;
            }
            Object shaders = opts.getClass().getField("shaderPack").get(opts);
            return shaders != null;
        } catch (Throwable t) {
            return false;
        }
    }
}
