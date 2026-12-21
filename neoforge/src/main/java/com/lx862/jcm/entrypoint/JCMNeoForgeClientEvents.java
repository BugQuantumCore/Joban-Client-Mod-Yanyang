package com.lx862.jcm.entrypoint;

import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.util.JCMLogger;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * NeoForge game-bus handlers for JCM's client callbacks.
 *
 * <p>Why JCM has its own subscriber: MTR's {@code EventRegistryClient} is
 * single-slot on NeoForge ({@code MainEventBusClient.startClientTickRunnable = runnable}),
 * and MTR's own {@code MTRClient.init()} registers its tick/join/HUD callbacks
 * too. Whichever mod constructs second overwrote the other's callback — in the
 * field this silently killed JCM's entire client tick (script reload pipeline,
 * script upkeep, C++ attach, compiler notice) and client join handler whenever
 * MTR won the NeoForge parallel mod-construction race. NeoForge's event bus
 * fans out to every listener, so JCM keeps its own lists here.</p>
 */
@EventBusSubscriber(modid = Constants.MOD_ID, bus = EventBusSubscriber.Bus.GAME, value = Dist.CLIENT)
public final class JCMNeoForgeClientEvents {
    private JCMNeoForgeClientEvents() {
    }

    public static final List<Runnable> CLIENT_TICK_START = new CopyOnWriteArrayList<>();
    public static final List<Runnable> CLIENT_TICK_END = new CopyOnWriteArrayList<>();
    public static final List<Runnable> CLIENT_JOIN = new CopyOnWriteArrayList<>();
    public static final List<Consumer<GuiGraphics>> CLIENT_HUD_RENDER = new CopyOnWriteArrayList<>();

    @SubscribeEvent
    public static void onClientTickStart(ClientTickEvent.Pre event) {
        runAll(CLIENT_TICK_START);
    }

    @SubscribeEvent
    public static void onClientTickEnd(ClientTickEvent.Post event) {
        runAll(CLIENT_TICK_END);
    }

    @SubscribeEvent
    public static void onClientJoin(ClientPlayerNetworkEvent.LoggingIn event) {
        runAll(CLIENT_JOIN);
    }

    @SubscribeEvent
    public static void onRenderHud(RenderGuiEvent.Pre event) {
        for (Consumer<GuiGraphics> consumer : CLIENT_HUD_RENDER) {
            try {
                consumer.accept(event.getGuiGraphics());
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Client HUD render handler failed", t);
            }
        }
    }

    private static void runAll(List<Runnable> runnables) {
        for (Runnable runnable : runnables) {
            try {
                runnable.run();
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Client event handler failed", t);
            }
        }
    }
}
