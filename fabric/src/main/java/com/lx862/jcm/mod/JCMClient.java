package com.lx862.jcm.mod;

import com.lx862.jcm.mod.config.JCMClientConfig;
import com.lx862.jcm.mod.config.legacy.LegacyClientConfig;
import com.lx862.jcm.mod.registry.JCMRegistryClient;
import com.lx862.jcm.mod.gui.screen.ClientConfigScreen;
import com.lx862.jcm.mod.resource.mcmeta.McMetaManager;
import com.lx862.jcm.mod.scripting.JCMScripting;
import com.lx862.jcm.nativeapi.NativeChannel;
import com.lx862.mtrscripting.mod.MTRScriptingModClient;
import org.mtr.mapping.holder.Screen;
import org.mtr.mapping.holder.ScreenAbstractMapping;

public class JCMClient {
    private static final McMetaManager mcMetaManager = new McMetaManager();

    public static void initialize() {
        /* Every step is isolated so a failure in an early one (e.g. registry
           or an optional screen) still leaves scripting and the rest of the
           client initialized. */
        com.lx862.jcm.mod.registry.SafeRegistration.run("legacy client config migration", () -> new LegacyClientConfig().migrate());
        com.lx862.jcm.mod.registry.SafeRegistration.run("client config init", JCMClientConfig::init);
        com.lx862.jcm.mod.registry.SafeRegistration.run("native transport config", JCMClient::configureNativeTransportFromConfig);
        /* ABI 16 era dev feature: resource-pack hot reload (no-op when the
           scripting.nativeHotReload config is off). */
        com.lx862.jcm.mod.registry.SafeRegistration.run("native hot reload", () -> com.lx862.jcm.nativeapi.NativeHotReload.startIfEnabled());
        com.lx862.jcm.mod.registry.SafeRegistration.run("MTR scripting init", MTRScriptingModClient::init);
        com.lx862.jcm.mod.registry.SafeRegistration.run("JCM client registry", JCMRegistryClient::register);
        com.lx862.jcm.mod.registry.SafeRegistration.run("JCM scripting", JCMScripting::register);
        com.lx862.jcm.mod.registry.SafeRegistration.run("disabled rendering config notice", () -> {
            if (JCMClientConfig.INSTANCE.disableRendering.value()) {
                com.lx862.jcm.mod.util.JCMLogger.warn("[JCM] disable_rendering is set in the client config, but JCM rendering can no longer be disabled: "
                        + "that option hid every JCM block entity (PIDS, APG/PSD doors, signs) and is ignored now. Remove the setting to silence this warning.");
            }
        });
    }

    /** Reads the "Java 与 C++ 通信方式" config value into the native
     *  channel. The channel itself degrades gracefully (FFM → shm,
     *  shm → JNI) when the selected transport cannot run. */
    public static void configureNativeTransportFromConfig() {
        NativeChannel.Transport selected;
        try {
            selected = NativeChannel.Transport.valueOf(
                    JCMClientConfig.INSTANCE.scripting.javaCppCommunication.value().name());
        } catch (IllegalArgumentException unknownValue) {
            selected = NativeChannel.DEFAULT;
        }
        NativeChannel.configure(selected);
    }

    public static ScreenAbstractMapping getClientConfigScreen(Screen previousScreen) {
        return new ClientConfigScreen().withPreviousScreen(previousScreen);
    }

    public static McMetaManager getMcMetaManager() {
        return mcMetaManager;
    }
}