package com.lx862.jcm.mod.registry;

import com.lx862.jcm.mod.util.JCMLogger;

/**
 * Runs one client registration step in isolation. The client registration
 * chain (events, blocks, block entity renderers, networking, key binds,
 * scripting) shares no transaction: previously a single throwing step — for
 * example an {@code ObjectHolder} not yet populated during Fabric client
 * init, or a {@code NoClassDefFoundError} from an optional screen — skipped
 * every later step, leaving PIDS/PSD renderers unregistered and
 * {@code JCMScripting} null. Each step now logs and continues.
 */
public final class SafeRegistration {
    private SafeRegistration() {
    }

    public static void run(String what, Runnable action) {
        try {
            action.run();
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError) throw (VirtualMachineError) t;
            JCMLogger.error("[JCM] Failed to register " + what + " — continuing with the remaining registrations", t);
        }
    }
}
