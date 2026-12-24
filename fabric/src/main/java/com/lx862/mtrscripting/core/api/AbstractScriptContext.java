package com.lx862.mtrscripting.core.api;

import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.core.annotation.ValueNullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public abstract class AbstractScriptContext {
    private final String name;
    /* setDebugInfo runs on the script-executor threads while the debug
       overlay copies the map on the render thread — the old LinkedHashMap
       could throw ConcurrentModificationException in the copy constructor
       (render-thread crash while the overlay is open). */
    private final Map<String, Object> debugInfoMap;
    private final Set<AutoCloseable> disposable;
    private int keylessDebugInfoCounter = 1;

    public AbstractScriptContext(String name) {
        this.name = name;
        this.debugInfoMap = new ConcurrentHashMap<>();
        this.disposable = new HashSet<>();
    }

    public String getName() {
        return this.name;
    }

    public void setDebugInfo(@ValueNullable Object value) {
        String key = keylessDebugInfoCounter == 1 ? "<Untitled>" : "<Untitled" + keylessDebugInfoCounter + ">";
        this.setDebugInfo(key, value);
        keylessDebugInfoCounter++;
    }

    public void setDebugInfo(String key, @ValueNullable Object value) {
        /* ConcurrentHashMap (needed for the cross-thread debug overlay) does
           not accept null values — treat null as "clear this key". Mutable
           values are captured as their string form here (upstream 2.3.1):
           the overlay reads the map on the render thread, long after the
           script may have mutated the object it passed. */
        if(value == null) {
            debugInfoMap.remove(key);
        } else if(value != null && value.getClass().getName().equals("com.lx862.mtrscripting.core.util.GraphicsTexture")) {
            /* Class-name check instead of instanceof: the native test
               harness compiles this file against a reduced stub set that does
               not contain GraphicsTexture. */
            debugInfoMap.put(key, value);
        } else {
            debugInfoMap.put(key, String.valueOf(value));
        }
    }

    @ApiInternal
    public void addDisposable(AutoCloseable autoCloseable) {
        disposable.add(autoCloseable);
    }

    @ApiInternal
    public Map<String, Object> getDebugInfo() {
        return debugInfoMap;
    }

    @ApiInternal
    public void resetForNextRun() {
        keylessDebugInfoCounter = 1;
    }

    /** Lightweight per-frame state reset used when an unchanged deterministic
     *  script skips execution: resets frame counters WITHOUT touching the
     *  captured render/sound queues the replay still needs (review-6 C4). */
    @ApiInternal
    public void resetForSkippedFrame() {
        keylessDebugInfoCounter = 1;
    }

    /**
     * Dispose all objects that may leak when a reference is no longer held.
     */
    @ApiInternal
    public void dispose() {
        disposable.forEach(e -> {
            try {
                e.close();
            } catch (Exception ignored) {
            }
        });
        disposable.clear();
    }
}
