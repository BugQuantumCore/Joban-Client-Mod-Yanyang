package com.lx862.jcm.mapping;

import com.lx862.jcm.mixin.mtrscripting.NativeImageAccessor;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.ResourcePackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphics;
import java.util.function.Consumer;
#if MC_VERSION > "12101"
import net.fabricmc.fabric.api.client.rendering.v1.HudLayerRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.IdentifiedLayer;
#else
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
#endif
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.culling.Frustum;

/**
 * Fabric implementation, Mojang mappings (1.21.x)
 */
public class LoaderImplClient {
    public static List<Player> getWorldPlayers(ClientLevel world) {
        List<Player> players = new ArrayList<>();
        for (AbstractClientPlayer entity : world.players()) {
            players.add(entity);
        }
        return players;
    }

    public static Vec3 getEntityVelocity(Entity entity) {
        return entity.getDeltaMovement();
    }

    public static long getNativeImagePointer(NativeImage nativeImage) {
        return ((NativeImageAccessor) (Object) nativeImage).getPointer();
    }

    public static void addPackOverride(ResourceLocation id, String modid) {
        ResourceManagerHelper.registerBuiltinResourcePack(id, FabricLoader.getInstance().getModContainer(modid).orElseThrow(), ResourcePackActivationType.ALWAYS_ENABLED);
    }

    public static int getCameraMode() {
        final net.minecraft.client.CameraType cameraType = Minecraft.getInstance().options.getCameraType();
        return cameraType == net.minecraft.client.CameraType.FIRST_PERSON ? 1 : cameraType == net.minecraft.client.CameraType.THIRD_PERSON_BACK ? 2 : 3;
    }

    public static boolean isFrustumVisible(AABB box) {
        final net.minecraft.client.renderer.culling.Frustum frustum = ((com.lx862.jcm.mixin.mtrpatch.WorldRendererAccessor) Minecraft.getInstance().levelRenderer).jsblock$getFrustum();
        return frustum == null || frustum.isVisible(box);
    }

    /* Client event bridge — see Events.registerClient(). MTR's
       EventRegistryClient on NeoForge stores a single callback per event, so
       JCM must not register its tick/join/HUD handlers through it. */
    public static void registerClientTickStart(Runnable runnable) {
        ClientTickEvents.START_CLIENT_TICK.register(client -> runnable.run());
    }

    public static void registerClientTickEnd(Runnable runnable) {
        ClientTickEvents.END_CLIENT_TICK.register(client -> runnable.run());
    }

    public static void registerClientJoin(Runnable runnable) {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> runnable.run());
    }

    public static void registerClientHudRender(Consumer<GuiGraphics> consumer) {
#if MC_VERSION > "12101"
        HudLayerRegistrationCallback.EVENT.register(layeredDrawerWrapper -> layeredDrawerWrapper.attachLayerBefore(
                IdentifiedLayer.CHAT,
                ResourceLocation.fromNamespaceAndPath(com.lx862.jcm.mod.Constants.MOD_ID, "jcm_hud"),
                (guiGraphics, delta) -> consumer.accept(guiGraphics)));
#else
        HudRenderCallback.EVENT.register((guiGraphics, delta) -> consumer.accept(guiGraphics));
#endif
    }
}
