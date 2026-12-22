package com.lx862.jcm.nativeapi;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lx862.jcm.mapping.LoaderImpl;
import com.lx862.jcm.mod.util.JCMLogger;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

/**
 * Warns the player when the host has no usable C++ compiler at all: a
 * one-shot notice after startup (top-right notification or a dedicated
 * "ANTE-style" notice screen) and a chat line after joining a world.
 *
 * <p>Text follows the <b>game</b> language. The mod ships a fixed set of
 * languages under {@code assets/jsblock/lang/}; when the selected language
 * has no such file (or no such key) the message falls back to English (US).
 * The language code comes from {@code options.txt} in the game directory,
 * which is stable across every MC version and loader this mod supports, so
 * this class stays free of Minecraft/MTR mapping classes.</p>
 *
 * <p>Compiler discovery is asynchronous ({@link CppScriptCompiler#probeCompilerAsync()});
 * displaying anything is driven from the client tick, so startup is never
 * delayed by probing the toolchain.</p>
 */
public final class CppCompilerNotice {
    private CppCompilerNotice() {
    }

    private static final String LANG_PREFIX = "assets/jsblock/lang/";
    private static final String FALLBACK_LANG = "en_us";
    private static final int STARTUP_DELAY_TICKS = 20;

    public static final String KEY_TITLE = "notice.jsblock.no_cpp_compiler.title";
    public static final String KEY_MESSAGE = "notice.jsblock.no_cpp_compiler.message";
    public static final String KEY_BUTTON = "notice.jsblock.no_cpp_compiler.button";

    /** Loader-specific display hooks; wired by Events.registerClient(). */
    public interface Notifier {
        /** @return true when the notice was actually shown (so we stop retrying). */
        boolean showStartupScreen(String title, String[] lines, String button);

        /** @return true when the chat line was actually delivered. */
        boolean sendChat(String message);
    }

    private static volatile Notifier notifier;
    private static volatile boolean started;
    private static volatile boolean startupShown;
    private static volatile boolean joinPending;
    private static volatile boolean chatSent;
    private static int ticksSinceStart;

    private static final Map<String, String> TEXT_CACHE = new ConcurrentHashMap<>();

    public static void configure(Notifier value) {
        notifier = value;
    }

    /** Called from the client tick. Starts the probe once, then shows the
     *  startup notice / chat line as soon as the probe has finished. */
    public static void tick() {
        if (!started) {
            synchronized (CppCompilerNotice.class) {
                if (!started) {
                    started = true;
                    CppScriptCompiler.probeCompilerAsync();
                }
            }
        }
        /* Only notify when a .cpp script actually exists (review E); no
           C++ scripts means the compiler is irrelevant. Both "no system
           compiler and no bundled GCC" and "bundled GCC failed to extract or
           launch" count as unavailable. */
        if (!CppScriptCompiler.hasCppScripts()) return;
        if (!CppScriptCompiler.compilerUnavailable()) return;
        final Notifier sink = notifier;
        if (sink == null) return;
        ticksSinceStart++;
        if (!startupShown && ticksSinceStart >= STARTUP_DELAY_TICKS) {
            final String[] lines = text(KEY_MESSAGE).split("\\|");
            if (sink.showStartupScreen(text(KEY_TITLE), lines, text(KEY_BUTTON))) {
                startupShown = true;
                JCMLogger.warn("[JCM][cpp] No usable C++ compiler (system or bundled GCC) — direct .cpp scripts cannot be compiled");
            }
        }
        if (joinPending && !chatSent) {
            if (sink.sendChat(text(KEY_MESSAGE).replace('|', ' '))) {
                chatSent = true;
                joinPending = false;
            }
        }
    }

    /** Client joined a world/server: the chat hint is delivered on the next
     *  tick (or as soon as the compiler probe finishes). */
    public static void onJoin() {
        joinPending = true;
    }

    /** Resolve one key in the game's language, falling back to en_us. */
    public static String text(String key) {
        return TEXT_CACHE.computeIfAbsent(key, CppCompilerNotice::resolve);
    }

    private static String resolve(String key) {
        String value = read(gameLanguage(), key);
        if (value == null) value = read(FALLBACK_LANG, key);
        return value == null ? key : value;
    }

    /** The language selected in Minecraft's language options (options.txt). */
    private static String gameLanguage() {
        try {
            final Path gameDir = LoaderImpl.getConfigPath().getParent();
            if (gameDir != null) {
                final Path options = gameDir.resolve("options.txt");
                if (Files.isRegularFile(options)) {
                    for (String line : Files.readAllLines(options, StandardCharsets.UTF_8)) {
                        if (line.startsWith("lang:")) {
                            final String code = line.substring(5).trim();
                            if (!code.isEmpty()) return code.toLowerCase(Locale.ROOT).replace('-', '_');
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return FALLBACK_LANG;
    }

    /** Read a key from one of the mod's bundled language files. */
    private static String read(String languageCode, String key) {
        try (InputStream in = CppCompilerNotice.class.getClassLoader()
                .getResourceAsStream(LANG_PREFIX + languageCode + ".json")) {
            if (in == null) return null; /* language not shipped by the mod */
            final JsonObject object = new JsonParser()
                    .parse(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            final JsonElement element = object.get(key);
            return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
