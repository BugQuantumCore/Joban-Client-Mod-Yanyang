package com.lx862.mtrscripting.core.rhinojs;

import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.lib.org.mozilla.javascript.Script;

/**
 * Loads an offline-compiled JavaScript class file.
 *
 * <p>The {@code .class} must have been produced by Rhino's {@code jsc}
 * compiler running against the same shaded Rhino package that JCM embeds
 * ({@code com.lx862.mtrscripting.lib.org.mozilla.javascript}), and it must
 * extend Rhino's {@link Script}. The class is defined in a fresh defining
 * class loader whose parent is JCM's own loader, so it can resolve both the
 * shaded Rhino types and the JCM script API classes. At parse time the
 * {@link Script} is instantiated and executed in the script scope, where it
 * defines the usual {@code create} / {@code render} / {@code dispose}
 * functions.</p>
 *
 * <p>Only load class files from a trusted resource pack: unlike
 * interpreted JavaScript, pre-compiled bytecode is not constrained by the
 * MTR class shutter.</p>
 */
@ApiInternal
public final class CompiledScriptLoader {

    private CompiledScriptLoader() {
    }

    /** Defines and instantiates the compiled {@link Script}. */
    public static Script load(byte[] classBytes) {
        if(classBytes == null || classBytes.length == 0) {
            throw new IllegalArgumentException("Compiled script class bytes are empty");
        }

        final ClassLoader parent = CompiledScriptLoader.class.getClassLoader();
        final Definer loader = new Definer(parent);
        final Class<?> clazz;
        try {
            clazz = loader.define(classBytes);
        } catch (Throwable t) {
            throw new IllegalArgumentException("Failed to define compiled script class", t);
        }
        if(!Script.class.isAssignableFrom(clazz)) {
            throw new IllegalArgumentException("Compiled script class " + clazz.getName() + " does not extend " + Script.class.getName() + "; compile it with the shaded Rhino jsc compiler");
        }

        try {
            return (Script) clazz.getDeclaredConstructor().newInstance();
        } catch (Throwable t) {
            throw new IllegalArgumentException("Failed to instantiate compiled script class " + clazz.getName(), t);
        }
    }

    private static final class Definer extends ClassLoader {
        Definer(ClassLoader parent) {
            super(parent);
        }

        Class<?> define(byte[] bytes) {
            return defineClass(null, bytes, 0, bytes.length);
        }
    }
}
