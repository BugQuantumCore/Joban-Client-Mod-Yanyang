package com.lx862.mtrscripting.core.primitive;

import com.lx862.mtrscripting.core.annotation.ApiInternal;
import org.mtr.mapping.holder.Identifier;

@ApiInternal
public record ScriptContent(Identifier location, String content, byte[] classBytes) {
    public ScriptContent(Identifier location, String content) {
        this(location, content, null);
    }

    @ApiInternal
    public static ScriptContent compiledClass(Identifier location, byte[] classBytes) {
        if (location == null) throw new IllegalArgumentException("Script location must not be null!");
        if (classBytes == null || classBytes.length == 0) throw new IllegalArgumentException("Compiled class bytes must not be empty!");
        return new ScriptContent(location, "", classBytes);
    }

    public ScriptContent {
        if (location == null) throw new IllegalArgumentException("Script location must not be null!");
        if (content == null) throw new IllegalArgumentException("Script content must not be null!");
        if (classBytes != null && classBytes.length == 0) throw new IllegalArgumentException("Compiled class bytes must not be empty!");
    }
}
