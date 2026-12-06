package com.zqwyb.perfscope.fabric;

import com.zqwyb.perfscope.mc.PerfScope;
import net.fabricmc.api.ClientModInitializer;

/**
 * Fabric 客户端入口。
 *
 * <p>只依赖 fabric-loader：采样在 PerfScope 自带的 1 Hz daemon 线程里做，
 * 不需要 fabric-api 的 tick 事件，也就不需要引入它的 access widener
 * （Loom 1.19 只认 official 命名空间，会直接构建失败）。</p>
 */
public final class PerfScopeFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        PerfScope.get().start(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir());
    }
}
