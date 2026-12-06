package com.zqwyb.perfscope.core;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 设备静态画像：每次启动采一次，随每批上报。
 *
 * <p>硬性约束：不得包含任何可直接定位到个人的信息。
 * 不采集 MC 用户名 / UUID / IP / 聊天内容 / 模组名 / 坐标原值。</p>
 */
public final class DeviceProfile {

    /** 本地随机 UUID，与 MC 账号零关联；玩家可在配置里一键重置。 */
    public final String deviceId;
    public final String gpuRenderer;
    public final String gpuVendor;
    public final String glVersion;
    public final String glApi;
    public final String cpuModel;
    public final int cpuCores;
    public final long memTotalBytes;
    public final String osName;
    public final String osVersion;
    public final boolean mobile;
    public final String launcher;
    public final String mcVersion;
    public final String loader;
    public final String javaVersion;
    public final String modpackHash;
    public final int screenWidth;
    public final int screenHeight;
    public final int renderDistance;
    public final boolean shadersOn;
    /** GL 扩展列表的哈希（判断有没有 timer_query 等能力，不上传扩展原文） */
    public final String glExtensionsHash;

    public DeviceProfile(Builder b) {
        this.deviceId = b.deviceId;
        this.gpuRenderer = b.gpuRenderer;
        this.gpuVendor = b.gpuVendor;
        this.glVersion = b.glVersion;
        this.glApi = b.glApi;
        this.cpuModel = b.cpuModel;
        this.cpuCores = b.cpuCores;
        this.memTotalBytes = b.memTotalBytes;
        this.osName = b.osName;
        this.osVersion = b.osVersion;
        this.mobile = b.mobile;
        this.launcher = b.launcher;
        this.mcVersion = b.mcVersion;
        this.loader = b.loader;
        this.javaVersion = b.javaVersion;
        this.modpackHash = b.modpackHash;
        this.screenWidth = b.screenWidth;
        this.screenHeight = b.screenHeight;
        this.renderDistance = b.renderDistance;
        this.shadersOn = b.shadersOn;
        this.glExtensionsHash = b.glExtensionsHash;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("device_id", deviceId);
        m.put("gpu_renderer", gpuRenderer);
        m.put("gpu_vendor", gpuVendor);
        m.put("gl_version", glVersion);
        m.put("gl_api", glApi);
        m.put("gl_ext_hash", glExtensionsHash);
        m.put("cpu_model", cpuModel);
        m.put("cpu_cores", cpuCores);
        m.put("mem_total", memTotalBytes);
        m.put("os", osName + " " + osVersion);
        m.put("mobile", mobile);
        m.put("launcher", launcher);
        m.put("mc_version", mcVersion);
        m.put("loader", loader);
        m.put("java", javaVersion);
        m.put("modpack_hash", modpackHash);
        m.put("screen", screenWidth + "x" + screenHeight);
        m.put("render_distance", renderDistance);
        m.put("shaders", shadersOn);
        return m;
    }

    public static final class Builder {
        public String deviceId = "";
        public String gpuRenderer = "unknown";
        public String gpuVendor = "unknown";
        public String glVersion = "unknown";
        public String glApi = "unknown";
        public String cpuModel = "unknown";
        public int cpuCores = 0;
        public long memTotalBytes = 0;
        public String osName = "unknown";
        public String osVersion = "";
        public boolean mobile = false;
        public String launcher = "unknown";
        public String mcVersion = "unknown";
        public String loader = "unknown";
        public String javaVersion = "unknown";
        public String modpackHash = "";
        public int screenWidth = 0;
        public int screenHeight = 0;
        public int renderDistance = 0;
        public boolean shadersOn = false;
        public String glExtensionsHash = "";

        public DeviceProfile build() {
            return new DeviceProfile(this);
        }
    }
}
