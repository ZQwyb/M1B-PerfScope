package com.zqwyb.perfscope.fabric;

import com.zqwyb.perfscope.mc.PerfScope;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** Fabric 客户端入口。 */
public final class PerfScopeFabricClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        PerfScope.get().start(net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir());
        ClientTickEvents.END_CLIENT_TICK.register(client -> PerfScope.get().onTick());
    }
}
