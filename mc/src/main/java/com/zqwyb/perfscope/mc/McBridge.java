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
 *
 * <p>取值都走 {@link #member}：MC 里同一个概念在不同版本可能是**字段**也可能是**方法**
 * （比如 {@code Minecraft.level} 是 public 字段，而 {@code Minecraft.options} 是字段、
 * {@code Level.chunkSource} 也是字段）。只试方法的话，反射会静默失败、指标永远是默认值。</p>
 */
public final class McBridge {

    private McBridge() {
    }

    private static Method cached;
    private static Object cachedInstance;
    private static boolean cachedResolved;

    /** 取同名成员：先当字段取，取不到再当无参方法调。取不到返回 null。 */
    public static Object member(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            return target.getClass().getField(name).get(target);
        } catch (Throwable ignored) {
            // 不是字段，退回同名方法
        }
        try {
            return target.getClass().getMethod(name).invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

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

    /**
     * 帧时间（毫秒）。
     *
     * <p>由 FPS 推算：{@code 1000 / fps}。MC 自己的帧时间字段各版本叫法不一、
     * 且单位不统一（有的纳秒有的毫秒），推算更稳。</p>
     *
     * @return 取不到返回 -1
     */
    public static double frameMs() {
        int f = fps();
        return f > 0 ? 1000.0 / f : -1;
    }
    /** 当前维度名（取不到返回空串）。 */
    public static String dimension() {
        Object mc = minecraft();
        if (mc == null) {
            return "";
        }
        try {
            Object level = member(mc, "level");
            if (level == null) {
                return "";
            }
            Object dim = member(level, "dimension");
            if (dim == null) {
                return "";
            }
            Object v = member(dim, "location");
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
            Object options = member(mc, "options");
            if (options == null) {
                return -1;
            }
            Object v = member(options, "renderDistance");
            return v instanceof Number n ? n.intValue() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * 已加载区块数（取不到返回 -1）。
     *
     * <p>这是「世界有多大、内存吃在哪」的直指标，也是判断
     * 「渲染距离设多大才划算」的关键数据。</p>
     */
    public static int chunksLoaded() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        try {
            Object level = member(mc, "level");
            if (level == null) {
                return -1;
            }
            Object cache = member(level, "chunkSource");
            if (cache == null) {
                return -1;
            }
            Object v = member(cache, "getLoadedChunksCount");
            if (v instanceof Number n) {
                return n.intValue();
            }
            return -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 已加载实体数（取不到返回 -1）。 */
    public static int entitiesLoaded() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        try {
            Object level = member(mc, "level");
            if (level == null) {
                return -1;
            }
            Object v = member(level, "entitiesForRendering");
            if (v instanceof Number n) {
                return n.intValue();
            }
            Object ents = member(level, "getEntities");
            if (ents instanceof java.util.Collection<?> c) {
                return c.size();
            }
            return -1;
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
            Object win = member(mc, "getWindow");
            if (win == null) {
                return null;
            }
            Object wv = member(win, "getWidth");
            Object hv = member(win, "getHeight");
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
            Object opts = member(mc, "options");
            if (opts == null) {
                return false;
            }
            Object shaders = member(opts, "shaderPack");
            return shaders != null;
        } catch (Throwable t) {
            return false;
        }
    }


    /**
     * 平均 tick 时间（毫秒，取不到返回 -1）。
     *
     * <p>MC 的 Minecraft 类里有 tickTimes / tickTimesNanos / timeSpendExited 之类的长数组，
     * 各版本叫法不一；这里取常见的几个名字逐个试，读到数组就取最后 10 个的平均值。
     * 纳秒转毫秒；如果量级明显是毫秒（< 1e5），直接用。
     */
    public static double avgTickMs() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        String[] names = {"tickTimes", "tickTimesNanos", "timeSpendExited", "tickCountTimer"};
        for (String name : names) {
            Object v = member(mc, name);
            if (v instanceof long[] arr && arr.length >= 10) {
                double sum = 0;
                int c = 0;
                for (int i = arr.length - 10; i < arr.length; i++) {
                    if (arr[i] > 0) {
                        sum = sum + arr[i];
                        c++;
                    }
                }
                if (c > 0) {
                    double ms = sum / c;
                    return ms > 100000 ? ms / 1000000.0 : ms;
                }
            }
        }
        return -1;
    }
    /**
     * 区块生成与加载事件：观察 chunkSource 里的 pending 队列长度。
     */
    public static int pendingChunkLoads() {
        Object mc = minecraft();
        if (mc == null) {
            return -1;
        }
        try {
            Object level = member(mc, "level");
            if (level == null) {
                return -1;
            }
            Object cache = member(level, "chunkSource");
            if (cache == null) {
                return -1;
            }
            Object v = member(cache, "getPendingLoadingCount");
            if (v instanceof Number n) {
                return n.intValue();
            }
            return -1;
        } catch (Throwable t) {
            return -1;
        }
    }
}
