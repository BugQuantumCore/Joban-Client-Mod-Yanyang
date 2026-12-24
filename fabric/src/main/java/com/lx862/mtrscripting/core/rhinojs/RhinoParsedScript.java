package com.lx862.mtrscripting.core.rhinojs;

import com.lx862.jcm.mod.config.JCMClientConfig;
import com.lx862.mtrscripting.core.ScriptManager;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.core.primitive.ParsedScript;
import com.lx862.mtrscripting.core.primitive.ScriptContent;
import com.lx862.mtrscripting.core.primitive.ScriptInstance;
import com.lx862.mtrscripting.core.util.ScriptResourceUtil;
import com.lx862.mtrscripting.core.util.TimingJS;
import com.lx862.mtrscripting.lib.org.mozilla.javascript.*;
import com.lx862.mtrscripting.mod.MTRScriptingMod;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Represent a script parsed and executed under the Rhino JS engine.
 */
@ApiInternal
public class RhinoParsedScript extends ParsedScript {
    private Scriptable scope;
    private final List<Function> createFunctions;
    private final List<Function> renderFunctions;
    private final List<Function> disposeFunctions;
    /** Constructed once and shared by parse() and every execution: the
     *  shutter is a stateless delegation to the ScriptManager's single
     *  MTRClassShutter instance, so the per-execution construction was pure
     *  garbage on the script executors (Rhino consults it for every live
     *  object wrapper, never mutating it). */
    private final MTRRhinoClassShutter classShutter;

    /** Content-addressed compiled-script cache (review-6 D): thread-safe
     *  (parse runs on resource-reload/executor threads) and keyed by BOTH the
     *  source name and content hash, so a hot-reloaded script with identical
     *  path but changed content is never served stale bytecode, while
     *  identical content across scopes/instances shares one compiled Script. */
    private static final ConcurrentHashMap<String, Script> compiledScriptCache = new ConcurrentHashMap<>();
    private static final int COMPILED_CACHE_LIMIT = 512;

    public RhinoParsedScript(ScriptManager scriptManager, String displayName, String contextName, ParsedScript.Configuration configuration) {
        super(scriptManager, displayName, contextName, configuration);
        this.createFunctions = new ArrayList<>();
        this.renderFunctions = new ArrayList<>();
        this.disposeFunctions = new ArrayList<>();
        this.classShutter = new MTRRhinoClassShutter(scriptManager.getClassShutter());
    }

    @Override
    public RhinoParsedScript parse(boolean verboseLogging) {
        Throwable failure = null;
        try {
            Context cx = enterTimedContext();
            cx.setLanguageVersion(Context.VERSION_ES6);
            cx.setClassShutter(classShutter);
            scope = new ImporterTopLevel(cx);
            parseScriptContent("\"use strict\";", "Use Strict Statement");
            ScriptResourceUtil.beginParseScript(this);

            /* Init global variables */
            exposeClassInstance("Timing", timing);
            scriptManager.parseScriptEvent.invoke(e -> e.accept(contextName, this));

            for(ScriptContent scriptEntry : scriptContents) {
                final ResourceLocation scriptLocation = scriptEntry.location();

                /* A .class can throw Error (NoClassDefFoundError for a missing
                   Rhino auxiliary class, VerifyError, ExceptionInInitializerError
                   ...). Such errors propagate to the catch below, which fails
                   the whole script instead of registering a half-initialized
                   one (no functions → silently blank PIDS/rendering). */
                if(scriptEntry.classBytes() != null) {
                    final Script script = CompiledScriptLoader.load(scriptEntry.location(), scriptEntry.classBytes());
                    script.exec(cx, scope);
                } else {
                    ScriptResourceUtil.executeScript(this, scriptLocation, scriptEntry.content());
                }

                tryAndAddFunction("create", createFunctions);
                tryAndAddFunction("render", renderFunctions);
                tryAndAddFunction("dispose", disposeFunctions);
                if(verboseLogging) {
                    scriptManager.getLogger().info("[MTR Scripting via JCM] Loaded script: {}:{}", scriptLocation.getNamespace(), scriptLocation.getPath());
                }
            }
        } catch (Throwable t) {
            failure = t;
        } finally {
            ScriptResourceUtil.finishParseScript();
            if (Context.getCurrentContext() != null) Context.exit();
        }
        if (failure != null) {
            /* Never return a half-initialized script: callers must see the
               failure (the provider skips the script, a PIDS preset logs it
               and registers without a script) rather than registering an
               empty script that renders nothing. */
            if (failure instanceof VirtualMachineError) throw (VirtualMachineError) failure;
            scriptManager.getLogger().error("[MTR Scripting via JCM] Failed to parse script {} — script skipped", displayName, failure);
            if (failure instanceof RuntimeException) throw (RuntimeException) failure;
            throw new IllegalStateException("Failed to parse script " + displayName + ": " + failure, failure);
        }
        return this;
    }

    @Override
    public void parseScriptContent(String str, String source) {
        Context cx = Context.getCurrentContext();
        if(cx == null) throw new IllegalStateException("No rhino context currently available!");
        if (compiledScriptCache.size() >= COMPILED_CACHE_LIMIT) compiledScriptCache.clear();
        final String key = sha256Key(source, str);
        Script script = compiledScriptCache.get(key);
        if (script == null) {
            script = cx.compileString(str, source, 1, null);
            compiledScriptCache.putIfAbsent(key, script);
        }
        script.exec(cx, scope);
    }

    @Override
    public Future<?> invokeCreateFunctions(ScriptInstance<?> instance, Runnable finishCallback) {
        return invokeJSFunctions(instance, createFunctions, () -> {
                instance.setCreateFunctionInvoked(true);
                if (finishCallback != null) finishCallback.run();
        },
                // Ensure create function is re-invoked after error.
                () -> instance.setCreateFunctionInvoked(false)
        );
    }

    @Override
    public void invokeRenderFunctions(ScriptInstance<?> instance, Runnable finishCallback) {
        if(instance.isDisposing() || instance.shouldInvalidate() || instance.scriptTask != null && !instance.scriptTask.isDone()) {
            return;
        }
        if(instance.isCreateFunctionInvoked()) {
            instance.scriptTask = invokeJSFunctions(instance, renderFunctions, finishCallback, null);
        } else {
            instance.scriptTask = invokeCreateFunctions(instance, finishCallback);
        }
    }

    @Override
    public void invokeDisposeFunctions(ScriptInstance<?> instance, Runnable finishCallback) {
        if (!instance.beginDisposal()) return;
        // Serialize cleanup behind create/render; never rate-limit disposal
        // or close resources while the worker is still using them.
        invokeJSFunctions(instance, disposeFunctions, finishCallback, null, true);
    }

    private Future<?> invokeJSFunctions(ScriptInstance<?> scriptInstance, List<Function> functions, Runnable finishExecutionCallback, Runnable errorCallback) {
        return invokeJSFunctions(scriptInstance, functions, finishExecutionCallback, errorCallback, false);
    }

    private Future<?> invokeJSFunctions(ScriptInstance<?> scriptInstance, List<Function> functions, Runnable finishExecutionCallback, Runnable errorCallback, boolean disposing) {
        if (!disposing && (scriptInstance.isDisposing() || duringFailCooldown())) return null;
        if (!disposing && TimingJS.globalElapsed() - scriptInstance.lastExecuteTime < rateLimit) return null;

        return scriptManager.submitScriptTask(executorService, () -> {
            if (!disposing && (duringFailCooldown() || Thread.currentThread().isInterrupted())) return;

            boolean succeeded = false;
            try {
                Context cx = enterTimedContext();
                cx.setLanguageVersion(Context.VERSION_ES6);
                cx.setClassShutter(classShutter);
                timing.prepareForScript(scriptInstance);
                scriptInstance.beginTrackExecuteTime();
                if (!disposing || scriptInstance.isCreateFunctionInvoked()) {
                    for(Function func : functions) {
                        func.call(cx, scope, scope, new Object[] {
                            scriptInstance.getContextObject(),
                            scriptInstance.getOrCreateStateObject(() -> cx.newObject(scope)),
                            scriptInstance.getWrapperObject()
                        });
                    }
                }
                succeeded = true;
            } catch (Throwable e) {
                /* Throwable, not Exception: a StackOverflowError (runaway
                   recursion in a script) or OutOfMemoryError used to escape
                   the task and permanently kill one of the executor threads.
                   Errors take the same recovery flow below — lastFailedTime /
                   capturedScriptException / resetForNextRun — so the instance
                   degrades exactly like an ordinary script error. */
                if (e instanceof Error) {
                    scriptManager.getLogger().fatal("[MTR Scripting via JCM {}] JVM Error executing JS Script {}!", MTRScriptingMod.VERSION, displayName, e);
                } else {
                    scriptManager.getLogger().error("[MTR Scripting via JCM {}] Error executing JS Script {}!", MTRScriptingMod.VERSION, displayName);
                    if(e instanceof RhinoException) {
                        RhinoException re = ((RhinoException)e);
                        scriptManager.getLogger().error(cleanRhinoExceptionMessage(re.getMessage()));
                        for(String ste : re.getScriptStackTrace().split("\n")) {
                            scriptManager.getLogger().error("{}", ste);
                        }
                    } else {
                        scriptManager.getLogger().error("", e);
                    }

                    if(likelyDueToUndefinedParam(e.getMessage())) {
                        scriptManager.getLogger().warn("[MTR Scripting via JCM {}] [WARN] One or more parameter is UNDEFINED, is your variable assigned?", MTRScriptingMod.VERSION);
                    }
                }

                Exception capturedException = new Exception(cleanRhinoExceptionMessage(e.getMessage()), e);
                lastFailedTime = System.currentTimeMillis();
                capturedScriptException = capturedException;
                if(errorCallback != null) errorCallback.run();
                // Discard an incomplete frame without destroying resources
                // held by an already-created instance. It will retry render
                // with the same state after cooldown; closing its textures
                // here would make that state permanently unusable.
                scriptInstance.getContextObject().resetForNextRun();
                if (disposing || !scriptInstance.isCreateFunctionInvoked()) {
                    scriptInstance.getContextObject().dispose();
                }
            } finally {
                try {
                    scriptInstance.endTrackExecuteTime();
                    if (Context.getCurrentContext() != null) Context.exit();
                } finally {
                    if (disposing) scriptInstance.getContextObject().dispose();
                }
            }

            if((succeeded || disposing) && finishExecutionCallback != null) {
                try {
                    finishExecutionCallback.run();
                } catch (Exception e) {
                    scriptManager.getLogger().fatal("[MTR Scripting via JCM] Internal error during finalization work after script execution, this is a bug!", e);
                }
            }
        });
    }

    private void tryAndAddFunction(String name, List<Function> listToAdd) {
        Object func = scope.get(name, scope);
        if(func != Scriptable.NOT_FOUND) {
            if(func instanceof Function) {
                listToAdd.add((Function)func);
            }
            scope.delete(name);
        }
    }

    /**
     * Enters a Rhino context AND arms the execution watchdog.
     *
     * <p>{@code MTRRhinoContextFactory.observeInstructionCount} aborts scripts
     * that run longer than 10s, but it reads {@code MTRRhinoContext.startTime},
     * which was only ever set in {@code doTopCall()} — and this class executes
     * scripts via {@code script.exec} / {@code Function.call} after a bare
     * {@code Context.enter()}, so {@code doTopCall} never ran, {@code startTime}
     * stayed {@code -1} and the watchdog could never fire. A {@code while(true){}}
     * at script top level therefore hung the reload thread (and permanently
     * killed one of the 4 script-executor threads, since nothing interrupts
     * them). Marking the start time right after entry arms the watchdog for
     * every execution path; the timeout surfaces as a normal script error
     * (caught by {@code invokeJSFunctions}) instead of a permanent hang.</p>
     */
    private static Context enterTimedContext() {
        final Context cx = Context.enter();
        /* Compiler Mode: ask Rhino for bytecode generation instead of the
           interpreter. On platforms without bytecode generation (Android)
           Rhino silently falls back to interpreted mode. The JVM JIT turns
           the generated bytecode into native code. */
        cx.setInterpretedMode(!JCMClientConfig.INSTANCE.scripting.compilerMode.value());
        if(cx instanceof MTRRhinoContext) {
            ((MTRRhinoContext)cx).startTime = System.currentTimeMillis();
        }
        return cx;
    }

    @Override
    public void exposeClassMethod(String name, Method method) {
        scope.put(name, scope, new NativeJavaMethod(method, name));
    }

    @Override
    public void exposeClass(String name, Class<?> cl) {
        scope.put(name, scope, new NativeJavaClass(scope, cl));
    }

    @Override
    public void exposeClassInstance(String name, Object classInstance) {
        scope.put(name, scope, new NativeJavaObject(scope, classInstance, com.lx862.mtrscripting.lib.org.mozilla.javascript.lc.type.TypeInfo.OBJECT));
    }

    public static void clearScriptCache() {
        compiledScriptCache.clear();
        CompiledScriptLoader.clearCache();
    }

    /** Strong content digest (SHA-256) so a cache key can never collide into
     *  executing another script's compiled bytecode (review-6 D1). */
    static String sha256Key(String source, String content) {
        try {
            final java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            md.update(source.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            md.update((byte) 0);
            md.update(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(Character.forDigit((b >>> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        return sb.toString();
    }

    private static String cleanRhinoExceptionMessage(String s) {
        String errorMessage = s;
        if(likelyDueToUndefinedParam(s)) {
            errorMessage = errorMessage.replace("com.lx862.mtrscripting.lib.org.mozilla.javascript.Undefined", "UNDEFINED");
        }
        return errorMessage;
    }

    private static boolean likelyDueToUndefinedParam(String s) {
        return s != null && (s.startsWith("Can't find method") || s.startsWith("Java constructor for")) && s.contains("org.mozilla.javascript.Undefined");
    }
}
