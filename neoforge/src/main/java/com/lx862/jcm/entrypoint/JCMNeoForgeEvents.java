package com.lx862.jcm.entrypoint;

import com.lx862.jcm.mapping.LoaderImplClient;
import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.resource.ScriptPipelineReloadListener;
import net.minecraft.server.packs.PackType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
#if MC_VERSION == "12104"
/* NeoForge 21.4.84+ (PR #1915) replaced RegisterClientReloadListenersEvent
   with the sorted AddClientReloadListenersEvent, whose addListener requires
   an explicit id. 1.21.1 still ships the old event. */
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
#else
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
#endif
import net.neoforged.neoforge.event.AddPackFindersEvent;

/**
 * NeoForge mod-bus event handlers (client).
 *
 * <p>Flushes the builtin resource pack overrides recorded by
 * {@link LoaderImplClient#addPackOverride} into the pack repository while it
 * is being assembled. The shared code records the packs during client mod
 * construction (before any mod-bus event fires), so by the time
 * {@link AddPackFindersEvent} arrives the list is complete.
 */
@EventBusSubscriber(modid = Constants.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class JCMNeoForgeEvents {

    private JCMNeoForgeEvents() {
    }

    @SubscribeEvent
    public static void addPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() == PackType.CLIENT_RESOURCES) {
            LoaderImplClient.flushPendingPackOverrides(event);
        }
    }

    /**
     * Registers the loader-neutral trigger for the deferred script pipeline.
     * The MTR {@code CustomResourceLoader} TAIL mixin is not dependable under
     * Sinytra Connector (MTR classes can be resolved before the mixin config
     * attaches), so Minecraft's own client reload listener is the reliable
     * signal. {@link com.lx862.jcm.mod.registry.Events#onClientReloadResource()}
     * only sets an idempotent flag.
     */
#if MC_VERSION == "12104"
    @SubscribeEvent
    public static void registerClientReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(Constants.id("script_pipeline"), ScriptPipelineReloadListener.INSTANCE);
    }
#else
    @SubscribeEvent
    public static void registerClientReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(ScriptPipelineReloadListener.INSTANCE);
    }
#endif
}
