package com.lx862.jcm.mod.registry;

import com.lx862.jcm.mapping.LoaderImplClient;
import com.lx862.jcm.mod.Constants;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.level.block.Block;
import org.mtr.MTRClient;
import org.mtr.registry.ObjectHolder;
import org.mtr.registry.RegistryClient;

import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;

/**
 * Client-side registration facade for the MTR 4.1 static registry API.
 */
public class JCMRegistryClient {

    public static void setupPacketClient() {
        // MTR 4.1: MTRClient.init() registers the S2C receiver for the shared
        // mtr:packet_s2c channel itself (RegistryClient.setupPackets). Client
        // entrypoints also run in alphabetical mod-id order (jsblock before mtr),
        // so calling it here would double-register the receiver and crash
        // MTRClient.init() later in the client entrypoint stage.
    }

    public static <U extends BlockEntity> void registerBlockEntityRenderer(ObjectHolder<BlockEntityType<U>> blockEntityType, BlockEntityRendererProvider<? super U> rendererInstance) {
        RegistryClient.registerBlockEntityRenderer(blockEntityType, rendererInstance);
    }

    public static void registerBlockRenderType(RenderType renderLayer, ObjectHolder<Block>... blocks) {
        for(ObjectHolder<Block> block : blocks) {
            RegistryClient.registerBlockRenderType(renderLayer, block);
        }
    }

    public static void registerStationColoredBlock(ObjectHolder<Block>... blocks) {
        RegistryClient.registerBlockColors((blockState, blockRenderView, blockPos, i) -> MTRClient.getStationColor(blockPos), blocks);
    }

    public static void register() {
        /* Each step is isolated: one failing registration (e.g. an
           ObjectHolder not yet populated) must not skip the renderers or
           networking that follow it. */
        SafeRegistration.run("client events", Events::registerClient);
        SafeRegistration.run("client blocks", Blocks::registerClient);
        SafeRegistration.run("block entity renderers", BlockEntityRenderers::registerClient);
        SafeRegistration.run("client networking", Networking::registerClient);
        SafeRegistration.run("key binds", KeyBinds::registerClient);
        SafeRegistration.run("builtin resource pack override",
                () -> LoaderImplClient.addPackOverride(Constants.id("jsblock_override"), Constants.MOD_ID));
    }
}
