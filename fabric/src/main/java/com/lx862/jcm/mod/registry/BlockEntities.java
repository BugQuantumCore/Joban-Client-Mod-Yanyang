package com.lx862.jcm.mod.registry;

import com.lx862.jcm.mod.block.entity.*;
import com.lx862.jcm.mod.registry.Blocks;
import com.lx862.jcm.mod.util.JCMLogger;
import org.mtr.registry.ObjectHolder;
import net.minecraft.world.level.block.entity.BlockEntityType;

public final class BlockEntities {
    public static final ObjectHolder<BlockEntityType<APGDoorDRLBlockEntity>> APG_DOOR_DRL = JCMRegistry.registerBlockEntity("apg_door_1", APGDoorDRLBlockEntity::new, Blocks.APG_DOOR_DRL);
    public static final ObjectHolder<BlockEntityType<AutoIronDoorBlockEntity>> AUTO_IRON_DOOR = JCMRegistry.registerBlockEntity("auto_iron_door", AutoIronDoorBlockEntity::new, Blocks.AUTO_IRON_DOOR);
    public static final ObjectHolder<BlockEntityType<APGGlassDRLBlockEntity>> APG_GLASS_DRL = JCMRegistry.registerBlockEntity("apg_glass_1", APGGlassDRLBlockEntity::new, Blocks.APG_GLASS_DRL);
    public static final ObjectHolder<BlockEntityType<DepartureTimerBlockEntity>> DEPARTURE_TIMER = JCMRegistry.registerBlockEntity("departure_timer", DepartureTimerBlockEntity::new, Blocks.DEPARTURE_TIMER);
    public static final ObjectHolder<BlockEntityType<FareSaverBlockEntity>> FARE_SAVER = JCMRegistry.registerBlockEntity("faresaver_1", FareSaverBlockEntity::new, Blocks.FARE_SAVER);
    public static final ObjectHolder<BlockEntityType<SignalBlockInvertedEntityRedAbove>> SIGNAL_LIGHT_INVERTED_RED_ABOVE = JCMRegistry.registerBlockEntity("signal_light_inverted_1", SignalBlockInvertedEntityRedAbove::new, Blocks.SIGNAL_LIGHT_INVERTED_RED_ABOVE);
    public static final ObjectHolder<BlockEntityType<SignalBlockInvertedEntityRedBelow>> SIGNAL_LIGHT_INVERTED_RED_BELOW = JCMRegistry.registerBlockEntity("signal_light_inverted_2", SignalBlockInvertedEntityRedBelow::new, Blocks.SIGNAL_LIGHT_INVERTED_RED_BOTTOM);
    public static final ObjectHolder<BlockEntityType<StaticSignalLightBlockEntity>> SIGNAL_LIGHT_RED_BELOW = JCMRegistry.registerBlockEntity("signal_light_red_1", (blockPos, blockState) -> new StaticSignalLightBlockEntity(StaticSignalLightBlockEntity.SignalType.RED_BELOW, blockPos, blockState), Blocks.STATIC_SIGNAL_LIGHT_RED_BELOW);
    public static final ObjectHolder<BlockEntityType<StaticSignalLightBlockEntity>> SIGNAL_LIGHT_RED_TOP = JCMRegistry.registerBlockEntity("signal_light_red_2", (blockPos, blockState) -> new StaticSignalLightBlockEntity(StaticSignalLightBlockEntity.SignalType.RED_TOP, blockPos, blockState), Blocks.STATIC_SIGNAL_LIGHT_RED_TOP);
    public static final ObjectHolder<BlockEntityType<StaticSignalLightBlockEntity>> SIGNAL_LIGHT_BLUE = JCMRegistry.registerBlockEntity("signal_light_blue", (blockPos, blockState) -> new StaticSignalLightBlockEntity(StaticSignalLightBlockEntity.SignalType.BLUE, blockPos, blockState), Blocks.STATIC_SIGNAL_LIGHT_BLUE);
    public static final ObjectHolder<BlockEntityType<StaticSignalLightBlockEntity>> SIGNAL_LIGHT_GREEN = JCMRegistry.registerBlockEntity("signal_light_green", (blockPos, blockState) -> new StaticSignalLightBlockEntity(StaticSignalLightBlockEntity.SignalType.GREEN, blockPos, blockState), Blocks.STATIC_SIGNAL_LIGHT_GREEN);
    public static final ObjectHolder<BlockEntityType<SubsidyMachineBlockEntity>> SUBSIDY_MACHINE = JCMRegistry.registerBlockEntity("subsidy_machine", SubsidyMachineBlockEntity::new, Blocks.SUBSIDY_MACHINE);
    public static final ObjectHolder<BlockEntityType<OperatorButtonBlockEntity>> OPERATOR_BUTTON = JCMRegistry.registerBlockEntity("operator_button", OperatorButtonBlockEntity::new, Blocks.OPERATOR_BUTTON);
    public static final ObjectHolder<BlockEntityType<SoundLooperBlockEntity>> SOUND_LOOPER = JCMRegistry.registerBlockEntity("sound_looper", SoundLooperBlockEntity::new, Blocks.SOUND_LOOPER);
    public static final ObjectHolder<BlockEntityType<ButterflyLightBlockEntity>> BUTTERFLY_LIGHT = JCMRegistry.registerBlockEntity("butterfly_light", ButterflyLightBlockEntity::new, Blocks.BUTTERFLY_LIGHT);
    public static final ObjectHolder<BlockEntityType<KCRStationNameSignBlockEntity>> KCR_STATION_NAME_SIGN = JCMRegistry.registerBlockEntity("kcr_name_sign", (blockPos, blockState) -> new KCRStationNameSignBlockEntity(blockPos, blockState, false), Blocks.KCR_STATION_NAME_SIGN);
    public static final ObjectHolder<BlockEntityType<KCRStationNameSignBlockEntity>> KCR_STATION_NAME_SIGN_STATION_COLOR = JCMRegistry.registerBlockEntity("kcr_name_sign_station_color", (blockPos, blockState) -> new KCRStationNameSignBlockEntity(blockPos, blockState, true), Blocks.KCR_STATION_NAME_SIGN_STATION_COLOR);
    public static final ObjectHolder<BlockEntityType<LCDPIDSBlockEntity>> LCD_PIDS = JCMRegistry.registerBlockEntity("pids_4a", LCDPIDSBlockEntity::new, Blocks.LCD_PIDS);
    public static final ObjectHolder<BlockEntityType<PIDSProjectorBlockEntity>> PIDS_PROJECTOR = JCMRegistry.registerBlockEntity("pids_projector", PIDSProjectorBlockEntity::new, Blocks.PIDS_PROJECTOR);
    // MTR 4.1 registers addon content through RegistryServer, which places every id in the
    // mtr: namespace (MTRNeoForge.BLOCK_ENTITY_TYPES / BuiltInRegistries under MTR.MOD_ID).
    // MTR's own vertical PIDS already owns "pids_4" (BlockEntityTypes.PIDS_VERTICAL_1), so
    // reusing it here made NeoForge's DeferredRegister throw "Duplicate registration pids_4"
    // at startup (crash report 2026-12-02) and silently clobbered the type on Fabric.
    // "pids_1a" matches this block's registry id and cannot collide with MTR's pids_1..4 set.
    public static final ObjectHolder<BlockEntityType<PIDS1ABlockEntity>> PIDS_1A = JCMRegistry.registerBlockEntity("pids_1a", PIDS1ABlockEntity::new, Blocks.PIDS_1A);
    public static final ObjectHolder<BlockEntityType<RVPIDSBlockEntity>> RV_PIDS = JCMRegistry.registerBlockEntity("pids_5", RVPIDSBlockEntity::new, Blocks.RV_PIDS);
    public static final ObjectHolder<BlockEntityType<RVPIDSSIL1BlockEntity>> RV_PIDS_SIL_1 = JCMRegistry.registerBlockEntity("pids_rv_sil", RVPIDSSIL1BlockEntity::new, Blocks.RV_PIDS_SIL_1);
    public static final ObjectHolder<BlockEntityType<RVPIDSSIL2BlockEntity>> RV_PIDS_SIL_2 = JCMRegistry.registerBlockEntity("pids_rv_sil_2", RVPIDSSIL2BlockEntity::new, Blocks.RV_PIDS_SIL_2);
    public static final ObjectHolder<BlockEntityType<StationNameStandingBlockEntity>> STATION_NAME_STANDING = JCMRegistry.registerBlockEntity("station_name_tall_stand", StationNameStandingBlockEntity::new, Blocks.STATION_NAME_STANDING);
    public static final ObjectHolder<BlockEntityType<TMLEmergencyStopButtonWallBlockEntity>> TML_EMG_STOP_BUTTON_WALL = JCMRegistry.registerBlockEntity("tml_emg_stop_button_wall", TMLEmergencyStopButtonWallBlockEntity::new, Blocks.TML_EMG_STOP_BUTTON_WALL);
    public static final ObjectHolder<BlockEntityType<URLEmergencyStopButtonWallBlockEntity>> URL_EMG_STOP_BUTTON_WALL = JCMRegistry.registerBlockEntity("url_emg_stop_button_wall", URLEmergencyStopButtonWallBlockEntity::new, Blocks.URL_EMG_STOP_BUTTON_WALL);

    public static void register() {
        // We just load the class and it will be registered, nothing else
        JCMLogger.debug("Registering block entity...");
    }
}
