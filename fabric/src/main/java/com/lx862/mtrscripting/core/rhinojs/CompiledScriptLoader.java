package com.lx862.mtrscripting.core.rhinojs;

import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.lib.org.mozilla.javascript.Script;
import com.lx862.mtrscripting.mod.MTRScriptingMod;
import net.minecraft.resources.ResourceLocation;
import org.mtr.resource.ResourceManagerHelper;

import java.io.IOException;
import java.io.InputStream;

/**
 * Loads an offline-compiled JavaScript class file.
 *
 * <p>The {@code .class} must have been produced by Rhino's compiler against
 * the same shaded Rhino package that JCM embeds
 * ({@code com.lx862.mtrscripting.lib.org.mozilla.javascript}), and it must
 * extend Rhino's {@link Script}. The primary class is defined in a fresh
 * defining class loader whose parent is JCM's own loader, so it can resolve
 * both the shaded Rhino types and the JCM script API classes. Rhino's
 * compiler emits auxiliary classes for the script's functions; the loader
 * resolves them from the same resource-pack directory as the primary class.
 * At parse time the {@link Script} is instantiated and executed in the
 * script scope, where it defines the usual {@code create} / {@code render} /
 * {@code dispose} functions.</p>
 *
 * <p>Only load class files from a trusted resource pack: unlike
 * interpreted JavaScript, pre-compiled bytecode is not constrained by the
 * MTR class shutter.</p>
 */
@ApiInternal
public final class CompiledScriptLoader {

    private CompiledScriptLoader() {
    }

    /** Compiled `.class` scripts are stateless executors; reuse one defined
     *  instance per (location, bytes hash) across reloads/instances instead
     *  of creating a fresh class loader and re-running verification (D). */
    private static final java.util.concurrent.ConcurrentHashMap<String, Script> CLASS_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int CLASS_CACHE_LIMIT = 128;

    public static Script load(byte[] classBytes) {
        return load(null, classBytes);
    }

    public static Script load(ResourceLocation primaryLocation, byte[] classBytes) {
        if(classBytes == null || classBytes.length == 0) {
            throw new IllegalArgumentException("Compiled script class bytes are empty");
        }
        if (CLASS_CACHE.size() >= CLASS_CACHE_LIMIT) CLASS_CACHE.clear();
        final String cacheKey = (primaryLocation == null ? "" : primaryLocation.toString())
                + '#' + sha256Hex(classBytes);
        final Script cached = CLASS_CACHE.get(cacheKey);
        if (cached != null) return cached;

        final ClassLoader parent = CompiledScriptLoader.class.getClassLoader();
        final Definer loader = new Definer(parent, primaryLocation);
        final Class<?> clazz;
        try {
            clazz = loader.definePrimary(classBytes);
        } catch (Throwable t) {
            throw new IllegalArgumentException("Failed to define compiled script class", t);
        }
        if(!Script.class.isAssignableFrom(clazz)) {
            throw new IllegalArgumentException("Compiled script class " + clazz.getName() + " does not extend " + Script.class.getName() + "; compile it with JCM's shaded Rhino compiler");
        }

        try {
            final Script script = (Script) clazz.getDeclaredConstructor().newInstance();
            CLASS_CACHE.putIfAbsent(cacheKey, script);
            return script;
        } catch (Throwable t) {
            throw new IllegalArgumentException("Failed to instantiate compiled script class " + clazz.getName(), t);
        }
    }

    private static final class Definer extends ClassLoader {
        private final ResourceLocation primaryLocation;

        Definer(ClassLoader parent, ResourceLocation primaryLocation) {
            super(parent);
            this.primaryLocation = primaryLocation;
        }

        Class<?> definePrimary(byte[] bytes) {
            return defineClass(null, bytes, 0, bytes.length);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            if(primaryLocation == null) throw new ClassNotFoundException(name);
            final String path = primaryLocation.getPath();
            final int slash = path.lastIndexOf('/');
            final String dir = slash < 0 ? "" : path.substring(0, slash + 1);
            final ResourceLocation location = ResourceLocation.fromNamespaceAndPath(primaryLocation.getNamespace(), dir + name.replace('.', '/') + ".class");
            final byte[] bytes = readResourceBytes(location);
            if(bytes == null || bytes.length == 0) throw new ClassNotFoundException(name);
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    /** Strong content digest of the compiled class bytes (review-6 D2). */
    private static String sha256Hex(byte[] bytes) {
        try {
            final java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            final byte[] digest = md.digest(bytes);
            final StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(Character.forDigit((b >>> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Drop cached compiled classes on resource reload (review-6 D3). */
    public static void clearCache() {
        CLASS_CACHE.clear();
    }

    private static byte[] readResourceBytes(ResourceLocation id) {
        final byte[][] sink = new byte[1][];
        ResourceManagerHelper.readResource(id, inputStream -> {
            try(InputStream in = inputStream) {
                sink[0] = in.readAllBytes();
            } catch (IOException e) {
                MTRScriptingMod.LOGGER.error("[MTR Scripting via JCM] Error reading compiled script class {}: {}", id, e.getMessage());
            }
        });
        return sink[0];
    }
}
