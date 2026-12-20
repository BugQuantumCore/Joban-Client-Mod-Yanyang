package com.lx862.mtrscripting.core.primitive;

import com.lx862.mtrscripting.core.annotation.ApiInternal;
import net.minecraft.resources.ResourceLocation;

@ApiInternal
public record ScriptContent(ResourceLocation location, String content, byte[] classBytes) {
    /**
     * Create a new script content for parsing
     *
     * @param location The location source of the script, used for tracing back script errors in stacktraces.
     * @param content  The plain text content of the script
     */
    public ScriptContent(ResourceLocation location, String content) {
        this(location, content, null);
    }

    /**
     * Create a compiled-JavaScript content backed by an offline-compiled
     * {@code .class} file. The bytes are loaded with a defining class loader
     * and executed as a Rhino {@code Script} at parse time; the class must
     * extend the shaded {@code com.lx862.mtrscripting.lib.org.mozilla.javascript.Script}
     * and define the usual {@code create} / {@code render} / {@code dispose}
     * functions in the script scope.
     *
     * @param location The resource location of the {@code .class} file
     * @param classBytes The raw class-file bytes
     */
    @ApiInternal
    public static ScriptContent compiledClass(ResourceLocation location, byte[] classBytes) {
        if (location == null) throw new IllegalArgumentException("Script location must not be null!");
        if (classBytes == null || classBytes.length == 0) throw new IllegalArgumentException("Compiled class bytes must not be empty!");
        return new ScriptContent(location, "", classBytes);
    }

    public ScriptContent {
        if (this.location == null) throw new IllegalArgumentException("Script location must not be null!");
        if (this.content == null) throw new IllegalArgumentException("Script content must not be null!");
        if (this.classBytes != null && this.classBytes.length == 0) throw new IllegalArgumentException("Compiled class bytes must not be empty!");
    }
}
