package com.zqwyb.perfscope.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * /proc 与 /sys 读取工具。
 *
 * <p>手机端（PojavLauncher 的 proot 环境）能读到 /proc 与 /sys/class/kgsl、
 * /sys/class/misc/mali0，这是本项目相对 PC 端模组的独有优势。</p>
 *
 * <p>所有方法在读不到时返回 null / -1，绝不抛异常——读不到就降级，绝不让采集崩游戏。</p>
 */
public final class Sysfs {

    private Sysfs() {
    }

    /** 读整个文件为字符串；读不到返回 null。 */
    public static String read(String path) {
        try {
            Path p = Paths.get(path);
            if (!Files.exists(p)) {
                return null;
            }
            return new String(Files.readAllBytes(p), StandardCharsets.UTF_8).trim();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 读文件的第一行。 */
    public static String readFirstLine(String path) {
        String s = read(path);
        if (s == null) {
            return null;
        }
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i).trim();
    }

    /** 读一个整数值；读不到返回 def。 */
    public static long readLong(String path, long def) {
        String s = readFirstLine(path);
        if (s == null) {
            return def;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static boolean exists(String path) {
        try {
            return Files.exists(Paths.get(path));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** /proc/stat 的 CPU 总时间与空闲时间（jiffies），用于计算负载。 */
    public static long[] cpuTimes() {
        String line = readFirstLine("/proc/stat");
        if (line == null) {
            return null;
        }
        String[] p = line.trim().split("\\s+");
        if (p.length < 5) {
            return null;
        }
        long total = 0;
        long idle = 0;
        for (int i = 1; i < p.length; i++) {
            try {
                long v = Long.parseLong(p[i]);
                total += v;
                if (i == 4 || i == 5) {
                    idle += v;
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new long[] {total, idle};
    }

    /** /proc/meminfo 的 MemTotal（kB）。 */
    public static long memTotalKb() {
        String s = read("/proc/meminfo");
        if (s == null) {
            return -1;
        }
        for (String line : s.split("\\n")) {
            if (line.startsWith("MemTotal:")) {
                try {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    /** /proc/meminfo 的 MemAvailable（kB）。 */
    public static long memAvailableKb() {
        String s = read("/proc/meminfo");
        if (s == null) {
            return -1;
        }
        for (String line : s.split("\\n")) {
            if (line.startsWith("MemAvailable:")) {
                try {
                    return Long.parseLong(line.replaceAll("[^0-9]", ""));
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    /** /proc/cpuinfo 的 model name。 */
    public static String cpuModel() {
        String s = read("/proc/cpuinfo");
        if (s == null) {
            return null;
        }
        for (String line : s.split("\\n")) {
            if (line.startsWith("model name") || line.startsWith("Hardware") || line.startsWith("Processor")) {
                int c = line.indexOf(':');
                if (c > 0) {
                    return line.substring(c + 1).trim();
                }
            }
        }
        return null;
    }

    public static int cpuCores() {
        return Runtime.getRuntime().availableProcessors();
    }

    /**
     * GPU 占用率（0~1）。按厂商依次尝试：
     * Adreno -> Mali -> Intel DRM。全部读不到返回 -1。
     *
     * <p>Adreno 的 gpubusy 是「busy total」两个计数，需要两次采样做差才能得到瞬时占用率。</p>
     */
    public static double gpuUtil() {
        Double adreno = adrenoGpuBusy();
        if (adreno != null) {
            return adreno;
        }
        Double mali = maliGpuUtil();
        if (mali != null) {
            return mali;
        }
        return intelGpuBusy();
    }

    private static double lastAdrenoBusy = -1;
    private static double lastAdrenoTotal = -1;

    /** Adreno：/sys/class/kgsl/kgsl-3d0/gpubusy 内容形如 "12345 67890"。 */
    static Double adrenoGpuBusy() {
        String s = readFirstLine("/sys/class/kgsl/kgsl-3d0/gpubusy");
        if (s == null) {
            return null;
        }
        String[] p = s.trim().split("\\s+");
        if (p.length < 2) {
            return null;
        }
        try {
            double busy = Double.parseDouble(p[0]);
            double total = Double.parseDouble(p[1]);
            if (lastAdrenoBusy < 0) {
                lastAdrenoBusy = busy;
                lastAdrenoTotal = total;
                return 0.0;
            }
            double dBusy = busy - lastAdrenoBusy;
            double dTotal = total - lastAdrenoTotal;
            lastAdrenoBusy = busy;
            lastAdrenoTotal = total;
            if (dTotal <= 0) {
                return 0.0;
            }
            double u = dBusy / dTotal;
            return u < 0 ? 0 : (u > 1 ? 1 : u);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Mali：/sys/class/misc/mali0/device/gpu_busy_percentage 或 utilisation。 */
    static Double maliGpuUtil() {
        String[] paths = {
            "/sys/class/misc/mali0/device/gpu_busy_percentage",
            "/sys/class/misc/mali0/device/utilisation",
            "/sys/devices/platform/*.mali/utilisation"
        };
        for (String path : paths) {
            String s = readFirstLine(path);
            if (s == null) {
                continue;
            }
            try {
                double v = Double.parseDouble(s.trim());
                // Mali 的 utilisation 常带 "%" 号，也可能已经是 0~100
                if (v > 1.0) {
                    v = v / 100.0;
                }
                return v < 0 ? 0 : (v > 1 ? 1 : v);
            } catch (NumberFormatException e) {
                // 继续试下一个路径
            }
        }
        return null;
    }

    /** Intel DRM：/sys/class/drm/card0/engine/rcs0/busy 是累计纳秒。 */
    static Double intelGpuBusy() {
        Path base = Paths.get("/sys/class/drm");
        if (!Files.isDirectory(base)) {
            return null;
        }
        try {
            List<Path> cards = Files.list(base).filter(p -> p.getFileName().toString().matches("card\\d+")).collect(java.util.stream.Collectors.toList());
            for (Path card : cards) {
                Path engines = card.resolve("engine");
                if (!Files.isDirectory(engines)) {
                    continue;
                }
                try {
                    List<Path> es = Files.list(engines).collect(java.util.stream.Collectors.toList());
                    for (Path e : es) {
                        String busy = readFirstLine(e.resolve("busy").toString());
                        if (busy != null) {
                            // 只有第一次采样时无法算差值，先返回 0
                            return 0.0;
                        }
                    }
                } catch (IOException ignored) {
                    // 继续
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 忽略
        }
        return null;
    }

    /** GPU 温度（摄氏度）。 */
    public static double gpuTempC() {
        String[] paths = {
            "/sys/class/kgsl/kgsl-3d0/temp",
            "/sys/class/misc/mali0/device/temp",
            "/sys/class/devfreq/*.gpu/temp1_input"
        };
        for (String path : paths) {
            String s = readFirstLine(path);
            if (s == null) {
                continue;
            }
            try {
                double v = Double.parseDouble(s.trim());
                // Adreno 是毫摄氏度，Mali 是摄氏度
                if (v > 1000) {
                    v = v / 1000.0;
                }
                return v;
            } catch (NumberFormatException e) {
                // 继续
            }
        }
        // 退到 thermal zone
        Path thermal = Paths.get("/sys/class/thermal");
        if (Files.isDirectory(thermal)) {
            try {
                List<Path> zones = Files.list(thermal).collect(java.util.stream.Collectors.toList());
                for (Path z : zones) {
                    String type = readFirstLine(z.resolve("type").toString());
                    if (type != null && type.toLowerCase().contains("gpu")) {
                        long t = readLong(z.resolve("temp").toString(), -1);
                        if (t > 0) {
                            return t > 1000 ? t / 1000.0 : t;
                        }
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // 忽略
            }
        }
        return -1;
    }

    /** 是否跑在 Android / 手机端。 */
    public static boolean isMobile() {
        if (exists("/sys/class/kgsl") || exists("/sys/class/misc/mali0")) {
            return true;
        }
        if (exists("/system/build.prop") || exists("/dev/socket/qemud")) {
            return true;
        }
        String model = readFirstLine("/proc/device-tree/model");
        return model != null && model.toLowerCase().contains("android");
    }
    // ==================== 扩展指标（2026-12-06 加：最全采集） ====================

    /** CPU 当前频率（kHz，取各核最大值）。读不到返回 -1。 */
    public static long cpuFreqMaxKhz() {
        Path base = Paths.get("/sys/devices/system/cpu");
        if (!Files.isDirectory(base)) {
            return -1;
        }
        long max = -1;
        try {
            List<Path> cpus = Files.list(base).filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith("cpu") && n.length() > 3 && Character.isDigit(n.charAt(3));
            }).collect(java.util.stream.Collectors.toList());
            for (Path cpu : cpus) {
                Path f = cpu.resolve("cpufreq").resolve("scaling_cur_freq");
                if (!Files.exists(f)) {
                    f = cpu.resolve("cpufreq").resolve("cpuinfo_cur_freq");
                }
                long v = readLong(f.toString(), -1);
                if (v > max) {
                    max = v;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 忽略
        }
        return max;
    }

    /** CPU 温度（摄氏度，取 thermal zone 里 CPU 区）。读不到返回 -1。 */
    public static double cpuTempC() {
        Path thermal = Paths.get("/sys/class/thermal");
        if (!Files.isDirectory(thermal)) {
            return -1;
        }
        try {
            List<Path> zones = Files.list(thermal).filter(p -> p.getFileName().toString().startsWith("thermal_zone")).collect(java.util.stream.Collectors.toList());
            for (Path z : zones) {
                String type = readFirstLine(z.resolve("type").toString());
                if (type == null) {
                    continue;
                }
                String t = type.toLowerCase();
                if (t.contains("cpu") || t.contains("apc") || t.contains("cluster") || t.contains("core")) {
                    long v = readLong(z.resolve("temp").toString(), -1);
                    if (v > 0) {
                        return v > 1000 ? v / 1000.0 : v;
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 忽略
        }
        return -1;
    }

    /** 电池电量百分比（0~100）。读不到返回 -1。 */
    public static long batteryPct() {
        String[] paths = {
            "/sys/class/power_supply/battery/capacity",
            "/sys/class/power_supply/BAT0/capacity",
        };
        for (String path : paths) {
            long v = readLong(path, -1);
            if (v >= 0 && v <= 100) {
                return v;
            }
        }
        return -1;
    }

    /** 电池温度（摄氏度）。读不到返回 -1。 */
    public static double batteryTempC() {
        String[] paths = {
            "/sys/class/power_supply/battery/temp",
            "/sys/class/power_supply/BAT0/temp",
        };
        for (String path : paths) {
            long v = readLong(path, -1);
            if (v > 0) {
                // 通常是 0.1 摄氏度单位
                return v > 200 ? v / 10.0 : v;
            }
        }
        return -1;
    }

    /** GPU 当前频率（kHz）。读不到返回 -1。 */
    public static long gpuFreqKhz() {
        String[] paths = {
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
            "/sys/class/kgsl/kgsl-3d0/gpuclk",
            "/sys/class/misc/mali0/device/clock",
        };
        for (String path : paths) {
            long v = readLong(path, -1);
            if (v > 0) {
                return v;
            }
        }
        return -1;
    }

    /** 系统负载（/proc/loadavg 的 1 分钟值）。读不到返回 -1。 */
    public static double loadAvg1() {
        String s = readFirstLine("/proc/loadavg");
        if (s == null) {
            return -1;
        }
        try {
            return Double.parseDouble(s.split("\s+")[0]);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** 本进程 RSS（常驻内存，MB）。读不到返回 -1。 */
    public static long selfRssMb() {
        String s = read("/proc/self/status");
        if (s == null) {
            return -1;
        }
        for (String line : s.split("\n")) {
            if (line.startsWith("VmRSS:")) {
                try {
                    return Long.parseLong(line.replaceAll("[^0-9]", "")) / 1024;
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }
}
