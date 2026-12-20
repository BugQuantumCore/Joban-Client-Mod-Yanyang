package com.lx862.jcm.nativeapi;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lx862.jcm.mapping.LoaderImpl;
import com.lx862.jcm.mod.util.JCMLogger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Compiles {@code .cpp} scripts declared in a resource pack's
 * {@code mtr_custom_resources.json} into native script modules at load time.
 *
 * <p><b>Why this exists:</b> a C++ script is otherwise shipped as a
 * pre-built shared library per OS/arch. A resource pack that only carries
 * plain {@code .cpp} source can now list it directly in
 * {@code scriptLocations} (e.g. {@code "demo:scripts/sp1900.cpp"}): the
 * file is ALWAYS compiled with the system's C++ compiler into a shared
 * library (cached across launches) and loaded through the normal
 * {@link NativeScriptManager} path — the same ABI, the same bridge, the
 * same lifecycle. Compiler Mode is not consulted: C++ never runs in an
 * interpreter (the switch only selects Rhino bytecode vs interpreted mode
 * for JavaScript).</p>
 *
 * <p><b>What is compiled against:</b> the SDK headers bundled in this jar
 * under {@code assets/jcm/native_include/} (a copy of {@code native/include}
 * taken at build time), so the module always talks to the exact ABI of the
 * running JCM. The module is not allowed to see anything from the jar
 * itself.</p>
 *
 * <p><b>Per-script options</b> (on the same script entry as the {@code .cpp}
 * location, i.e. an element of {@code vehicleScripts}):
 * <ul>
 *   <li>{@code compilerOptimization}: {@code O0} | {@code O1} | {@code O2} |
 *       {@code O3} | {@code Os} — default {@code O2}. These are the portable
 *       GCC/Clang names; on MSVC they map {@code O0/O1 -> /Od},
 *       {@code O2/O3 -> /O2}, {@code Os -> /O1} (MSVC's own level names are
 *       deliberately not accepted in the config).</li>
 *   <li>{@code unableNativeOptimization}: default on ({@code true}); set
 *       {@code false} to drop the CPU-specific codegen ({@code -march=native} /
 *       MSVC {@code /arch:}).</li>
 *   <li>{@code unablePGO}: default on ({@code true}); set {@code false} to
 *       disable profile-guided optimisation.</li>
 *   <li>{@code unableLTO}: default on ({@code true}); set {@code false} to
 *       disable link-time optimisation ({@code -flto} / MSVC {@code /GL /LTCG}).</li>
 * </ul>
 * The "unable…" spellings are the pack-facing field names: {@code false}
 * means "not able / do not use".</p>
 *
 * <p><b>Compiler choice</b>: GCC first, then Clang, and on Windows MSVC (via
 * {@code vswhere} + {@code vcvars}) only when neither GCC nor Clang is found
 * or the found one is too old for C++17 (GCC &lt; 8 / Clang &lt; 8). The
 * default codegen enables {@code -march=native} (not on MSVC), PGO and LTO;
 * on MSVC {@code /arch:AVX2}/{@code /arch:AVX} is picked from a CPUID probe
 * of the actual CPU rather than assuming a baseline.</p>
 *
 * <p><b>PGO</b> is a two-phase, self-training loop with no pack changes:
 * the first build is instrumented ({@code -fprofile-generate=<dir>} /
 * {@code -fprofile-instr-generate}); once the game has run the module and
 * wrote its profile to disk, the next launch rebuilds the same path with
 * {@code -fprofile-use} and the optimised image is cached from then on. A
 * build only switches to the profile-using variant on a fresh process (the
 * previous image may still be mapped by dlopen in this one — overwriting a
 * mapped shared object is unsafe). Profiles live under
 * {@code <config>/jcm/native_cpp/pgo/<build key>/}.</p>
 *
 * <p><b>Fallbacks</b>: if the fully optimised command fails (missing LTO
 * plugin, no compiler-rt for Clang PGO, CPU flag the driver rejects, …) the
 * compiler is retried with fewer features — PGO dropped first, then LTO,
 * then {@code -march=native} — and the module is marked as a degraded build
 * so a failure is visible in the log but never stops the script from
 * running. Every failure attempt is logged with the compiler's own message.</p>
 *
 * <p><b>No interpreter path:</b> running arbitrary C++17 without compiling
 * it needs a full C++ front-end plus an execution engine (Cling /
 * Clang-REPL — hundreds of megabytes of LLVM, not shippable in a MC mod)
 * or a from-scratch interpreter that would not match the SDK's templates,
 * standard library and ABI. Direct {@code .cpp} locations are therefore
 * ALWAYS compiled before execution — whether Compiler Mode is on or off
 * (Compiler Mode only switches Rhino's JavaScript between bytecode and
 * interpreted mode); pre-built {@code .so/.dll/.dylib} locations load as-is.</p>
 */
public final class CppScriptCompiler {
    private CppScriptCompiler() {
    }

    /** Minimum compiler versions that fully support the C++17 the SDK needs. */
    private static final int MIN_GCC_MAJOR = 8;
    private static final int MIN_CLANG_MAJOR = 8;

    private static final long COMPILE_TIMEOUT_SECONDS = 60;
    private static final long PROBE_TIMEOUT_SECONDS = 15;
    private static final int MAX_LOG_CHARS = 3000;

    private static final String INCLUDE_PREFIX = "assets/jcm/native_include/";
    private static final String CLANG_RAW_PROFILE = "default.profraw";
    private static final String CLANG_PROFILE_DATA = "default.profdata";

    /** Bump whenever the compiler command, option mapping or fallback chain
     *  changes: old cached modules must never be reused after such a change.
     *  Fixes the "same source/options/toolchain but different JCM compiler
     *  code" case in the cache key (review #8). */
    private static final String COMPILER_IMPL_VERSION = "cpp-compiler-3";

    private static final String PLAN_FILE = "build.plan";
    private static final String KIND_FILE = "build.kind";
    private static final String DEGRADED_FILE = "build.degraded";
    private static final String GEN_LAUNCH_FILE = "gen.launches";
    /** Marks that the first (plain optimised) launch has already happened. */
    private static final String PHASE_FILE = "pgo.phase";
    /** Per-running-instance heartbeats under <cache>/instances (review #12). */
    private static final String INSTANCES_DIR = "instances";
    private static final long LEASE_FRESH_MILLIS = 60_000;
    private static final long LEASE_WRITE_INTERVAL_MILLIS = 5_000;
    private static final String INSTANCE_ID = java.util.UUID.randomUUID().toString();
    private static volatile long leaseLastWritten;
    /** Build keys whose first (plain optimised) launch already happened in
     *  this process, so an F3+T reload inside the same session does not jump
     *  straight to the instrumented training build (review #11). */
    private static final Set<String> FIRST_RUN_KEYS = ConcurrentHashMap.newKeySet();
    private static final String USED_FILE = ".used";
    /** How long a build touched by ANY game instance is protected from
     *  pruning (another JVM may still have the .so mapped, review #7). */
    private static final long PRUNE_PROTECT_MILLIS = 24L * 60 * 60 * 1000;
    /** Maximum number of launches that may run the instrumented PGO build
     *  before we fall back to a normal optimised build (review #5). */
    private static final int MAX_GEN_LAUNCHES = 1;
    /** CPU feature macro names that -march=native turns on. */
    private static final Pattern ISA_MACRO = Pattern.compile(
            "(?i)(AVX|SSE|SSSE|FMA|BMI|POPCNT|AES|PCLMUL|RDRND|RDSEED|SHA|AMX|NEON|ARM_FEATURE|FP16|MOVBE|ABM|LZCNT|ADX|CLFLUSHOPT|GFNI|VAES|VPCLMUL|CRC32|X86_64|AARCH64|ARCH_)");

    /**
     * Per-script compiler settings read from the script entry JSON. See the
     * class comment for the field names and their defaults.
     */
    public record Options(String optimization, boolean nativeOptimization, boolean pgo, boolean lto) {
        public static final Options DEFAULT = new Options("O2", true, true, true);

        /** Parse the four optional fields off one script entry object. */
        public static Options fromJson(JsonObject object) {
            if (object == null) return DEFAULT;
            final JsonElement optElement = object.get("compilerOptimization");
            String optimization = "O2";
            if (optElement != null && !optElement.isJsonNull()) {
                final String value = optElement.isJsonPrimitive() ? optElement.getAsString() : null;
                if ("O0".equals(value) || "O1".equals(value) || "O2".equals(value) || "O3".equals(value) || "Os".equals(value)) {
                    optimization = value;
                } else {
                    JCMLogger.warn("[JCM][cpp] compilerOptimization must be one of O0, O1, O2, O3, Os (got {}) — using O2", optElement);
                }
            }
            return new Options(
                    optimization,
                    readFlag(object, "unableNativeOptimization"),
                    readFlag(object, "unablePGO"),
                    readFlag(object, "unableLTO"));
        }

        /* The "unableNativeOptimization" / "unablePGO" / "unableLTO" flags:
           absent or true = enabled (the default), explicitly false = disabled. */
        private static boolean readFlag(JsonObject object, String key) {
            final JsonElement element = object.get(key);
            if (element == null || element.isJsonNull()) return true;
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean()) {
                return element.getAsBoolean();
            }
            JCMLogger.warn("[JCM][cpp] {} must be true or false (got {}) — leaving it enabled", key, element);
            return true;
        }
    }

    /**
     * The exact feature set used for one build. Persisted in {@code build.plan}
     * so a degraded build (PGO/LTO/native dropped after a compiler failure)
     * stays stable across launches instead of being recompiled every start
     * (review #4).
     */
    public record Plan(String pgoMode, boolean lto, boolean nativeOptimization) {
        public String serialise() {
            return pgoMode + "," + lto + "," + nativeOptimization;
        }

        public static Plan parse(String text) {
            if (text == null) return null;
            final String[] parts = text.trim().split(",");
            if (parts.length != 3) return null;
            if (!"gen".equals(parts[0]) && !"use".equals(parts[0]) && !"none".equals(parts[0])) return null;
            return new Plan(parts[0], Boolean.parseBoolean(parts[1]), Boolean.parseBoolean(parts[2]));
        }
    }

    /** True for a resource location that names C++ source rather than a library. */
    public static boolean isCppSource(String path) {
        if (path == null) return false;
        final String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") || lower.endsWith(".c++");
    }

    /* ------------------------------------------------------------------ */
    /* Cache locations                                                     */
    /* ------------------------------------------------------------------ */

    /**
     * Builds and profiles are cached under {@code <config>/jcm/native_cpp}.
     * The config directory survives restarts (needed for the PGO second
     * phase) and is writable on every loader.
     */
    private static Path cacheRoot() {
        return LoaderImpl.getConfigPath().resolve("jcm").resolve("native_cpp");
    }

    private static String libraryFileName() {
        final String os = nativeOs();
        if (os.equals("windows")) return "module.dll";
        if (os.equals("macos")) return "module.dylib";
        return "module.so";
    }

    private static String nativeOs() {
        final String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) return "windows";
        if (os.contains("mac") || os.contains("darwin")) return "macos";
        return "linux";
    }

    private static boolean isArm() {
        final String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return arch.contains("aarch64") || arch.contains("arm64");
    }

    /* Build keys whose library was already handed to the VM in this process.
       Overwriting such a file is unsafe: a just-closed module may still be
       mapped (glibc defers unload). */
    private static final Set<String> LOADED_THIS_SESSION =
            Collections.synchronizedSet(new HashSet<String>());

    /* ------------------------------------------------------------------ */
    /* Compiler discovery                                                  */
    /* ------------------------------------------------------------------ */

    private enum Family {GCC, CLANG, MSVC}

    private static final class Toolchain {
        final Family family;
        final String executable;
        final String versionText;
        final int major;
        /** MSVC only: environment produced by vcvars64.bat (PATH/INCLUDE/LIB…). */
        final Map<String, String> environment;

        Toolchain(Family family, String executable, String versionText, int major, Map<String, String> environment) {
            this.family = family;
            this.executable = executable;
            this.versionText = versionText;
            this.major = major;
            this.environment = environment;
        }
    }

    private static volatile boolean toolchainProbed;
    private static volatile Toolchain toolchain;

    private static Toolchain detectToolchain() {
        if (toolchainProbed) return toolchain;
        synchronized (CppScriptCompiler.class) {
            if (toolchainProbed) return toolchain;
            toolchain = probeToolchains();
            toolchainProbed = true;
            return toolchain;
        }
    }

    private static volatile boolean noticeProbeStarted;

    /** Kick off compiler discovery off the render thread. Used by the
     *  "no C++ compiler" startup/join notice so probing (up to 3 x 15 s of
     *  ProcessBuilder calls) never delays the title screen. */
    public static void probeCompilerAsync() {
        if (noticeProbeStarted) return;
        synchronized (CppScriptCompiler.class) {
            if (noticeProbeStarted) return;
            noticeProbeStarted = true;
        }
        final Thread thread = new Thread(() -> {
            try {
                detectToolchain();
            } catch (Throwable ignored) {
            }
        }, "jcm-cpp-compiler-probe");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    /** True once probeToolchains() has finished AND found nothing usable. */
    public static boolean compilerMissing() {
        return toolchainProbed && toolchain == null;
    }

    /** True while the (asynchronous) compiler probe is still running. */
    public static boolean compilerProbePending() {
        return !toolchainProbed;
    }

    private static Toolchain probeToolchains() {
        final List<String> candidates = new ArrayList<>();
        final String override = System.getProperty("jcm.cppCompiler");
        if (override != null && !override.trim().isEmpty()) candidates.add(override.trim());
        candidates.add("g++");
        candidates.add("clang++");

        final Set<String> seen = new LinkedHashSet<>();
        for (String exe : candidates) {
            if (!seen.add(exe)) continue;
            final Toolchain candidate = probeCompiler(exe);
            if (candidate == null) continue;
            if (candidate.family == Family.GCC && candidate.major < MIN_GCC_MAJOR) {
                JCMLogger.warn("[JCM][cpp] {} is too old for C++17 (GCC {}.x, need >= {}): {}", exe, candidate.major, MIN_GCC_MAJOR, candidate.versionText);
                continue;
            }
            if (candidate.family == Family.CLANG && candidate.major < MIN_CLANG_MAJOR) {
                JCMLogger.warn("[JCM][cpp] {} is too old for C++17 (Clang {}.x, need >= {}): {}", exe, candidate.major, MIN_CLANG_MAJOR, candidate.versionText);
                continue;
            }
            JCMLogger.info("[JCM][cpp] Using C++ compiler: {} — {}", exe, candidate.versionText);
            return candidate;
        }

        if (nativeOs().equals("windows")) {
            final Toolchain msvc = probeMsvc();
            if (msvc != null) {
                JCMLogger.info("[JCM][cpp] Using C++ compiler: MSVC ({}) — {}", msvc.executable, msvc.versionText);
                return msvc;
            }
        }
        return null;
    }

    private static Toolchain probeCompiler(String exe) {
        final ProcResult result = runQuiet(Arrays.asList(exe, "--version"), null, null, PROBE_TIMEOUT_SECONDS);
        if (result.exit == -1 && result.output.contains("Cannot run program")) return null;
        final String lower = result.output.toLowerCase(Locale.ROOT);
        final String firstLine = firstNonEmptyLine(result.output);
        Family family = null;
        int major = 99; /* unknown -> accept rather than reject on a localised banner */

        if (lower.contains("clang")) {
            family = Family.CLANG;
            final Matcher m = Pattern.compile("version\\s+(\\d+)").matcher(lower);
            if (m.find()) major = Integer.parseInt(m.group(1));
        } else if (lower.contains("gcc") || lower.contains("g++") || lower.contains("free software foundation")) {
            family = Family.GCC;
            final Matcher m = Pattern.compile("(\\d+)\\.(\\d+)").matcher(result.output);
            if (m.find()) major = Integer.parseInt(m.group(1));
        }
        if (family == null) return null;
        return new Toolchain(family, exe, firstLine, major, null);
    }

    /** Windows fallback: locate VS's MSVC through vswhere and load vcvars' environment. */
    private static Toolchain probeMsvc() {
        try {
            final String pf86 = System.getenv("ProgramFiles(x86)");
            if (pf86 == null) return null;
            final Path vswhere = Paths.get(pf86, "Microsoft Visual Studio", "Installer", "vswhere.exe");
            if (!Files.isRegularFile(vswhere)) return null;

            /* No -requires component filter: on Windows ARM64 a VS install
               may only carry the ARM64 C++ tools (no x86.x64 component), and
               the x86.x64 component id would hide it. The vcvars file check
               below is the real gate. */
            final ProcResult locate = runQuiet(Arrays.asList(
                    vswhere.toString(), "-latest", "-products", "*",
                    "-property", "installationPath"), null, null, PROBE_TIMEOUT_SECONDS);
            final String installPath = firstNonEmptyLine(locate.output);
            if (installPath.isEmpty()) return null;
            final Path install = Paths.get(installPath.trim());
            Path vcvars = install.resolve("VC").resolve("Auxiliary").resolve("Build").resolve(isArm() ? "vcvarsarm64.bat" : "vcvars64.bat");
            if (!Files.isRegularFile(vcvars)) {
                vcvars = install.resolve("VC").resolve("Auxiliary").resolve("Build").resolve("vcvars64.bat");
            }
            if (!Files.isRegularFile(vcvars)) return null;

            final Path root = cacheRoot();
            Files.createDirectories(root);
            final Path bat = root.resolve("msvc_env.bat");
            Files.write(bat, ("@echo off\r\ncall \"" + vcvars + "\" >nul 2>nul\r\nif errorlevel 1 exit /b 1\r\nset\r\n")
                    .getBytes(StandardCharsets.US_ASCII));

            final ProcResult envResult = runQuiet(Arrays.asList("cmd.exe", "/d", "/c", bat.toAbsolutePath().toString()),
                    null, null, PROBE_TIMEOUT_SECONDS * 2);
            if (envResult.exit != 0) return null;
            final Map<String, String> env = new LinkedHashMap<>();
            for (String line : envResult.output.split("\\r?\\n")) {
                final int eq = line.indexOf('=');
                if (eq > 0) env.put(line.substring(0, eq), line.substring(eq + 1));
            }
            final String clPath = findInPath("cl.exe", env);
            if (clPath == null) return null;

            String version = "";
            final ProcResult banner = runQuiet(Collections.singletonList(clPath), null, env, PROBE_TIMEOUT_SECONDS);
            for (String line : banner.output.split("\\r?\\n")) {
                if (line.toLowerCase(Locale.ROOT).contains("compiler version")) {
                    version = line.trim();
                    break;
                }
            }
            return new Toolchain(Family.MSVC, clPath, version.isEmpty() ? "cl.exe" : version, 99, env);
        } catch (Throwable t) {
            JCMLogger.warn("[JCM][cpp] Could not probe MSVC: {}", t.toString());
            return null;
        }
    }

    private static String findInPath(String exe, Map<String, String> env) {
        String path = null;
        for (Map.Entry<String, String> e : env.entrySet()) {
            if (e.getKey().equalsIgnoreCase("PATH")) {
                path = e.getValue();
                break;
            }
        }
        if (path == null) return null;
        for (String dir : path.split(";")) {
            if (dir.trim().isEmpty()) continue;
            try {
                final Path candidate = Paths.get(dir.trim()).resolve(exe);
                if (Files.isRegularFile(candidate)) return candidate.toAbsolutePath().toString();
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /* ------------------------------------------------------------------ */
    /* Bundled SDK headers                                                 */
    /* ------------------------------------------------------------------ */

    private static volatile Path includeDir;
    private static volatile String includeStamp = "";

    /**
     * Extracts the SDK headers bundled under {@code assets/jcm/native_include/}
     * into the cache (once per header version) and returns the {@code -I} root.
     * Returns null when the jar does not carry the headers.
     */
    private static Path ensureBundledIncludes() {
        if (includeDir != null) return includeDir;
        synchronized (CppScriptCompiler.class) {
            if (includeDir != null) return includeDir;
            try {
                final Map<String, byte[]> headers = collectBundledHeaders();
                if (headers.isEmpty()) {
                    JCMLogger.error("[JCM][cpp] Bundled SDK headers (assets/jcm/native_include/) not found in the mod jar — cannot compile .cpp scripts");
                    return null;
                }
                final List<String> names = new ArrayList<>(headers.keySet());
                Collections.sort(names);
                final MessageDigest md = MessageDigest.getInstance("SHA-256");
                long total = 0;
                for (String name : names) {
                    final byte[] bytes = headers.get(name);
                    md.update(name.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) 0);
                    md.update(Integer.toString(bytes.length).getBytes(StandardCharsets.UTF_8));
                    md.update((byte) '\n');
                    /* Hash the CONTENT too: a header edited without changing
                       its name/length (ABI change, updated inline) must
                       invalidate both the extracted include dir and every
                       cached module (review #8). */
                    md.update(bytes);
                    md.update((byte) '\n');
                    total += bytes.length;
                }
                final String stamp = toHex(md.digest()).substring(0, 16) + "-" + names.size() + "-" + total;
                final Path includeBase = cacheRoot().resolve("include");
                final Path root = includeBase.resolve(stamp);
                final Path complete = root.resolve(".complete");
                if (!Files.isRegularFile(complete)) {
                    Files.createDirectories(root);
                    for (String name : names) {
                        final Path target = root.resolve(name);
                        Files.createDirectories(target.getParent());
                        Files.write(target, headers.get(name));
                    }
                    Files.write(complete, stamp.getBytes(StandardCharsets.UTF_8));
                }
                // drop header sets from older JCM builds
                try (Stream<Path> children = Files.list(includeBase)) {
                    children.filter(Files::isDirectory).filter(p -> !p.getFileName().toString().equals(stamp)).forEach(p -> {
                        try {
                            deleteTree(p);
                        } catch (Throwable ignored) {
                        }
                    });
                } catch (Throwable ignored) {
                }
                includeStamp = stamp;
                includeDir = root;
                return root;
            } catch (Throwable t) {
                JCMLogger.error("[JCM][cpp] Failed to extract the bundled SDK headers: {}", t.toString());
                return null;
            }
        }
    }

    private static Map<String, byte[]> collectBundledHeaders() {
        final Map<String, byte[]> out = new LinkedHashMap<>();
        try {
            final CodeSource cs = CppScriptCompiler.class.getProtectionDomain().getCodeSource();
            if (cs != null && cs.getLocation() != null) {
                collectHeadersFromRoot(Paths.get(cs.getLocation().toURI()), out);
            }
        } catch (Throwable ignored) {
        }
        if (out.isEmpty()) {
            /* Loader-neutral lookup through the resource itself (Forge's
               secure-jar classloaders do not always hand out a plain
               CodeSource URL): whether the anchor comes back as jar:file:…,
               file:…/assets/jcm/native_include/mtr/script.hpp or union:…,
               the containing jar/directory is extracted from the URL text. */
            try {
                final ClassLoader cl = CppScriptCompiler.class.getClassLoader();
                final Enumeration<java.net.URL> urls = cl.getResources(INCLUDE_PREFIX + "mtr/script.hpp");
                while (urls.hasMoreElements() && out.isEmpty()) {
                    final String text = urls.nextElement().toString();
                    final int bang = text.indexOf('!');
                    if (bang > 0) {
                        String jarPart = text.substring(0, bang);
                        if (jarPart.startsWith("jar:")) jarPart = jarPart.substring(4);
                        if (jarPart.startsWith("file:")) jarPart = jarPart.substring(5);
                        try {
                            collectHeadersFromRoot(Paths.get(java.net.URLDecoder.decode(jarPart.replace("+", "%2B"), "UTF-8")), out);
                        } catch (Throwable ignored) {
                        }
                    } else {
                        final int idx = text.indexOf("/" + INCLUDE_PREFIX);
                        if (idx >= 0) {
                            String rootPart = text.substring(0, idx);
                            if (rootPart.startsWith("file:")) rootPart = rootPart.substring(5);
                            try {
                                collectHeadersFromRoot(Paths.get(java.net.URLDecoder.decode(rootPart.replace("+", "%2B"), "UTF-8")), out);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (out.isEmpty()) {
            /* Development runs: resources come from a directory on the classpath
               (and, as a last resort, any jar on it). */
            final String cp = System.getProperty("java.class.path", "");
            final List<Path> jars = new ArrayList<>();
            for (String entry : cp.split(File.pathSeparator)) {
                if (entry.isEmpty()) continue;
                try {
                    final Path p = Paths.get(entry);
                    if (Files.isDirectory(p)) collectHeadersFromRoot(p, out);
                    else if (Files.isRegularFile(p)) jars.add(p);
                } catch (Throwable ignored) {
                }
            }
            if (out.isEmpty()) {
                for (Path jar : jars) {
                    collectHeadersFromRoot(jar, out);
                    if (!out.isEmpty()) break;
                }
            }
        }
        return out;
    }

    private static void collectHeadersFromRoot(Path root, Map<String, byte[]> out) {
        try {
            if (Files.isDirectory(root)) {
                final Path base = root.resolve(INCLUDE_PREFIX);
                if (!Files.isDirectory(base)) return;
                try (Stream<Path> walk = Files.walk(base)) {
                    walk.filter(Files::isRegularFile).forEach(f -> {
                        final String rel = base.relativize(f).toString().replace(File.separatorChar, '/');
                        try {
                            out.putIfAbsent(rel, Files.readAllBytes(f));
                        } catch (IOException ignored) {
                        }
                    });
                }
            } else if (Files.isRegularFile(root)) {
                final String lower = root.toString().toLowerCase(Locale.ROOT);
                if (!lower.endsWith(".jar") && !lower.endsWith(".zip")) return;
                try (ZipFile zip = new ZipFile(root.toFile())) {
                    final Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        final ZipEntry ze = entries.nextElement();
                        if (ze.isDirectory()) continue;
                        final String name = ze.getName();
                        if (!name.startsWith(INCLUDE_PREFIX)) continue;
                        try (InputStream in = zip.getInputStream(ze)) {
                            out.putIfAbsent(name.substring(INCLUDE_PREFIX.length()), in.readAllBytes());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void deleteTree(Path path) throws IOException {
        try (Stream<Path> walk = Files.walk(path)) {
            walk.sorted(Collections.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    /* ------------------------------------------------------------------ */
    /* Compilation                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * Compile one {@code .cpp} resource and return the shared library to load,
     * or null when it could not be built (reason already logged).
     */
    public static Path compile(String scriptId, String resourcePath, byte[] source, Options options) {
        if (source == null || source.length == 0) {
            JCMLogger.warn("[JCM][cpp] C++ script {}:{} is empty — nothing to compile", scriptId, resourcePath);
            return null;
        }
        final Options opt = options == null ? Options.DEFAULT : options;
        final Path includes;
        final Toolchain tc;
        synchronized (CppScriptCompiler.class) {
            includes = ensureBundledIncludes();
            tc = detectToolchain();
        }
        if (includes == null) {
            JCMLogger.error("[JCM][cpp] Cannot compile {} ({}): bundled SDK headers unavailable", scriptId, resourcePath);
            return null;
        }
        if (tc == null) {
            JCMLogger.error("[JCM][cpp] Cannot compile {} ({}): no usable C++ compiler found "
                            + "(need GCC >= {} / Clang >= {} on PATH, or MSVC on Windows)",
                    scriptId, resourcePath, MIN_GCC_MAJOR, MIN_CLANG_MAJOR);
            return null;
        }

        final boolean cpuProbe = opt.nativeOptimization() && tc.family != Family.MSVC;
        final String cpuSignature = cpuProbe ? cpuSignature(tc) : "generic";
        final String key = buildKey(tc, opt, includeStamp, cpuSignature, resourcePath, source);
        final Path buildDir = cacheRoot().resolve("build").resolve(key);
        final Path pgoDir = cacheRoot().resolve("pgo").resolve(key);
        try {
            Files.createDirectories(buildDir);
            final Path sourceFile = buildDir.resolve("script.cpp");
            final Path module = buildDir.resolve(libraryFileName());
            final Path kindFile = buildDir.resolve(KIND_FILE);
            final Path planFile = buildDir.resolve(PLAN_FILE);
            final Path degradedFile = buildDir.resolve(DEGRADED_FILE);
            final Path genLaunchFile = buildDir.resolve(GEN_LAUNCH_FILE);

            final boolean pgoPossible = opt.pgo() && tc.family != Family.MSVC;
            if (opt.pgo() && tc.family == Family.MSVC) {
                JCMLogger.warn("[JCM][cpp] {}: PGO is not supported with MSVC — compiling without -fprofile (LTO and /arch still apply)", scriptId);
            }
            final boolean profileReady = pgoPossible && profileReady(tc, pgoDir, scriptId);
            if (pgoPossible && !profileReady) {
                /* Clang does not create the directory for
                   -fprofile-instr-generate=<dir>/default.profraw (review #10). */
                try {
                    Files.createDirectories(pgoDir);
                } catch (IOException ignored) {
                }
            }

            final Path phaseFile = buildDir.resolve(PHASE_FILE);
            /* The instrumented build is measurably slower, so the FIRST
               launch (phase 0, no profile yet) uses a plain optimised build
               (review #11). Once that has run, the next launch trains PGO
               with one instrumented launch; with the profile written on exit
               the following launch switches to -fprofile-use. Crashes never
               keep the instrumented image forever: MAX_GEN_LAUNCHES bounds
               the training launches (review #5). */
            Plan wanted;
            if (!pgoPossible) {
                wanted = new Plan("none", opt.lto(), opt.nativeOptimization());
            } else if (profileReady) {
                wanted = new Plan("use", opt.lto(), opt.nativeOptimization());
            } else if (readInt(phaseFile) == 0 || FIRST_RUN_KEYS.contains(key)) {
                wanted = new Plan("none", opt.lto(), opt.nativeOptimization());
                JCMLogger.info("[JCM][cpp] {}: first launch uses a plain optimised build; PGO training starts on a later launch", scriptId);
            } else if (readInt(genLaunchFile) < MAX_GEN_LAUNCHES) {
                wanted = new Plan("gen", opt.lto(), opt.nativeOptimization());
            } else {
                wanted = new Plan("none", opt.lto(), opt.nativeOptimization());
                JCMLogger.info("[JCM][cpp] {}: no PGO profile after {} training launch(es) — using a non-instrumented build", scriptId, MAX_GEN_LAUNCHES);
            }

            final Plan existing = readPlan(planFile, kindFile);
            if (Files.isRegularFile(module)) {
                /* A degraded build is sticky: retrying the failing feature
                   set on every launch is exactly the startup stall review #4
                   describes. Only a changed cache key (source, options,
                   compiler, headers, CPU) starts a fresh attempt. */
                final boolean keepDegraded = existing != null && Files.isRegularFile(degradedFile);
                if (LOADED_THIS_SESSION.contains(key)
                        || (existing != null && existing.equals(wanted))
                        || keepDegraded) {
                    LOADED_THIS_SESSION.add(key);
                    touchUsed(buildDir);
                    if (existing != null && "gen".equals(existing.pgoMode())) countGenLaunch(genLaunchFile, key);
                    markPhase(phaseFile, key);
                    return module;
                }
            }
            Files.write(sourceFile, source);

            /* Full feature set first, then drop PGO, LTO and finally
               -march=native. The successful plan is persisted, together with
               a marker when it had to be reduced. */
            final List<Plan> plans = new ArrayList<>();
            plans.add(wanted);
            if (!"none".equals(wanted.pgoMode())) plans.add(new Plan("none", wanted.lto(), wanted.nativeOptimization()));
            if (wanted.lto()) plans.add(new Plan("none", false, wanted.nativeOptimization()));
            if (wanted.nativeOptimization()) plans.add(new Plan("none", false, false));
            final Set<String> seenPlans = new HashSet<>();

            final Path logFile = buildDir.resolve("compile.log");
            String firstFailure = null;
            for (Plan plan : plans) {
                if (!seenPlans.add(plan.serialise())) continue;
                final boolean degraded = !plan.equals(wanted);
                final List<String> command;
                final Map<String, String> env;
                final String archFlag = plan.nativeOptimization() ? msvcArchFlag(tc) : null;
                if (tc.family == Family.MSVC) {
                    command = msvcCommand(opt, plan.lto(), archFlag, includes);
                    env = tc.environment;
                } else {
                    command = gccCommand(tc, opt, plan.pgoMode(), plan.lto(), plan.nativeOptimization(), includes, pgoDir);
                    env = null;
                }

                final ProcResult result = runQuiet(command, buildDir, env, COMPILE_TIMEOUT_SECONDS, logFile);
                final boolean produced = Files.isRegularFile(module) && result.exit == 0;
                if (produced) {
                    Files.write(kindFile, plan.pgoMode().getBytes(StandardCharsets.UTF_8));
                    Files.write(planFile, plan.serialise().getBytes(StandardCharsets.UTF_8));
                    if (degraded) {
                        Files.write(degradedFile, (firstFailureSummary(firstFailure)).getBytes(StandardCharsets.UTF_8));
                    } else {
                        Files.deleteIfExists(degradedFile);
                    }
                    if (degraded) {
                        JCMLogger.warn("[JCM][cpp] {} compiled with reduced flags (pgo={} lto={} native={}): {}",
                                scriptId, !"none".equals(plan.pgoMode()), plan.lto(), plan.nativeOptimization(), firstFailureSummary(firstFailure));
                    } else {
                        JCMLogger.info("[JCM][cpp] {} compiled: {} (opt={} pgo={} lto={} native={}{})",
                                scriptId, module.getFileName(), opt.optimization(), plan.pgoMode(), plan.lto(), plan.nativeOptimization(),
                                tc.family == Family.MSVC && archFlag != null ? " " + archFlag : "");
                    }
                    LOADED_THIS_SESSION.add(key);
                    if ("gen".equals(plan.pgoMode())) countGenLaunch(genLaunchFile, key);
                    touchUsed(buildDir);
                    markPhase(phaseFile, key);
                    pruneOldBuilds();
                    return module;
                }
                final String output = truncate(result.output);
                if (firstFailure == null) firstFailure = output;
                JCMLogger.warn("[JCM][cpp] {} compile attempt failed (pgo={} lto={} native={}): {}",
                        scriptId, plan.pgoMode(), plan.lto(), plan.nativeOptimization(), firstLineOf(output));
            }
            JCMLogger.error("[JCM][cpp] {} failed to compile. Compiler output:\n{}", scriptId, firstFailure == null ? "(no output)" : firstFailure);
            return null;
        } catch (Throwable t) {
            JCMLogger.error("[JCM][cpp] {} failed to compile: {}", scriptId, t.toString());
            return null;
        }
    }

    private static List<String> gccCommand(Toolchain tc, Options opt, String pgoMode, boolean lto, boolean march,
                                           Path includes, Path pgoDir) {
        final List<String> cmd = new ArrayList<>();
        cmd.add(tc.executable);
        cmd.add("-std=c++17");
        cmd.add("-shared");
        cmd.add("-fPIC");
        cmd.add("-fvisibility=hidden");
        cmd.add("-" + opt.optimization());
        if (march) cmd.add("-march=native");
        if (lto) cmd.add("-flto");
        if ("gen".equals(pgoMode)) {
            if (tc.family == Family.GCC) {
                cmd.add("-fprofile-generate=" + pgoDir);
            } else {
                cmd.add("-fprofile-instr-generate=" + pgoDir.resolve(CLANG_RAW_PROFILE));
            }
        } else if ("use".equals(pgoMode)) {
            if (tc.family == Family.GCC) {
                cmd.add("-fprofile-use=" + pgoDir);
                cmd.add("-fprofile-correction");
                cmd.add("-Wno-missing-profile");
                cmd.add("-Wno-coverage-mismatch");
            } else {
                cmd.add("-fprofile-instr-use=" + pgoDir.resolve(CLANG_PROFILE_DATA));
            }
        }
        cmd.add("-I" + includes.toAbsolutePath());
        cmd.add("script.cpp");
        cmd.add("-o");
        cmd.add(libraryFileName());
        return cmd;
    }

    private static List<String> msvcCommand(Options opt, boolean lto, String archFlag, Path includes) {
        final List<String> cmd = new ArrayList<>();
        cmd.add("cl.exe");
        cmd.add("/nologo");
        cmd.add("/utf-8");
        cmd.add("/std:c++17");
        cmd.add("/EHsc");
        cmd.add("/LD");
        cmd.add("/MT");
        switch (opt.optimization()) {
            case "O0":
            case "O1":
                cmd.add("/Od");
                break;
            case "Os":
                cmd.add("/O1");
                break;
            case "O2":
            case "O3":
            default:
                cmd.add("/O2");
                break;
        }
        if (archFlag != null) cmd.add(archFlag);
        if (lto) cmd.add("/GL");
        /* Relative inputs/outputs: cl runs with the build directory as its
           working directory, so paths containing spaces (a game directory
           under "Program Files"…) never have to be embedded inside an option
           token (cl does not parse /Fe"C:\a b\x.dll"). */
        cmd.add("/I");
        cmd.add(includes.toAbsolutePath().toString());
        cmd.add("script.cpp");
        cmd.add("/Fe:" + libraryFileName());
        cmd.add("/link");
        if (lto) cmd.add("/LTCG");
        cmd.add("/IMPLIB:module.lib");
        cmd.add("/PDB:NONE");
        return cmd;
    }

    /* ------------------------------------------------------------------ */
    /* PGO helpers                                                         */
    /* ------------------------------------------------------------------ */

    private static boolean profileReady(Toolchain tc, Path pgoDir, String scriptId) {
        if (!Files.isDirectory(pgoDir)) return false;
        if (tc.family == Family.GCC) {
            try (Stream<Path> files = Files.list(pgoDir)) {
                return files.anyMatch(p -> p.getFileName().toString().endsWith(".gcda") && !isEmptyFile(p));
            } catch (IOException e) {
                return false;
            }
        }
        /* Clang: raw -> profdata merge is needed before -fprofile-instr-use */
        if (Files.isRegularFile(pgoDir.resolve(CLANG_PROFILE_DATA)) && !isEmptyFile(pgoDir.resolve(CLANG_PROFILE_DATA))) return true;
        return mergeClangProfile(tc, pgoDir, scriptId);
    }

    private static boolean mergeClangProfile(Toolchain tc, Path pgoDir, String scriptId) {
        final Path raw = pgoDir.resolve(CLANG_RAW_PROFILE);
        if (!Files.isRegularFile(raw)) return false;
        final String profdataExe = findLlvmProfdata(tc);
        if (profdataExe == null) {
            JCMLogger.warn("[JCM][cpp] {}: clang++ was found but llvm-profdata is missing — PGO skipped for this module", scriptId);
            return false;
        }
        final Path out = pgoDir.resolve(CLANG_PROFILE_DATA);
        final ProcResult r = runQuiet(Arrays.asList(profdataExe, "merge", "-sparse", raw.toString(), "-o", out.toString()),
                null, null, 60);
        if (r.exit != 0 || !Files.isRegularFile(out)) {
            JCMLogger.warn("[JCM][cpp] {}: llvm-profdata merge failed — PGO skipped for this module: {}", scriptId, firstLineOf(r.output));
            return false;
        }
        return true;
    }

    private static String findLlvmProfdata(Toolchain tc) {
        final List<String> candidates = new ArrayList<>();
        final String exePath = tc.executable;
        final int slash = Math.max(exePath.lastIndexOf('/'), exePath.lastIndexOf('\\'));
        if (slash > 0) {
            candidates.add(exePath.substring(0, slash + 1) + "llvm-profdata" + (nativeOs().equals("windows") ? ".exe" : ""));
        }
        candidates.add("llvm-profdata");
        for (String candidate : candidates) {
            final ProcResult r = runQuiet(Arrays.asList(candidate, "--version"), null, null, PROBE_TIMEOUT_SECONDS);
            if (r.exit == 0) return candidate;
        }
        return null;
    }

    /* ------------------------------------------------------------------ */
    /* MSVC /arch from the actual CPU                                      */
    /* ------------------------------------------------------------------ */

    private static volatile boolean msvcArchProbed;
    private static volatile String msvcArch;

    /**
     * MSVC has no {@code -march=native}; pick the highest instruction-set
     * level the host CPU supports by running a CPRID probe compiled with the
     * same toolchain (AVX2 checked with the OS XSAVE state as well).
     */
    private static String msvcArchFlag(Toolchain tc) {
        if (tc.family != Family.MSVC) return null;
        if (isArm()) return null;
        if (msvcArchProbed) return msvcArch;
        synchronized (CppScriptCompiler.class) {
            if (msvcArchProbed) return msvcArch;
            msvcArchProbed = true;
            try {
                final Path dir = cacheRoot().resolve("probe");
                Files.createDirectories(dir);
                final Path src = dir.resolve("cpuid_probe.cpp");
                Files.write(src, ("#include <intrin.h>\n"
                        + "#include <cstdio>\n"
                        + "int main() {\n"
                        + "    int r[4] = {0, 0, 0, 0};\n"
                        + "    __cpuid(r, 1);\n"
                        + "    const bool avx = (r[2] & (1 << 28)) != 0;\n"
                        + "    const bool xs = (r[2] & (1 << 27)) != 0;\n"
                        + "    unsigned long long xcr0 = 0;\n"
                        + "    if (xs) xcr0 = _xgetbv(0);\n"
                        + "    __cpuidex(r, 7, 0);\n"
                        + "    const bool avx2 = avx && ((r[1] & (1 << 5)) != 0) && ((xcr0 & 0x6) == 0x6);\n"
                        + "    printf(\"%d %d\\n\", avx2 ? 1 : 0, avx ? 1 : 0);\n"
                        + "    return 0;\n"
                        + "}\n").getBytes(StandardCharsets.US_ASCII));
                final ProcResult build = runQuiet(Arrays.asList("cl.exe", "/nologo", "/MT", "/Od",
                                "cpuid_probe.cpp", "/Fe:cpuid_probe.exe"),
                        dir, tc.environment, COMPILE_TIMEOUT_SECONDS);
                if (build.exit == 0) {
                    final ProcResult run = runQuiet(Collections.singletonList("cpuid_probe.exe"),
                            dir, tc.environment, PROBE_TIMEOUT_SECONDS);
                    final String[] parts = run.output.trim().split("\\s+");
                    if (run.exit == 0 && parts.length >= 2) {
                        if ("1".equals(parts[0])) msvcArch = "/arch:AVX2";
                        else if ("1".equals(parts[1])) msvcArch = "/arch:AVX";
                    }
                }
                if (msvcArch == null) msvcArch = "";
                JCMLogger.info("[JCM][cpp] MSVC CPU probe: {}", msvcArch.isEmpty() ? "no /arch flag (SSE2 baseline)" : msvcArch);
            } catch (Throwable t) {
                msvcArch = "";
                JCMLogger.warn("[JCM][cpp] MSVC CPU probe failed: {}", t.toString());
            }
            return msvcArch.isEmpty() ? null : msvcArch;
        }
    }

    /**
     * Bound the compile cache: keep the 48 most recently used build dirs
     * (plus anything loaded in this process); drop older ones together with
     * their PGO data. Without this every pack edit would leak a shared object
     * forever under <config>/jcm/native_cpp.
     */
    private static void pruneOldBuilds() {
        try {
            /* Another running instance may have any build here mapped and
               might not have written a .used marker yet (older JCM, or the
               marker predates this fix): never prune while one is alive
               (review #12). */
            if (hasOtherLiveInstance()) return;
            final Path buildRoot = cacheRoot().resolve("build");
            final Path pgoRoot = cacheRoot().resolve("pgo");
            final List<Path> dirs = new ArrayList<>();
            try (Stream<Path> children = Files.list(buildRoot)) {
                children.filter(Files::isDirectory).forEach(dirs::add);
            }
            final int keep = 48;
            if (dirs.size() <= keep + 16) return;
            dirs.sort((a, b) -> Long.compare(lastUsed(b), lastUsed(a)));
            final long now = System.currentTimeMillis();
            for (int i = keep; i < dirs.size(); i++) {
                final String name = dirs.get(i).getFileName().toString();
                /* Another game instance may have dlopen'd this very file:
                   it touches .used on load, and that marker is valid for a
                   day. Never delete a build any instance used recently. */
                if (LOADED_THIS_SESSION.contains(name) || now - lastUsed(dirs.get(i)) < PRUNE_PROTECT_MILLIS) continue;
                try {
                    deleteTree(dirs.get(i));
                    deleteTree(pgoRoot.resolve(name));
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final Object LEASE_LOCK = new Object();

    /** Keep this instance's presence lease fresh so other game instances
     *  sharing the config directory do not prune builds that may still be
     *  mapped here (review #12). Driven from the client tick; writes at most
     *  once per 5 s. */
    public static void tickHeartbeat() {
        final long now = System.currentTimeMillis();
        if (now - leaseLastWritten < LEASE_WRITE_INTERVAL_MILLIS) return;
        synchronized (LEASE_LOCK) {
            if (now - leaseLastWritten < LEASE_WRITE_INTERVAL_MILLIS) return;
            leaseLastWritten = now;
            try {
                final Path dir = cacheRoot().resolve(INSTANCES_DIR);
                Files.createDirectories(dir);
                Files.write(dir.resolve(INSTANCE_ID + ".lease"), Long.toString(now).getBytes(StandardCharsets.UTF_8));
                // drop leases of instances that were killed long ago
                try (Stream<Path> leases = Files.list(dir)) {
                    leases.filter(p -> p.getFileName().toString().endsWith(".lease")).forEach(p -> {
                        if (p.getFileName().toString().equals(INSTANCE_ID + ".lease")) return;
                        try {
                            if (now - Files.getLastModifiedTime(p).toMillis() > LEASE_FRESH_MILLIS * 10) Files.deleteIfExists(p);
                        } catch (Throwable ignored) {
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean hasOtherLiveInstance() {
        try {
            final Path dir = cacheRoot().resolve(INSTANCES_DIR);
            if (!Files.isDirectory(dir)) return false;
            final long now = System.currentTimeMillis();
            try (Stream<Path> leases = Files.list(dir)) {
                return leases.filter(p -> p.getFileName().toString().endsWith(".lease"))
                        .filter(p -> !p.getFileName().toString().equals(INSTANCE_ID + ".lease"))
                        .anyMatch(p -> {
                            try {
                                return now - Files.getLastModifiedTime(p).toMillis() < LEASE_FRESH_MILLIS;
                            } catch (Throwable t) {
                                return false;
                            }
                        });
            }
        } catch (Throwable t) {
            return false;
        }
    }

    static {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    Files.deleteIfExists(cacheRoot().resolve(INSTANCES_DIR).resolve(INSTANCE_ID + ".lease"));
                } catch (Throwable ignored) {
                }
            }, "jcm-cpp-lease-cleanup"));
        } catch (Throwable ignored) {
        }
    }

    private static long lastUsed(Path buildDir) {
        final long used = readLong(buildDir.resolve(USED_FILE));
        if (used > 0) return used;
        try {
            return Files.getLastModifiedTime(buildDir).toMillis();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static long readLong(Path file) {
        try {
            if (!Files.isRegularFile(file)) return 0;
            return Long.parseLong(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /* ------------------------------------------------------------------ */
    /* Cache bookkeeping                                                   */
    /* ------------------------------------------------------------------ */

    /** Read the exact feature set of an existing build. Falls back to the
     *  legacy build.kind (gen/use/nopgo) written by older JCM builds. */
    private static Plan readPlan(Path planFile, Path kindFile) {
        try {
            if (Files.isRegularFile(planFile)) {
                return Plan.parse(new String(Files.readAllBytes(planFile), StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
        final String kind = readKind(kindFile);
        if ("gen".equals(kind) || "use".equals(kind)) return new Plan(kind, true, true);
        if ("nopgo".equals(kind)) return new Plan("none", true, true);
        return null;
    }

    private static int readInt(Path file) {
        try {
            if (!Files.isRegularFile(file)) return 0;
            return Integer.parseInt(new String(Files.readAllBytes(file), StandardCharsets.UTF_8).trim());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /** Count one launch that used the instrumented image, once per process. */
    private static void countGenLaunch(Path file, String key) {
        if (!LOADED_THIS_SESSION.contains(key)) return;
        synchronized (GEN_LAUNCH_COUNTS) {
            if (!GEN_LAUNCH_COUNTS.add(key)) return;
        }
        try {
            Files.write(file, Integer.toString(readInt(file) + 1).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static final Set<String> GEN_LAUNCH_COUNTS =
            Collections.synchronizedSet(new HashSet<String>());

    /** Remember that the first (plain optimised) launch happened, so the next
     *  launch moves on to the PGO training build. */
    private static void markPhase(Path phaseFile, String key) {
        /* Stay on the plain build for the rest of THIS process (an F3+T
           reload must not switch to the instrumented image mid-session); the
           persisted phase moves the next launch on to the PGO training build. */
        FIRST_RUN_KEYS.add(key);
        try {
            if (readInt(phaseFile) == 0) Files.write(phaseFile, "1".getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    private static boolean isEmptyFile(Path path) {
        try {
            return Files.size(path) == 0;
        } catch (Throwable t) {
            return true;
        }
    }

    /** Mark a build as used right now. pruneOldBuilds() uses this as a
     *  cross-process "in use" signal, so two game instances sharing the same
     *  config directory cannot delete each other's mapped libraries. */
    private static void touchUsed(Path buildDir) {
        try {
            Files.write(buildDir.resolve(USED_FILE), Long.toString(System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
    }

    /* ------------------------------------------------------------------ */
    /* Host CPU fingerprint                                                */
    /* ------------------------------------------------------------------ */

    private static volatile String cpuSignatureCache;

    /**
     * Hash of the ISA macros {@code -march=native} expands to. That is the
     * exact set of instructions the compiler may emit, so copying a cached
     * .so onto a machine with a different CPU (or sharing one config dir)
     * can no longer execute an unsupported instruction (review #2). Falls
     * back to OS CPU flags when the probe is unavailable.
     */
    private static String cpuSignature(Toolchain tc) {
        if (cpuSignatureCache != null) return cpuSignatureCache;
        synchronized (CppScriptCompiler.class) {
            if (cpuSignatureCache != null) return cpuSignatureCache;
            String result = null;
            try {
                final Path dir = cacheRoot().resolve("probe");
                Files.createDirectories(dir);
                final Path empty = dir.resolve("empty.cpp");
                if (!Files.isRegularFile(empty)) Files.write(empty, new byte[0]);
                final ProcResult r = runQuiet(Arrays.asList(tc.executable, "-std=c++17",
                                "-march=native", "-dM", "-E", "-x", "c++", empty.toAbsolutePath().toString()),
                        null, null, PROBE_TIMEOUT_SECONDS);
                if (r.exit == 0 && !r.output.isEmpty()) {
                    final List<String> defs = new ArrayList<>();
                    for (String line : r.output.split("\\r?\\n")) {
                        if (!line.startsWith("#define __")) continue;
                        final String name = line.substring(8).split("\\s+")[0];
                        if (ISA_MACRO.matcher(name).find()) defs.add(line.trim());
                    }
                    if (!defs.isEmpty()) {
                        Collections.sort(defs);
                        final MessageDigest md = MessageDigest.getInstance("SHA-256");
                        for (String def : defs) md.update(def.getBytes(StandardCharsets.UTF_8));
                        result = "macros-" + toHex(md.digest()).substring(0, 16);
                    }
                }
            } catch (Throwable ignored) {
            }
            if (result == null) result = fallbackCpuSignature();
            cpuSignatureCache = result;
            JCMLogger.debug("[JCM][cpp] CPU fingerprint: {}", result);
            return result;
        }
    }

    private static String fallbackCpuSignature() {
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            update(md, System.getProperty("os.name", ""));
            update(md, System.getProperty("os.arch", ""));
            update(md, Integer.toString(Runtime.getRuntime().availableProcessors()));
            final String env = System.getenv("PROCESSOR_IDENTIFIER");
            if (env != null) update(md, env);
            final Path cpuinfo = Paths.get("/proc/cpuinfo");
            if (Files.isRegularFile(cpuinfo)) {
                for (String line : Files.readAllLines(cpuinfo, StandardCharsets.UTF_8)) {
                    if (line.startsWith("flags") || line.startsWith("Features")) update(md, line.trim());
                }
            }
            return "fallback-" + toHex(md.digest()).substring(0, 16);
        } catch (Throwable t) {
            return "fallback-unknown";
        }
    }

    /* ------------------------------------------------------------------ */
    /* Process helpers                                                     */
    /* ------------------------------------------------------------------ */

    private static final class ProcResult {
        final int exit;
        final String output;

        ProcResult(int exit, String output) {
            this.exit = exit;
            this.output = output == null ? "" : output;
        }
    }

    private static ProcResult runQuiet(List<String> command, Path workDir, Map<String, String> env, long timeoutSeconds) {
        return runQuiet(command, workDir, env, timeoutSeconds, null);
    }

    private static ProcResult runQuiet(List<String> command, Path workDir, Map<String, String> env,
                                       long timeoutSeconds, Path logFile) {
        Path tempLog = null;
        try {
            final ProcessBuilder pb = new ProcessBuilder(command);
            if (workDir != null) pb.directory(workDir.toFile());
            if (env != null && !env.isEmpty()) {
                /* Windows environment variable names are case-insensitive;
                   replace an existing entry instead of adding a same-named
                   twin (Path vs PATH). */
                final Map<String, String> target = pb.environment();
                for (Map.Entry<String, String> e : env.entrySet()) {
                    final List<String> stale = new ArrayList<>();
                    for (String existingKey : target.keySet()) {
                        if (!existingKey.equals(e.getKey()) && existingKey.equalsIgnoreCase(e.getKey())) stale.add(existingKey);
                    }
                    for (String staleKey : stale) target.remove(staleKey);
                    target.put(e.getKey(), e.getValue());
                }
            }
            pb.redirectErrorStream(true);
            final Path log = logFile != null ? logFile : (tempLog = Files.createTempFile("jcm_cpp_", ".log"));
            pb.redirectOutput(ProcessBuilder.Redirect.to(log.toFile()));
            final Process process = pb.start();
            final boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
                return new ProcResult(-1, readLog(log) + "\n[timed out after " + timeoutSeconds + "s]");
            }
            return new ProcResult(process.exitValue(), readLog(log));
        } catch (Throwable t) {
            return new ProcResult(-1, "Cannot run program " + command.get(0) + ": " + t);
        } finally {
            if (tempLog != null) {
                try {
                    Files.deleteIfExists(tempLog);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readLog(Path log) {
        try {
            return new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    private static String readKind(Path kindFile) {
        try {
            return new String(Files.readAllBytes(kindFile), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String firstNonEmptyLine(String text) {
        if (text == null) return "";
        for (String line : text.split("\\r?\\n")) {
            if (!line.trim().isEmpty()) return line.trim();
        }
        return "";
    }

    private static String firstLineOf(String text) {
        final String line = firstNonEmptyLine(text);
        return line.length() > 200 ? line.substring(0, 200) + "…" : line;
    }

    private static String firstFailureSummary(String output) {
        return output == null ? "(no output)" : firstLineOf(output);
    }

    private static String truncate(String text) {
        if (text == null) return "";
        return text.length() <= MAX_LOG_CHARS ? text : text.substring(0, MAX_LOG_CHARS) + "\n… (truncated)";
    }

    /* ------------------------------------------------------------------ */
    /* Hashing                                                             */
    /* ------------------------------------------------------------------ */

    private static String buildKey(Toolchain tc, Options opt, String includeStamp, String cpuSignature,
                                   String resourcePath, byte[] source) {
        try {
            final MessageDigest md = MessageDigest.getInstance("SHA-256");
            update(md, tc.family.name());
            update(md, tc.executable);
            update(md, tc.versionText);
            update(md, opt.optimization());
            update(md, Boolean.toString(opt.nativeOptimization()));
            update(md, Boolean.toString(opt.pgo()));
            update(md, Boolean.toString(opt.lto()));
            update(md, includeStamp);
            update(md, COMPILER_IMPL_VERSION);
            update(md, cpuSignature);
            update(md, nativeOs() + "/" + System.getProperty("os.arch", ""));
            update(md, resourcePath);
            md.update(source);
            return toHex(md.digest()).substring(0, 24);
        } catch (Throwable t) {
            throw new IllegalStateException("SHA-256 unavailable", t);
        }
    }

    private static void update(MessageDigest md, String value) {
        md.update((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        md.update((byte) '\n');
    }

    private static String toHex(byte[] bytes) {
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
