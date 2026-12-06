package com.zqwyb.perfscope.forge;

import com.zqwyb.perfscope.mc.PerfScope;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.event.TickEvent;

/** Forge 客户端入口。 */
@Mod("m1b_perfscope")
public final class PerfScopeForge {

    public PerfScopeForge() {
        PerfScope.get().start(FMLPaths.GAMEDIR.get());
    }

    @Mod.EventBusSubscriber(modid = "m1b_perfscope", value = Dist.CLIENT)
    public static final class ClientEvents {
        @SubscribeEvent
        public static void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                PerfScope.get().onTick();
            }
        }
    }
}
