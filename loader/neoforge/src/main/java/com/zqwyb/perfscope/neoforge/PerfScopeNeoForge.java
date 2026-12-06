package com.zqwyb.perfscope.neoforge;

import com.zqwyb.perfscope.mc.PerfScope;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge 客户端入口。 */
@Mod(value = "m1b_perfscope", dist = Dist.CLIENT)
public final class PerfScopeNeoForge {

    public PerfScopeNeoForge() {
        PerfScope.get().start(FMLPaths.GAMEDIR.get());
        NeoForge.EVENT_BUS.register(ClientEvents.class);
    }

    public static final class ClientEvents {
        @SubscribeEvent
        public static void onClientTick(ClientTickEvent.Post event) {
            PerfScope.get().onTick();
        }
    }
}
