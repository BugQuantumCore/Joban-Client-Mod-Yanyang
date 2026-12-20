package com.lx862.jcm.mod.registry;

import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.render.block.*;
import com.lx862.jcm.mod.util.JCMLogger;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;

public final class BlockEntityRenderers {
    public static void registerClient() {
        JCMLogger.debug("Registering Block Entity Renderer...");
        SafeRegistration.run("BlockEntities.APG_DOOR_DRL renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.APG_DOOR_DRL, (dispatcher) -> new RenderDRLAPGDoor<>(dispatcher, 2)));
        SafeRegistration.run("BlockEntities.BUTTERFLY_LIGHT renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.BUTTERFLY_LIGHT, ButterflyLightRenderer::new));
        SafeRegistration.run("BlockEntities.DEPARTURE_TIMER renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.DEPARTURE_TIMER, DepartureTimerRenderer::new));
        SafeRegistration.run("BlockEntities.FARE_SAVER renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.FARE_SAVER, FareSaverRenderer::new));
        SafeRegistration.run("BlockEntities.KCR_STATION_NAME_SIGN renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.KCR_STATION_NAME_SIGN, KCRStationNameSignRenderer::new));
        SafeRegistration.run("BlockEntities.KCR_STATION_NAME_SIGN_STATION_COLOR renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.KCR_STATION_NAME_SIGN_STATION_COLOR, KCRStationNameSignRenderer::new));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_INVERTED_RED_ABOVE renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_INVERTED_RED_ABOVE, (dispatcher) -> new SignalBlockInvertedRenderer<>(dispatcher, 0xFF0000FF, true)));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_INVERTED_RED_BELOW renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_INVERTED_RED_BELOW, (dispatcher) -> new SignalBlockInvertedRenderer<>(dispatcher, 0xFF00FF00, false)));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_RED_BELOW renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_RED_BELOW, (dispatcher) -> new StaticSignalLightRenderer<>(dispatcher, 0xFFFF0000, false)));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_RED_TOP renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_RED_TOP, (dispatcher) -> new StaticSignalLightRenderer<>(dispatcher, 0xFFFF0000, true)));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_BLUE renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_BLUE, (dispatcher) -> new StaticSignalLightRenderer<>(dispatcher, 0xFF0000FF, true)));
        SafeRegistration.run("BlockEntities.SIGNAL_LIGHT_GREEN renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.SIGNAL_LIGHT_GREEN, (dispatcher) -> new StaticSignalLightRenderer<>(dispatcher, 0xFF00FF00, false)));
        SafeRegistration.run("BlockEntities.PIDS_1A renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.PIDS_1A, PIDS1ARenderer::new));
        SafeRegistration.run("BlockEntities.PIDS_PROJECTOR renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.PIDS_PROJECTOR, PIDSProjectorRenderer::new));
        SafeRegistration.run("BlockEntities.LCD_PIDS renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.LCD_PIDS, LCDPIDSRenderer::new));
        SafeRegistration.run("BlockEntities.RV_PIDS renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.RV_PIDS, RVPIDSRenderer::new));
        SafeRegistration.run("BlockEntities.RV_PIDS_SIL_1 renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.RV_PIDS_SIL_1, RVPIDSSILRenderer::new));
        SafeRegistration.run("BlockEntities.RV_PIDS_SIL_2 renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.RV_PIDS_SIL_2, RVPIDSSILRenderer::new));
        SafeRegistration.run("BlockEntities.STATION_NAME_STANDING renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.STATION_NAME_STANDING, StationNameStandingRenderer::new));
        SafeRegistration.run("BlockEntities.TML_EMG_STOP_BUTTON_WALL renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.TML_EMG_STOP_BUTTON_WALL, (dispatcher) -> new ComplexModelRenderer<>(Constants.id("models/complex/esb_tml/esb_tml.obj"), dispatcher)));
        SafeRegistration.run("BlockEntities.URL_EMG_STOP_BUTTON_WALL renderer", () -> JCMRegistryClient.registerBlockEntityRenderer(BlockEntities.URL_EMG_STOP_BUTTON_WALL, (dispatcher) -> new ComplexModelRenderer<>(Constants.id("models/complex/esb_url/esb_url.obj"), dispatcher)));
    }
}
