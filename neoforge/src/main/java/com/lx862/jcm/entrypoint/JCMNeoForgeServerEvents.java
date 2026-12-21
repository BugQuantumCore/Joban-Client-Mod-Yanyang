package com.lx862.jcm.entrypoint;

import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.util.JCMLogger;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * NeoForge game-bus handlers for JCM's server callbacks. Same single-slot
 * overwrite problem as {@link JCMNeoForgeClientEvents}, but for MTR's
 * {@code EventRegistryServer} (its NeoForge implementation also keeps one
 * static callback per event, and MTR registers its own server tick/lifecycle
 * callbacks through it).
 */
@EventBusSubscriber(modid = Constants.MOD_ID, bus = EventBusSubscriber.Bus.GAME)
public final class JCMNeoForgeServerEvents {
    private JCMNeoForgeServerEvents() {
    }

    public static final List<Runnable> START_SERVER_TICK = new CopyOnWriteArrayList<>();
    public static final List<Consumer<MinecraftServer>> SERVER_STARTED = new CopyOnWriteArrayList<>();
    public static final List<Consumer<MinecraftServer>> SERVER_STOPPING = new CopyOnWriteArrayList<>();
    public static final List<Consumer<ServerLevel>> END_WORLD_TICK = new CopyOnWriteArrayList<>();

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        for (Consumer<MinecraftServer> consumer : SERVER_STARTED) {
            try {
                consumer.accept(event.getServer());
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Server started handler failed", t);
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        for (Consumer<MinecraftServer> consumer : SERVER_STOPPING) {
            try {
                consumer.accept(event.getServer());
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Server stopping handler failed", t);
            }
        }
    }

    @SubscribeEvent
    public static void onServerTickStart(ServerTickEvent.Pre event) {
        for (Runnable runnable : START_SERVER_TICK) {
            try {
                runnable.run();
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Server tick handler failed", t);
            }
        }
    }

    @SubscribeEvent
    public static void onWorldTickEnd(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) return;
        for (Consumer<ServerLevel> consumer : END_WORLD_TICK) {
            try {
                consumer.accept(serverLevel);
            } catch (Throwable t) {
                JCMLogger.error("[JCM] Server world tick handler failed", t);
            }
        }
    }
}
