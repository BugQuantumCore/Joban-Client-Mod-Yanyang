package com.lx862.jcm.mapping;

import com.lx862.jcm.mod.compat.SoundHelper;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Path;
import java.util.Optional;

/**
 * NeoForge implementation, Mojang mappings (1.21.x)
 */
public class LoaderImpl {
    public static boolean isRainingAt(Level world, BlockPos pos) {
        return world.isRainingAt(pos);
    }

    public static Path getConfigPath() {
        return FMLPaths.CONFIGDIR.get();
    }

    /** Get a block settings forcing it to be solid, as we don't want water to break our block. */
    public static net.minecraft.world.level.block.state.BlockBehaviour.Properties getSolidBlockSettings(net.minecraft.world.level.block.state.BlockBehaviour.Properties settings) {
        return settings;
    }

    public static Item getItemFromId(ResourceLocation id) {
#if MC_VERSION == "12104"
        // 1.21.2: Registry#get returns Optional<Holder.Reference>.
        return BuiltInRegistries.ITEM.get(id).map(Holder.Reference::value).orElse(null);
#else
        final Optional<Item> itm = Optional.ofNullable(BuiltInRegistries.ITEM.get(id));
        return itm.orElse(null);
#endif
    }

    public static ResourceLocation getIdFromItem(Item itm) {
        return BuiltInRegistries.ITEM.getKey(itm);
    }

    public static int getRedstoneLevel(Level world, BlockPos blockPos) {
        return world.getBestNeighborSignal(blockPos);
    }

    public static Style withClipboardContentText(Style style, String content) {
        return style.withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, content));
    }

    public static Style withURLContentText(Style style, String urlContent) {
        return style.withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, urlContent));
    }

    public static Style withHoverContentText(Style style, MutableComponent content) {
        return style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, content));
    }

    public static void playSound(Level world, ServerPlayer playerEntity, ResourceLocation soundId, SoundSource soundCategory, BlockPos blockPos, float volume, float pitch) {
        final SoundEvent event = SoundHelper.createSoundEvent(soundId);
        playerEntity.connection.send(
                new net.minecraft.network.protocol.game.ClientboundSoundPacket(
                        net.minecraft.core.Holder.direct(event), soundCategory, blockPos.getX(), blockPos.getY(), blockPos.getZ(), volume, pitch, world.getRandom().nextLong())
        );
    }

    public static String getBlockStateValue(BlockState blockState, String stateName) {
        Property<?> property = blockState.getBlock().getStateDefinition().getProperty(stateName);
        if (property == null) return null;
        return getNameFromProperty(blockState, property);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String getNameFromProperty(BlockState blockState, Property property) {
        final Comparable<?> value = blockState.getValue(property);
        return property.getName(value);
    }

    /* Server event bridge: JCM registers its own listeners instead of going
       through MTR's EventRegistryServer, whose NeoForge implementation keeps
       only one static callback per event and is overwritten by MTR's own
       registration. */
    public static void registerStartServerTick(Runnable runnable) {
        com.lx862.jcm.entrypoint.JCMNeoForgeServerEvents.START_SERVER_TICK.add(runnable);
    }

    public static void registerServerStarted(java.util.function.Consumer<net.minecraft.server.MinecraftServer> consumer) {
        com.lx862.jcm.entrypoint.JCMNeoForgeServerEvents.SERVER_STARTED.add(consumer);
    }

    public static void registerServerStopping(java.util.function.Consumer<net.minecraft.server.MinecraftServer> consumer) {
        com.lx862.jcm.entrypoint.JCMNeoForgeServerEvents.SERVER_STOPPING.add(consumer);
    }

    public static void registerEndWorldTick(java.util.function.Consumer<net.minecraft.server.level.ServerLevel> consumer) {
        com.lx862.jcm.entrypoint.JCMNeoForgeServerEvents.END_WORLD_TICK.add(consumer);
    }
}
