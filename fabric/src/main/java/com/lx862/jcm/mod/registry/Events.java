package com.lx862.jcm.mod.registry;

import com.lx862.jcm.mod.JCMClient;
import com.lx862.jcm.mod.config.JCMClientConfig;
import com.lx862.jcm.mod.data.JCMServerStats;
import com.lx862.mtrscripting.core.util.GlobalRegisterJS;
import com.lx862.jcm.mod.extra.JCMPatchForMTR;
import com.lx862.mtrscripting.mod.gui.hud.MTRScriptDebugOverlay;
import com.lx862.jcm.mod.resource.JCMResourceManager;
import com.lx862.mtrscripting.mod.resource.MtrScriptingResourceManager;
import com.lx862.jcm.mod.scripting.JCMScripting;
import com.lx862.mtrscripting.mod.impl.mtr.MTRContentScripting;
import com.lx862.mtrscripting.core.util.model.ModelManagerJS;
import com.lx862.mtrscripting.mod.impl.mtr.server.DoorDirectionManager;
import com.lx862.mtrscripting.mod.impl.mtr.server.PSDServerBindings;
import com.lx862.mtrscripting.mod.impl.mtr.vehicle.ServerDoorDirections;
import com.lx862.mtrscripting.mod.impl.mtr.vehicle.VehicleDataCache;
import com.lx862.jcm.mod.util.TextUtil;
import com.lx862.jcm.mapping.LoaderImpl;
import com.lx862.jcm.mapping.LoaderImplClient;
import com.lx862.jcm.mod.compat.TextHelper;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

public class Events {
    public static void register() {
        /* Yanyang: register through JCM's own loader bridge instead of MTR's
           EventRegistryServer/EventRegistryClient. On NeoForge both of MTR's
           facades are SINGLE-SLOT static fields; MTR's own MTRClient.init()
           (which registers its tick/join/server callbacks) simply overwrote
           JCM's callbacks whenever MTR constructed after JCM — a race that
           left the entire client tick (script reload pipeline, script upkeep,
           C++ attach, notice) and the server hooks silently dead. The bridge
           uses Fabric API / NeoForge's event bus directly (multi-listener). */
        LoaderImpl.registerStartServerTick(JCMServerStats::incrementGameTick);

        /* Yanyang: server-side door-opening-direction memory (the migrated
           self-learning). First start with this version scans every
           route-served platform of the save once — unloaded chunks included —
           stores the sides per route under the mtr data root, marks the
           scan so later boots never rescan, re-scans incrementally when
           platform blocks change (batch-tool safe), and answers client
           queries from the stored data. */
        LoaderImpl.registerServerStarted(DoorDirectionManager::onServerStarted);
        LoaderImpl.registerServerStopping(DoorDirectionManager::onServerStopping);
        LoaderImpl.registerEndWorldTick(DoorDirectionManager::onWorldTick);

        /* Yanyang/PSD: server-side PSD script binding storage — loads per
           dimension on first use, batches changes per tick and saves at shutdown. */
        LoaderImpl.registerStartServerTick(PSDServerBindings::onServerTick);
        LoaderImpl.registerServerStopping(PSDServerBindings::onServerStopping);
    }

    public static void registerClient() {
        /* "No C++ compiler" notice: an ANTE-style screen after startup plus
           a chat line after joining a world. Text follows the game language,
           falling back to en_us when the mod has no such language. */
        com.lx862.jcm.mod.registry.SafeRegistration.run("C++ compiler notice hook", () ->
        com.lx862.jcm.nativeapi.CppCompilerNotice.configure(new com.lx862.jcm.nativeapi.CppCompilerNotice.Notifier() {
            @Override
            public boolean showStartupScreen(String title, String[] lines, String button) {
                if (Minecraft.getInstance().getOverlay() != null) return false; /* still loading */
                /* The chat hint covers a missing system compiler after join,
                   but a bundled-GCC failure must surface the notice page even
                   if it happens once the player is already in a world. */
                if (Minecraft.getInstance().player != null && !com.lx862.jcm.nativeapi.CppScriptCompiler.bundledCompilerFailed()) return true;
                Minecraft.getInstance().setScreen(
                        new com.lx862.mtrscripting.mod.gui.screen.NoCppCompilerScreen(title, lines, button));
                return true;
            }

            @Override
            public boolean sendChat(String message) {
                if (Minecraft.getInstance().player == null) return false;
                Minecraft.getInstance().player.displayClientMessage(TextHelper.setStyle(
                        TextHelper.literal("[JCM] " + message),
                        net.minecraft.network.chat.Style.EMPTY.withColor(ChatFormatting.YELLOW)), false);
                return true;
            }
        }));

        LoaderImplClient.registerClientTickStart(() -> {
          try {
            /* Yanyang: consume the deferred post-reload script pipeline (set by
               onClientReloadResource below) as soon as the resource reload is
               actually over — the overlay being gone means the whole first
               reload (or an F3+T reload) completed. Running it here keeps the
               pipeline on the render thread and ahead of every other tick
               consumer, but OUT of the reload itself. */
            if (pendingPostReloadScriptPipeline.get() && Minecraft.getInstance().getOverlay() == null) {
                runPostReloadScriptPipeline();
            }
            JCMClient.getMcMetaManager().tick();
            JCMScripting.tick();
            MTRContentScripting.tick();
            VehicleDataCache.tick();
            JCMPatchForMTR.tick();
            com.lx862.jcm.mod.scripting.psd.PSDClientBindings.tick();

            if(Minecraft.getInstance().level == null) {
                VehicleDataCache.clearData();
                com.lx862.jcm.mod.scripting.psd.PSDWallScanner.reset();
                com.lx862.jcm.mod.scripting.psd.PSDRouteStopCache.reset();
                com.lx862.jcm.mod.scripting.psd.PSDWrapper.PSDStationWrapper.resetCache();
                com.lx862.jcm.mod.scripting.psd.PSDClientBindings.reset();
                /* Yanyang: drop the cached server door-direction answers
                   while out of a world; a fresh join re-requests what the
                   render path actually needs. (The old client-side on-disk
                   learning is gone — the memory now lives on the server.) */
                ServerDoorDirections.reset();
                /* Script global state must not cross worlds either — a script
                   on server B would otherwise read values cached from server A. */
                GlobalRegisterJS.reset();
                com.lx862.mtrscripting.mod.impl.mtr.util.ante.ANTESoundHelperJS.resetAll();
            }
            /* Peripheral tick work last and each step isolated: a failure
               here must never skip the script instance upkeep above (review #8). */
            com.lx862.jcm.mod.registry.SafeRegistration.run("pending C++ script attachment", com.lx862.jcm.nativeapi.NativeScriptManager::flushPendingCppModules);
            com.lx862.jcm.mod.registry.SafeRegistration.run("C++ compiler notice", com.lx862.jcm.nativeapi.CppCompilerNotice::tick);
            com.lx862.jcm.mod.registry.SafeRegistration.run("C++ compiler lease heartbeat", com.lx862.jcm.nativeapi.CppScriptCompiler::tickHeartbeat);
          } catch (Throwable t) {
            /* One bad tick consumer must not silently kill the rest of the
               client tick (or leave the reload pipeline half-applied). */
            com.lx862.jcm.mod.util.JCMLogger.error("[JCM] Client tick handler failed", t);
          }
        });

        LoaderImplClient.registerClientJoin(() -> {
            /* On behalf of MTR Scripting */
            MTRContentScripting.getScriptManager().scriptErrorNotifier.flush();
            JCMScripting.getScriptManager().scriptErrorNotifier.flush();
            JCMPatchForMTR.clearClientCaches();
            com.lx862.jcm.mod.registry.SafeRegistration.run("C++ compiler notice join", com.lx862.jcm.nativeapi.CppCompilerNotice::onJoin);
        });

        LoaderImplClient.registerClientTickEnd(() -> {
            /* consumeClick() (edge-triggered) instead of isDown() (level): a
               held key used to re-trigger 20 times per second — holding the
               debug reload key re-parsed every JS script and re-dlopen'd every
               C++ module 20 times per second, freezing the client for the
               whole hold. */
            if(JCMClientConfig.INSTANCE.scripting.scriptDebugMode.value() && KeyBinds.SCRIPT_DEBUG_SOURCE_PREV.consumeClick()) {
                MTRScriptDebugOverlay.previousSource();
            }
            if(JCMClientConfig.INSTANCE.scripting.scriptDebugMode.value() && KeyBinds.SCRIPT_DEBUG_SOURCE_NEXT.consumeClick()) {
                MTRScriptDebugOverlay.nextSource();
            }
            if(JCMClientConfig.INSTANCE.scripting.scriptDebugMode.value() && KeyBinds.SCRIPT_DEBUG_RELOAD.consumeClick()) {
                boolean isShiftPressed = Minecraft.getInstance().options.keyShift.isDown();
                boolean isCtrlPressed = Minecraft.getInstance().options.keySprint.isDown();
                if(!isShiftPressed && !isCtrlPressed) return;
                boolean shouldReloadJCM = isShiftPressed;

                if(Minecraft.getInstance().player != null) {
                    MutableComponent prefix = TextUtil.literal("[JCM] ").withStyle(ChatFormatting.AQUA);

                    if(shouldReloadJCM) {
                        Minecraft.getInstance().player.displayClientMessage((TextHelper.append(prefix, TextUtil.literal("Reloading all JCM PIDS Scripts...").withStyle(ChatFormatting.YELLOW))), false);
                    } else {
                        Minecraft.getInstance().player.displayClientMessage((TextHelper.append(prefix, TextUtil.literal("Reloading all MTR Scripts...").withStyle(ChatFormatting.YELLOW))), false);
                    }
                }

                if(shouldReloadJCM) {
                    JCMScripting.reset();
                    JCMResourceManager.reload();
                } else {
                    /* Yanyang: reset the C++ runtime on this path too — the
                       same reasons onClientReloadResource() does it apply
                       here, only worse: without it this keybind re-parses
                       the JS scripts while every dlopen'd C++ module stays
                       running (an updated .so with the same script id is
                       silently ignored), and the native instance-id cache
                       keeps serving ids the bridge has long forgotten
                       (ERR_INSTANCE, permanently blank train LCDs) — the
                       user pressing this very key to "fix" a dead LCD
                       could never revive it. */
                    com.lx862.jcm.nativeapi.NativeScriptManager.reload();
                    MTRContentScripting.reset();
                    MtrScriptingResourceManager.reload();
                }
            }
        });

        LoaderImplClient.registerClientHudRender(guiGraphics -> {
            MTRScriptDebugOverlay.render(new com.lx862.jcm.mod.render.GraphicsHolder(guiGraphics));
        });
    }

    /* Yanyang: on NeoForge, MTR-Yanyang runs its ENTIRE custom resource
       reload (vehicle/sign/rail/object/lift scan, async parse drain, preload)
       from the blocks.png TextureAtlasStitchedEvent — i.e. in the MIDDLE of
       the first resource reload's apply phase, with every remaining atlas
       and reload listener queued behind it. JCM's TAIL hook on that reload
       used to re-parse every JS script and rediscover every C++ module
       synchronously inside the same event, so the loading overlay (the red
       Mojang screen) stayed frozen for the whole pipeline — and on large
       modpacks the first class-loading of the pipeline's classes under
       Sinytra Connector could freeze that window indefinitely (no log line
       between MTR's "Loaded N lifts" and "[MTR Scripting via JCM] Loading
       MTR scripts...", 2026-12-04 report). This flag defers the pipeline:
       the reload itself now finishes first, and the pipeline runs on the
       first client tick after the overlay is gone (title screen, before any
       world can be joined). Fabric gets the same shape for F3+T: the
       reload completes, scripts re-parse one tick later — still on the
       render thread, still before the next frame is rendered. */
    private static final java.util.concurrent.atomic.AtomicBoolean pendingPostReloadScriptPipeline =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** Set from the CustomResourceLoaderMixin TAIL hook on every MTR custom
     *  resource reload; see {@link #pendingPostReloadScriptPipeline}. */
    public static void onClientReloadResource() {
        pendingPostReloadScriptPipeline.set(true);
    }

    /** Isolates one pipeline step: a throwing reset must NOT silently skip
     *  every later reset (half-reset state = stale scripts / stale native
     *  model handles). Log it and carry on. */
    private static void safeStep(String label, Runnable step) {
        try {
            step.run();
        } catch (Throwable t) {
            com.lx862.jcm.mod.util.JCMLogger.error("[JCM] Post-reload pipeline step " + label + " failed", t);
        }
    }

    /** The actual post-reload script pipeline, previously run inline from
     *  {@link #onClientReloadResource()}. Runs on the render thread via the
     *  start-client-tick handler once the resource reload is over. */
    private static void runPostReloadScriptPipeline() {
        if (!pendingPostReloadScriptPipeline.compareAndSet(true, false)) return;
        com.lx862.jcm.mod.util.JCMLogger.info("[JCM] Resource reload finished — reloading JCM/MTR scripts (deferred off the reload hook)");
        safeStep("PSDScriptRenderer.reset", com.lx862.jcm.mod.scripting.psd.PSDScriptRenderer::reset);
        /* Yanyang: reset the C++ script runtime BEFORE the JS side re-parses.
           Without this, F3+T kept every dlopen'd module running (an updated
           .so with the same script id was silently ignored — the declaration
           guard in loadManyFromDeclaration is idempotent), SKIPPED/INPUTS
           entries for removed packs leaked forever, and NativeHost kept
           model handles that ModelManagerJS.reset() below was about to
           close — a use-after-free on the render thread for every native
           draw call after the reload. reload() disposes the modules,
           clears the per-instance states, draw registries and driver
           memos, and drops the NativeHost model/texture references first. */
        safeStep("NativeScriptManager.reload", com.lx862.jcm.nativeapi.NativeScriptManager::reload);
        safeStep("JCMScripting.reset", JCMScripting::reset);
        safeStep("MTRContentScripting.reset", MTRContentScripting::reset);
        safeStep("ModelManagerJS.reset", ModelManagerJS::reset);
        safeStep("GlobalRegisterJS.reset", GlobalRegisterJS::reset);
        safeStep("MtrScriptingResourceManager.reload", MtrScriptingResourceManager::reload);
        safeStep("JCMResourceManager.reload", JCMResourceManager::reload);
    }
}
