package com.lx862.jcm.nativeapi;

import com.google.gson.*;
import com.lx862.mtrscripting.lib.org.mozilla.javascript.NativeObject;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import com.lx862.jcm.mod.render.mesh.RawModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;

/** Direct access to the same Java objects used by JS, without evaluating scripts. */
public final class NativeApiSession {
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final Map<String, NativeApiSession> SESSIONS = new ConcurrentHashMap<>();
    /** Byte-content lookup for the upcall path: avoids new String(key) on
     *  every API call while still matching the exact session key bytes. */
    private static final Map<ByteKey, NativeApiSession> SESSIONS_BY_KEY = new ConcurrentHashMap<>();
    private static final ThreadLocal<ByteKey> KEY_PROBE = ThreadLocal.withInitial(ByteKey::new);
    private static final ThreadLocal<ArrayDeque<JsonOutput>> OUTPUT_POOL = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<FastReply> FAST_REPLY = ThreadLocal.withInitial(FastReply::new);
    private static final ThreadLocal<Utf8Reader> REQUEST_READER = ThreadLocal.withInitial(Utf8Reader::new);
    private static final ThreadLocal<NativeApiSession> ACTIVE = new ThreadLocal<>();
    /* Resolution caches (review-6 A): overload selection is a pure function
       of (declaring class, member, static-ness, argument runtime classes).
       A tiny thread-local direct-mapped cache answers the hot repeated calls
       without allocating, backed by a global map for the full signature. */
    private static final ThreadLocal<CallSiteCache> CALL_SITE = ThreadLocal.withInitial(CallSiteCache::new);
    private static final ConcurrentHashMap<String, ResolvedCall> RESOLVED_CALLS = new ConcurrentHashMap<>();
    private static final ThreadLocal<BinaryReader> BINARY_READER = ThreadLocal.withInitial(BinaryReader::new);
    private static final Object[] NO_ARGS = new Object[0];
    private static final AtomicLong NEXT_HANDLE = new AtomicLong(1);
    private static final ExecutorService BACKGROUND = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "JCM native background worker");
        thread.setDaemon(true);
        return thread;
    });
    private static final Map<String, String> TYPES = new LinkedHashMap<>();
    /** Values of TYPES, snapshotted once: resolveClass scanned the whole map
     *  (containsValue) on every class resolution. */
    private static final Set<String> TYPE_NAMES = new HashSet<>();
    static {
        String util = "com.lx862.mtrscripting.core.util.";
        register("Resources", util + "ScriptResourceUtil");
        for (String name : new String[]{"GraphicsTexture", "Matrices"}) register(name, util + name);
        register("Vector3f", util + "ScriptVector3f");
        for (String name : new String[]{"StateTracker", "CycleTracker", "RateLimit", "Networking", "Files", "DataReader"}) register(name, util + name + "JS");
        for (String name : new String[]{"ModelManager", "RawModel", "RawMeshBuilder", "DynamicModelHolder", "Model"}) register(name, util + "model." + name + "JS");
        for (String name : new String[]{"ModelDrawCall", "QuadDrawCall"}) register(name, util + "render." + name);
        register("TickableSoundInstance", util + "sound.TickableSoundInstanceJS");
        for (String name : new String[]{"MinecraftClient", "VanillaText", "VoxelShape", "PlayerEntity", "ItemStack"}) {
            register(name, "com.lx862.mtrscripting.core.integration." + name + "Wrapper");
        }
        for (String name : new String[]{"Text", "Texture", "Rectangle"}) register(name, "com.lx862.jcm.mod.scripting.pids." + name + "Wrapper");
        register("MTRClientData", "org.mtr.client.MinecraftClientData");
        register("MTR", "com.lx862.mtrscripting.mod.impl.mtr.util.MTRWrapperJS");
        register("TextUtil", "com.lx862.mtrscripting.mod.impl.mtr.util.TextUtilJS");
        for (String name : new String[]{"TransportMode", "Route", "RouteType", "Station", "StationExit", "Siding", "Platform", "SimplifiedRoute", "SimplifiedRoutePlatform", "VehicleExtraData", "PathData", "Rail", "Position"}) register(name, "org.mtr.core." + name);
        register("Vector", "org.mtr.core.tool.Vector");
        register("Direction", "net.minecraft.core.Direction");
        register("DisplayHelper", "com.lx862.jcm.nativeapi.NativeDisplayHelper");
        register("RenderManager", util + "render.ScriptRenderManager");
        register("SoundManager", util + "sound.ScriptSoundManager");
        register("NetworkResponse", util + "NetworkingJS$NetworkResponse");
        register("Vehicle", "org.mtr.core.data.Vehicle");
        register("VehicleRidingEntity", "org.mtr.core.data.VehicleRidingEntity");
        register("Route.CircularState", "org.mtr.core.data.Route$CircularState");
        register("CircularState", "org.mtr.core.data.Route$CircularState");
        TYPE_NAMES.addAll(TYPES.values());
    }

    private static void register(String alias, String name) { TYPES.put(alias, name); }

    /* MC 1.17.1 bundles Gson 2.8.0, which predates the static
     * JsonParser.parseString (added in Gson 2.8.6); every other target
     * version ships a newer Gson. Manifold picks the right call per version. */
    private static JsonElement parseJson(String json) {
        #if MC_VERSION <= "11701"
        return new JsonParser().parse(json);
        #else
        return JsonParser.parseString(json);
        #endif
    }

    private static final ClassValue<Map<String, List<Method>>> METHODS = new ClassValue<>() {
        @Override protected Map<String, List<Method>> computeValue(Class<?> type) {
            Map<String, List<Method>> result = new HashMap<>();
            for (Method method : type.getMethods()) {
                Method visible = publicDeclaration(type, method);
                if (visible != null) result.computeIfAbsent(method.getName(), k -> new ArrayList<>()).add(visible);
            }
            return result;
        }
    };

    private static Method publicDeclaration(Class<?> type, Method method) {
        if (Modifier.isPublic(method.getDeclaringClass().getModifiers()) && !method.getDeclaringClass().getName().startsWith("sun.")) return method;
        for (Class<?> iface : type.getInterfaces()) {
            try { return iface.getMethod(method.getName(), method.getParameterTypes()); }
            catch (NoSuchMethodException ignored) {}
        }
        Class<?> parent = type.getSuperclass();
        if (parent == null) return null;
        try { return publicDeclaration(parent, parent.getMethod(method.getName(),method.getParameterTypes())); }
        catch (NoSuchMethodException e) { return null; }
    }

    private final String key;
    private final ByteKey byteKey;
    private final Map<Long, Object> objects = new ConcurrentHashMap<>();
    private final IdentityHashMap<Object, Long> identities = new IdentityHashMap<>();
    private final Map<Long, Integer> references = new HashMap<>();
    private final Set<Object> owned = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Future<?>> tasks = new CopyOnWriteArrayList<>();
    private final ReentrantReadWriteLock lifetime = new ReentrantReadWriteLock();
    private final Object console;
    private final NativeTiming timing = new NativeTiming();
    private volatile Object context;
    private volatile Object wrapper;
    /* volatile: bind() writes these on the render thread, dispatch() can run
       on the "JCM native background worker" thread (Background.submit) — a
       plain field allowed the worker to read a stale scriptInput/resourceBase. */
    private volatile JsonElement scriptInput = JsonNull.INSTANCE;
    private volatile String resourceBase = "minecraft:";
    private volatile boolean closed;
    private volatile boolean callbacksStopped;

    private NativeApiSession(String key) {
        this.key = key;
        this.byteKey = ByteKey.of(key);
        try { console = Class.forName("com.lx862.mtrscripting.core.util.ConsoleJS").getConstructor().newInstance(); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    public static NativeApiSession bind(String key, Object context, Object wrapper, JsonElement input, String resourceBase) {
        NativeApiSession session = SESSIONS.computeIfAbsent(key, NativeApiSession::new);
        if (SESSIONS_BY_KEY.get(session.byteKey) == null) SESSIONS_BY_KEY.putIfAbsent(session.byteKey, session);
        session.context = context;
        session.wrapper = wrapper;
        session.scriptInput = input == null ? JsonNull.INSTANCE : input;
        session.resourceBase = resourceBase;
        session.timing.step();
        return session;
    }

    public static byte[] invoke(byte[] key, byte[] request) {
        final FastReply reply = invokeFast(key, 0, key.length, request, 0, request.length);
        return Arrays.copyOf(reply.data, reply.length);
    }

    /**
     * Allocation-light invoke_api entry used by the FFM/poller upcalls.
     * Key and request are matched/parsed by bytes (no new String, no Gson
     * reply String and no reply byte[] per call); the returned FastReply is a
     * per-thread reusable buffer valid until the next invokeFast call on this
     * thread — the bridge copies it out synchronously.
     */
    public static FastReply invokeFast(byte[] key, int keyOffset, int keyLength,
                                       byte[] request, int requestOffset, int requestLength) {
        final FastReply reply = FAST_REPLY.get();
        final ByteKey probe = KEY_PROBE.get().set(key, keyOffset, keyLength);
        final NativeApiSession session = SESSIONS_BY_KEY.get(probe);
        if (session == null) {
            reply.set("{\"error\":\"native API session is disposed\"}", StandardCharsets.UTF_8);
            return reply;
        }
        final ArrayDeque<JsonOutput> pool = OUTPUT_POOL.get();
        JsonOutput out = pool.pollFirst();
        if (out == null) out = new JsonOutput(1024);
        try {
            session.invokeToFast(request, requestOffset, requestLength, out);
            reply.set(out.buffer(), out.length());
            return reply;
        } finally {
            out.reset();
            if (pool.size() < 8) pool.offerFirst(out);
        }
    }

    /** Reusable per-thread reply buffer holder. */
    public static final class FastReply {
        public byte[] data = new byte[256];
        public int length;

        void set(byte[] src, int len) {
            if (data.length < len) data = new byte[Math.max(len, data.length * 2)];
            System.arraycopy(src, 0, data, 0, len);
            length = len;
        }
        void set(String text, java.nio.charset.Charset charset) {
            final byte[] bytes = text.getBytes(charset);
            set(bytes, bytes.length);
        }
    }

    private void invokeToFast(byte[] request, int requestOffset, int requestLength, JsonOutput out) {
        lifetime.readLock().lock();
        NativeApiSession previous = ACTIVE.get();
        ACTIVE.set(this);
        try {
            if (closed) throw new IllegalStateException("native API session is disposed");
            final JsonElement value;
            /* Binary fast path: first byte 0xB1 is the compact request protocol
               emitted by mtr::Api::Channel; anything else stays Gson JSON. */
            if (requestLength > 0 && requestOffset < request.length
                    && (request[requestOffset] & 0xFF) == BINARY_MAGIC) {
                value = dispatchBinary(request, requestOffset + 1, requestOffset + requestLength);
            } else {
                final Reader reader = REQUEST_READER.get().reset(request, requestOffset, requestLength);
                final JsonElement requestElement;
                #if MC_VERSION <= "11701"
                requestElement = new JsonParser().parse(reader);
                #else
                requestElement = JsonParser.parseReader(reader);
                #endif
                value = dispatch(requestElement.getAsJsonObject());
            }
            out.beginObjectValue();
            out.writeJson(value);
            out.endObjectValue();
        } catch (Throwable e) {
            Throwable cause = e instanceof InvocationTargetException ? ((InvocationTargetException)e).getTargetException() : e;
            out.reset();
            out.beginError(cause.toString());
        } finally {
            if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
            lifetime.readLock().unlock();
        }
    }

    public String invoke(String request) {
        lifetime.readLock().lock();
        NativeApiSession previous = ACTIVE.get();
        ACTIVE.set(this);
        try {
            if (closed) throw new IllegalStateException("native API session is disposed");
            JsonObject reply = new JsonObject();
            reply.add("value", dispatch(parseJson(request).getAsJsonObject()));
            return JSON.toJson(reply);
        } catch (Throwable e) {
            /* Throwable, not Exception: a StackOverflowError/OOM escaping up
               the host upcall breaks the JSON reply contract with the
               C++ caller; degrade to an error reply like every other failure. */
            Throwable cause = e instanceof InvocationTargetException ? ((InvocationTargetException)e).getTargetException() : e;
            JsonObject error = new JsonObject();
            error.addProperty("error", cause.toString());
            return JSON.toJson(error);
        } finally {
            if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
            lifetime.readLock().unlock();
        }
    }

    /** Binary request protocol (mirrors native/include/mtr/api.hpp Channel):
     *  [0xB1][version=1][op][...]. Values are typed inline so the hot path
     *  never parses JSON text, never allocates JsonObject/JsonArray/JsonPrimitive
     *  request nodes, and resolves the target method through CallSiteCache. */
    private static final int BINARY_MAGIC = 0xB1;
    private static final byte OP_ROOT = 0, OP_RELEASE = 1, OP_NEW = 2, OP_CALL = 3, OP_GET = 4, OP_SET = 5;
    private static final byte TGT_CLASS = 0, TGT_HANDLE = 1;
    private static final byte VAL_NULL = 0, VAL_FALSE = 1, VAL_TRUE = 2, VAL_LONG = 3,
            VAL_DOUBLE = 4, VAL_STRING = 5, VAL_HANDLE = 6, VAL_ARRAY = 7;

    private JsonElement dispatchBinary(byte[] data, int offset, int end) throws Exception {
        final BinaryReader reader = BINARY_READER.get().reset(data, offset, end, objects);
        final int version = reader.readUnsignedByte();
        if (version != 1) throw new IllegalArgumentException("Unsupported native API binary version " + version);
        final int op = reader.readUnsignedByte();
        if (op == OP_ROOT) {
            return rootValue(reader.readString());
        }
        if (op == OP_RELEASE) {
            release(reader.readLong());
            return JsonNull.INSTANCE;
        }
        Object target;
        final int targetKind = reader.readUnsignedByte();
        if (targetKind == TGT_CLASS) {
            target = resolveClass(reader.readString());
        } else if (targetKind == TGT_HANDLE) {
            target = objects.get(reader.readLong());
            if (target == null) throw new IllegalArgumentException("Expired native object handle");
        } else {
            throw new IllegalArgumentException("Unknown native API target kind " + targetKind);
        }
        if (target == null) throw new IllegalArgumentException("Null native API target");
        if (op == OP_NEW) {
            final Class<?> type = (Class<?>) target;
            final Object[] args = reader.readArgs();
            final ResolvedCall call = resolveCall(type, "<init>", args, false, true);
            final Object value;
            try {
                value = ((Constructor<?>) call.executable).newInstance(coerceArgs(call, args));
            } catch (InvocationTargetException e) {
                throw (Exception) (e.getTargetException() instanceof Exception ? e.getTargetException() : e);
            }
            own(value);
            return encode(value);
        }
        final Class<?> type = target instanceof Class<?> ? (Class<?>) target : target.getClass();
        final String member = reader.readString();
        if (type.isArray()) {
            if (member.equals("size") || member.equals("length")) {
                if (op == OP_CALL) reader.readArgs();
                return encode(Array.getLength(target));
            }
            if (op == OP_GET) return encode(Array.get(target, Integer.parseInt(member)));
            final int index = op == OP_CALL ? reader.readArgsIndex() : Integer.parseInt(member);
            if (op == OP_SET) {
                Array.set(target, index, coerce(reader.readValue(), type.getComponentType()));
                return JsonNull.INSTANCE;
            }
            return encode(Array.get(target, index));
        }
        if (op == OP_GET || op == OP_SET) {
            if (target instanceof Map<?, ?>) {
                if (op == OP_GET) return encode(((Map<?, ?>) target).get(member));
                ((Map<Object, Object>) target).put(member, reader.readValue());
                return JsonNull.INSTANCE;
            }
            final Field field = type.getField(member);
            if (op == OP_GET) return encode(field.get(target instanceof Class<?> ? null : target));
            field.set(target instanceof Class<?> ? null : target, coerce(reader.readValue(), field.getType()));
            return JsonNull.INSTANCE;
        }
        if (op != OP_CALL) throw new IllegalArgumentException("Unknown native API operation: " + op);
        final Object[] args = reader.readArgs();
        if (target instanceof Class<?> && ((Class<?>) target).getName().equals(TYPES.get("Resources"))
                && (member.equals("idr") || member.equals("idRelative"))) {
            final ResourceLocation base = ResourceLocation.parse(resourceBase);
            final String path = (String) args[0];
            return encode(ResourceLocation.parse(base.getNamespace() + ":" + java.nio.file.Path.of(base.getPath()).resolveSibling(path).normalize().toString().replace('\\', '/')));
        }
        final ResolvedCall call = resolveCall(type, member, args, target instanceof Class<?>, false);
        final Object result;
        try {
            result = ((Method) call.executable).invoke(target instanceof Class<?> ? null : target, coerceArgs(call, args));
        } catch (InvocationTargetException e) {
            throw (Exception) (e.getTargetException() instanceof Exception ? e.getTargetException() : e);
        }
        if (member.equals("close") || member.equals("dispose")) {
            synchronized (owned) { owned.remove(target); }
        }
        if (member.equals("create") || member.equals("copyForMaterialChanges")) own(result);
        return encode(result);
    }

    private JsonElement rootValue(String name) {
        switch (name) {
            case "context": return encode(context);
            case "wrapper": return encode(wrapper);
            case "SCRIPT_INPUT": return scriptInput;
            case "console": return encode(console);
            case "Timing": return encode(timing);
            case "BackgroundWorker": return encode(new Background(this));
            default: throw new IllegalArgumentException("Unknown native API root");
        }
    }

    /* ---- CallSiteCache / ResolvedCall / BinaryReader ---- */

    private static final class ResolvedCall {
        final Executable executable;
        final Class<?>[] parameterTypes;
        final boolean varArgs;
        final boolean constructor;
        final boolean classTarget;

        ResolvedCall(Executable executable, boolean constructor, boolean classTarget) {
            this.executable = executable;
            this.parameterTypes = executable.getParameterTypes();
            this.varArgs = executable.isVarArgs();
            this.constructor = constructor;
            this.classTarget = classTarget;
        }
    }

    /** Thread-local direct-mapped cache: zero allocation on a hit. */
    private static final class CallSiteCache {
        private static final int SIZE = 128;
        private final Class<?>[] types = new Class<?>[SIZE];
        private final String[] members = new String[SIZE];
        private final ResolvedCall[] calls = new ResolvedCall[SIZE];
        private final Class<?>[][] argTypes = new Class<?>[SIZE][];
        private final int[] argCounts = new int[SIZE];
        /* Numeric fit tier per argument (see numericFit): integral values
         * that fit an int and those that do not select DIFFERENT overloads
         * (int vs long), so the resolved call must be partitioned by it. */
        private final int[][] argFits = new int[SIZE][];

        ResolvedCall lookup(Class<?> type, String member, Object[] args, boolean classTarget, boolean constructor) {
            final int hash = ((type.hashCode() * 31 + member.hashCode()) * 31
                    + (classTarget ? 1 : 0) + (constructor ? 2 : 0) + args.length) * 31;
            final int slot = (hash ^ (hash >>> 16)) & (SIZE - 1);
            final ResolvedCall call = calls[slot];
            if (call == null || call.constructor != constructor || call.classTarget != classTarget
                    || argCounts[slot] != args.length
                    || types[slot] != type || !members[slot].equals(member)) return null;
            final Class<?>[] cached = argTypes[slot];
            if (cached == null) return null;
            final int[] fits = argFits[slot];
            for (int i = 0; i < args.length; i++) {
                final Object arg = args[i];
                if (cached[i] != (arg == null ? null : arg.getClass())) return null;
                if (fits != null && fits[i] != numericFit(arg)) return null;
            }
            return call;
        }

        void store(Class<?> type, String member, Object[] args, ResolvedCall call) {
            final int hash = ((type.hashCode() * 31 + member.hashCode()) * 31
                    + (call.classTarget ? 1 : 0) + (call.constructor ? 2 : 0) + args.length) * 31;
            final int slot = (hash ^ (hash >>> 16)) & (SIZE - 1);
            types[slot] = type;
            members[slot] = member;
            calls[slot] = call;
            argCounts[slot] = args.length;
            Class<?>[] cached = argTypes[slot];
            if (cached == null || cached.length < args.length) {
                cached = new Class<?>[Math.max(4, args.length)];
                argTypes[slot] = cached;
            }
            int[] fits = argFits[slot];
            if (fits == null || fits.length < args.length) {
                fits = new int[Math.max(4, args.length)];
                argFits[slot] = fits;
            }
            for (int i = 0; i < args.length; i++) {
                final Object arg = args[i];
                cached[i] = arg == null ? null : arg.getClass();
                fits[i] = numericFit(arg);
            }
        }
    }

    /** Numeric overload-selection tier: integral values inside vs outside the
     *  int range must never share a cached resolution. */
    private static int numericFit(Object arg) {
        if (arg instanceof Byte || arg instanceof Short || arg instanceof Integer) return 1;
        if (arg instanceof Long) {
            final long v = (Long) arg;
            return v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE ? 1 : 2;
        }
        if (arg instanceof Number) return 3;
        return 0;
    }

    private static ResolvedCall resolveCall(Class<?> type, String member, Object[] args,
                                            boolean classTarget, boolean constructor) {
        final CallSiteCache cache = CALL_SITE.get();
        ResolvedCall call = cache.lookup(type, member, args, classTarget, constructor);
        if (call != null) return call;
        final StringBuilder key = new StringBuilder(64);
        key.append(constructor ? 'N' : 'M').append(classTarget ? 'S' : 'I').append('#')
                .append(type.getName()).append('#').append(member).append('#');
        for (Object arg : args) {
            key.append(arg == null ? "null" : arg.getClass().getName())
               .append('#').append(numericFit(arg)).append(',');
        }
        call = RESOLVED_CALLS.get(key.toString());
        if (call == null) {
            final List<? extends Executable> choices;
            if (constructor) {
                choices = Arrays.asList(type.getConstructors());
            } else {
                final List<Method> methods = METHODS.get(type).get(member);
                choices = methods == null ? Collections.emptyList() : methods;
            }
            call = selectBinary(choices, args, classTarget, constructor);
            /* Bounded memo: clear on pressure instead of growing forever. */
            if (RESOLVED_CALLS.size() >= 4096) RESOLVED_CALLS.clear();
            RESOLVED_CALLS.put(key.toString(), call);
        }
        cache.store(type, member, args, call);
        return call;
    }

    private static ResolvedCall selectBinary(List<? extends Executable> choices, Object[] args,
                                             boolean requireStatic, boolean constructor) {
        Executable winner = null;
        int best = Integer.MAX_VALUE;
        for (Executable choice : choices) {
            if (!constructor && requireStatic && !Modifier.isStatic(choice.getModifiers())) continue;
            final Class<?>[] types = choice.getParameterTypes();
            if (!choice.isVarArgs()) {
                if (types.length != args.length) continue;
            } else {
                if (args.length < types.length - 1) continue;
            }
            int score = choice.isVarArgs() ? 8 : 0;
            int i = 0;
            boolean ok = true;
            for (; i < args.length; i++) {
                final Class<?> param;
                if (choice.isVarArgs() && i >= types.length - 1 && !(args.length == types.length && isPackedArray(args[i], types[types.length - 1]))) {
                    param = types[types.length - 1].getComponentType();
                } else {
                    param = types[i];
                }
                final int c = matchCost(args[i], param);
                if (c < 0) { ok = false; break; }
                score += c;
            }
            if (ok && score < best) { winner = choice; best = score; }
        }
        if (winner == null) {
            throw new IllegalArgumentException("No matching public overload for " + choices + " with " + Arrays.toString(args));
        }
        return new ResolvedCall(winner, constructor, requireStatic);
    }

    private static boolean isPackedArray(Object arg, Class<?> arrayType) {
        if (arg == null) return false;
        if (arrayType.isInstance(arg)) return true;
        return (arg instanceof Object[] || arg instanceof List<?>) && arrayType.isArray();
    }

    private static int matchCost(Object value, Class<?> type) {
        if (value == null) return type.isPrimitive() ? -1 : 0;
        /* Existing JSON convert() accepts any value for a String parameter
           via String.valueOf(); keep the same coercion on the binary path
           (e.g. console.log("native", 42) against a String... stub). */
        if (type == String.class) return value instanceof CharSequence ? 1 : 3;
        if (box(type).isInstance(value)) return type == Object.class ? 12 : 0;
        if (value instanceof Number) {
            if (!Number.class.isAssignableFrom(box(type))) return -1;
            return numericCost((Number) value, type);
        }
        if (type.isEnum() && value instanceof String) return 2;
        if (type.isPrimitive() && box(type).isInstance(value)) return 0;
        if (type.isArray()) {
            if (value instanceof Object[] || value instanceof List<?>) return 2;
            return -1;
        }
        return -1;
    }

    private static Object coerce(Object value, Class<?> type) {
        if (value == null) {
            if (type.isPrimitive()) throw new IllegalArgumentException("Null primitive");
            return null;
        }
        if (type == Object.class) return value;
        if (box(type).isInstance(value)) return value;
        if (value instanceof Number) {
            final Number number = (Number) value;
            if (type == int.class || type == Integer.class) return number.intValue();
            if (type == long.class || type == Long.class) return number.longValue();
            if (type == float.class || type == Float.class) return number.floatValue();
            if (type == double.class || type == Double.class) return number.doubleValue();
            if (type == byte.class || type == Byte.class) return number.byteValue();
            if (type == short.class || type == Short.class) return number.shortValue();
        }
        if (type == String.class) return String.valueOf(value);
        if (type.isEnum() && value instanceof String) {
            @SuppressWarnings({"unchecked", "rawtypes"})
            final Object enumValue = Enum.valueOf((Class) type, (String) value);
            return enumValue;
        }
        if (type.isArray()) {
            final Object[] items = value instanceof List<?> list ? list.toArray() : (Object[]) value;
            final Class<?> component = type.getComponentType();
            final Object array = Array.newInstance(component, items.length);
            for (int i = 0; i < items.length; i++) Array.set(array, i, coerce(items[i], component));
            return array;
        }
        throw new IllegalArgumentException("Cannot convert " + value.getClass().getName() + " to " + type.getName());
    }

    private static Object[] coerceArgs(ResolvedCall call, Object[] args) {
        final Class<?>[] types = call.parameterTypes;
        if (!call.varArgs) {
            if (args.length != types.length) throw new IllegalArgumentException("Argument count mismatch");
            final Object[] out = new Object[types.length];
            for (int i = 0; i < types.length; i++) out[i] = coerce(args[i], types[i]);
            return out;
        }
        final int fixed = types.length - 1;
        final Object[] out = new Object[types.length];
        for (int i = 0; i < fixed; i++) out[i] = coerce(args[i], types[i]);
        final Class<?> arrayType = types[fixed];
        if (args.length == types.length && isPackedArray(args[fixed], arrayType)) {
            out[fixed] = coerce(args[fixed], arrayType);
        } else {
            final Class<?> component = arrayType.getComponentType();
            final int count = args.length - fixed;
            final Object array = Array.newInstance(component, count);
            for (int i = 0; i < count; i++) Array.set(array, i, coerce(args[fixed + i], component));
            out[fixed] = array;
        }
        return out;
    }

    /** Byte reader over the FastReply/request scratch byte[]; no per-call
     *  String/byte[] copies beyond the decoded values themselves. */
    private static final class BinaryReader {
        private byte[] data;
        private int pos;
        private int end;
        private Map<Long, Object> handles;

        BinaryReader reset(byte[] data, int offset, int end, Map<Long, Object> handles) {
            this.data = data;
            this.pos = offset;
            this.end = end;
            this.handles = handles;
            return this;
        }

        private void need(int count) {
            if (count < 0 || pos < 0 || end < pos || end > data.length || count > end - pos) {
                throw new IllegalArgumentException("Truncated native API binary request");
            }
        }

        int readUnsignedByte() { need(1); return data[pos++] & 0xFF; }

        long readLong() {
            need(8);
            long value = 0;
            for (int i = 7; i >= 0; i--) value = (value << 8) | (data[pos++] & 0xFFL);
            return value;
        }

        double readDouble() { return Double.longBitsToDouble(readLong()); }

        String readString() {
            need(4);
            int length = ((data[pos] & 0xFF) << 24) | ((data[pos + 1] & 0xFF) << 16)
                    | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            pos += 4;
            need(length);
            final String out = new String(data, pos, length, StandardCharsets.UTF_8);
            pos += length;
            return out;
        }

        Object readValue() {
            final int tag = readUnsignedByte();
            switch (tag) {
                case VAL_NULL: return null;
                case VAL_FALSE: return Boolean.FALSE;
                case VAL_TRUE: return Boolean.TRUE;
                case VAL_LONG: return readLong();
                case VAL_DOUBLE: return readDouble();
                case VAL_STRING: return readString();
                case VAL_HANDLE: {
                    final long handle = readLong();
                    final Object value = handles.get(handle);
                    if (value == null) throw new IllegalArgumentException("Expired native object handle");
                    return value;
                }
                case VAL_ARRAY: {
                    need(4);
                    final int count = ((data[pos] & 0xFF) << 24) | ((data[pos + 1] & 0xFF) << 16)
                            | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
                    pos += 4;
                    if (count < 0 || count > 1_000_000) throw new IllegalArgumentException("Invalid native array length " + count);
                    final Object[] items = new Object[count];
                    for (int i = 0; i < count; i++) items[i] = readValue();
                    return items;
                }
                default: throw new IllegalArgumentException("Unknown native value tag " + tag);
            }
        }

        Object[] readArgs() {
            need(4);
            final int count = ((data[pos] & 0xFF) << 24) | ((data[pos + 1] & 0xFF) << 16)
                    | ((data[pos + 2] & 0xFF) << 8) | (data[pos + 3] & 0xFF);
            pos += 4;
            if (count < 0 || count > 65535) throw new IllegalArgumentException("Invalid native argument count " + count);
            if (count == 0) return NO_ARGS;
            final Object[] args = new Object[count];
            for (int i = 0; i < count; i++) args[i] = readValue();
            return args;
        }

        int readArgsIndex() {
            final Object[] args = readArgs();
            if (args.length == 0 || !(args[0] instanceof Number)) throw new IllegalArgumentException("Array call requires an index");
            return ((Number) args[0]).intValue();
        }
    }

    private JsonElement dispatch(JsonObject request) throws Exception {
        String op = request.get("op").getAsString();
        if (op.equals("root")) {
            switch (request.get("name").getAsString()) {
                case "context": return encode(context);
                case "wrapper": return encode(wrapper);
                case "SCRIPT_INPUT": return scriptInput;
                case "console": return encode(console);
                case "Timing": return encode(timing);
                case "BackgroundWorker": return encode(new Background(this));
                default: throw new IllegalArgumentException("Unknown native API root");
            }
        }
        if (op.equals("release")) {
            release(request.get("handle").getAsLong());
            return JsonNull.INSTANCE;
        }
        Object target;
        if (request.has("class")) target = resolveClass(request.get("class").getAsString());
        else target = decode(request.get("target"));
        if (target == null) throw new IllegalArgumentException("Null native API target");
        if (op.equals("new")) {
            Class<?> type = (Class<?>)target;
            JsonArray args = request.getAsJsonArray("args");
            Executable selected = select(Arrays.asList(type.getConstructors()), args, false);
            Object value = ((Constructor<?>)selected).newInstance(arguments(selected, args));
            own(value);
            return encode(value);
        }
        Class<?> type = target instanceof Class<?> ? (Class<?>)target : target.getClass();
        String member = request.get("member").getAsString();
        if (type.isArray()) {
            if (member.equals("size") || member.equals("length")) return encode(Array.getLength(target));
            int index = op.equals("call") ? request.getAsJsonArray("args").get(0).getAsInt() : Integer.parseInt(member);
            if(op.equals("set")) { Array.set(target,index,convert(request.get("value"),type.getComponentType())); return JsonNull.INSTANCE; }
            return encode(Array.get(target,index));
        }
        if (op.equals("get") || op.equals("set")) {
            if (target instanceof Map<?, ?>) {
                if (op.equals("get")) return encode(((Map<?, ?>)target).get(member));
                ((Map<Object, Object>)target).put(member, decode(request.get("value")));
                return JsonNull.INSTANCE;
            }
            Field field = type.getField(member);
            if (op.equals("get")) return encode(field.get(target instanceof Class<?> ? null : target));
            field.set(target instanceof Class<?> ? null : target, convert(request.get("value"), field.getType()));
            return JsonNull.INSTANCE;
        }
        if (!op.equals("call")) throw new IllegalArgumentException("Unknown native API operation: " + op);
        // Native libraries have a declared resource base, unlike the JS parse stack.
        if (target instanceof Class<?> && ((Class<?>)target).getName().equals(TYPES.get("Resources")) && (member.equals("idr") || member.equals("idRelative"))) {
            ResourceLocation base = ResourceLocation.parse(resourceBase);
            String path = request.getAsJsonArray("args").get(0).getAsString();
            return encode(ResourceLocation.parse(base.getNamespace() + ":" + java.nio.file.Path.of(base.getPath()).resolveSibling(path).normalize().toString().replace('\\', '/')));
        }
        List<Method> methods = METHODS.get(type).getOrDefault(member, Collections.emptyList());
        JsonArray args = request.getAsJsonArray("args");
        Executable selected = select(methods, args, target instanceof Class<?>);
        Object result = ((Method)selected).invoke(target instanceof Class<?> ? null : target, arguments(selected, args));
        if (member.equals("close") || member.equals("dispose")) {
            synchronized (owned) { owned.remove(target); }
        }
        if (member.equals("create") || member.equals("copyForMaterialChanges")) own(result);
        return encode(result);
    }

    private void own(Object value) {
        if (value == null) return;
        try { value.getClass().getMethod("close"); synchronized (owned) { owned.add(value); } }
        catch (NoSuchMethodException ignored) {}
    }

    private Class<?> resolveClass(String alias) throws ClassNotFoundException {
        String name = TYPES.getOrDefault(alias, alias);
        if (!TYPE_NAMES.contains(name) && !name.startsWith("java.awt.") && !name.startsWith("java.lang.") && !name.startsWith("java.util.") && !name.startsWith("org.mtr.core.")) {
            throw new IllegalArgumentException("Class is not a scripting API: " + name);
        }
        return Class.forName(name);
    }

    private Executable select(List<? extends Executable> choices, JsonArray args, boolean requireStatic) {
        Executable winner = null;
        int best = Integer.MAX_VALUE;
        for (Executable choice : choices) {
            if (choice instanceof Method && requireStatic && !Modifier.isStatic(choice.getModifiers())) continue;
            Class<?>[] types = choice.getParameterTypes();
            if ((!choice.isVarArgs() && types.length != args.size()) || (choice.isVarArgs() && args.size() < types.length - 1)) continue;
            int score = choice.isVarArgs() ? 8 : 0;
            try {
                for (int i = 0; i < args.size(); i++) {
                    Class<?> type = choice.isVarArgs() && !packedVarargs(choice, args) && i >= types.length - 1 ? types[types.length - 1].getComponentType() : types[i];
                    Object decoded = decode(args.get(i));
                    if (decoded == null) { if (type.isPrimitive()) throw new IllegalArgumentException(); score += 2; }
                    else if (decoded instanceof Number && Number.class.isAssignableFrom(box(type))) {
                        convert(args.get(i), type);
                        score += numericCost((Number)decoded, type);
                    }
                    else if (box(type).isInstance(decoded)) score += type == Object.class ? 12 : 0;
                    else { convert(args.get(i), type); score += type == Object.class ? 12 : 3; }
                }
                if (score < best) { winner = choice; best = score; }
            } catch (RuntimeException ignored) {}
        }
        if (winner == null) throw new IllegalArgumentException("No matching public overload for " + choices + " with " + args);
        return winner;
    }

    private static int numericCost(Number value, Class<?> type) {
        boolean integral = value instanceof Long || value instanceof Integer;
        if (integral) {
            boolean fitsInt = value.longValue() >= Integer.MIN_VALUE && value.longValue() <= Integer.MAX_VALUE;
            if (type == int.class || type == Integer.class) return fitsInt ? 0 : 10;
            if (type == long.class || type == Long.class) return fitsInt ? 1 : 0;
            if (type == short.class || type == Short.class || type == byte.class || type == Byte.class) return 2;
            return type == double.class || type == Double.class ? 3 : 4;
        }
        if (type == double.class || type == Double.class) return 0;
        if (type == float.class || type == Float.class) return 1;
        return 8;
    }

    private Object[] arguments(Executable method, JsonArray args) {
        Class<?>[] types = method.getParameterTypes();
        Object[] result = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            if (method.isVarArgs() && !packedVarargs(method, args) && i == types.length - 1) {
                Object array = Array.newInstance(types[i].getComponentType(), args.size() - i);
                for (int j = i; j < args.size(); j++) Array.set(array, j - i, convert(args.get(j), types[i].getComponentType()));
                result[i] = array;
            } else result[i] = convert(args.get(i), types[i]);
        }
        return result;
    }

    private boolean packedVarargs(Executable method, JsonArray args) {
        if (!method.isVarArgs() || args.size() != method.getParameterCount()) return false;
        JsonElement last = args.get(args.size() - 1);
        if (last.isJsonArray()) return true;
        Object decoded = decode(last);
        return decoded != null && method.getParameterTypes()[args.size() - 1].isInstance(decoded);
    }

    private Object convert(JsonElement json, Class<?> type) {
        Object value = decode(json);
        if (value == null) { if (type.isPrimitive()) throw new IllegalArgumentException("Null primitive"); return null; }
        if (box(type).isInstance(value)) return value;
        if (type == String.class) return String.valueOf(value);
        if (type == JsonObject.class || type == JsonArray.class || type == JsonElement.class) return json;
        if (type.isEnum()) {
            String name = json.isJsonObject() ? json.getAsJsonObject().get("name").getAsString() : json.getAsString();
            return Enum.valueOf((Class)type, name);
        }
        if (type == NativeObject.class && json.isJsonObject()) return nativeObject(json.getAsJsonObject());
        if (json.isJsonObject() && json.getAsJsonObject().has("$callback") && type.isInterface()) return callback(json.getAsJsonObject().getAsJsonObject("$callback"), type);
        if (type.isArray() && json.isJsonArray()) {
            JsonArray items = json.getAsJsonArray();
            Object array = Array.newInstance(type.getComponentType(), items.size());
            for (int i = 0; i < items.size(); i++) Array.set(array, i, convert(items.get(i), type.getComponentType()));
            return array;
        }
        if (value instanceof Number) {
            Number number = (Number)value;
            if (type == int.class || type == Integer.class) return number.intValue();
            if (type == long.class || type == Long.class) return number.longValue();
            if (type == float.class || type == Float.class) return number.floatValue();
            if (type == double.class || type == Double.class) return number.doubleValue();
            if (type == byte.class || type == Byte.class) return number.byteValue();
            if (type == short.class || type == Short.class) return number.shortValue();
        }
        throw new IllegalArgumentException("Cannot convert " + json + " to " + type.getName());
    }

    private NativeObject nativeObject(JsonObject json) {
        NativeObject object = new NativeObject();
        json.entrySet().forEach(e -> object.put(e.getKey(), object, e.getValue().isJsonObject() && !e.getValue().getAsJsonObject().has("$handle") ? nativeObject(e.getValue().getAsJsonObject()) : decode(e.getValue())));
        return object;
    }

    private Object callback(JsonObject callback, Class<?> type) {
        long function = Long.parseUnsignedLong(callback.get("function").getAsString());
        long user = Long.parseUnsignedLong(callback.get("user").getAsString());
        return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                if (method.getName().equals("toString")) return "Native callback";
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("equals")) return proxy == args[0];
            }
            lifetime.readLock().lock();
            NativeApiSession previous = ACTIVE.get();
            ACTIVE.set(this);
            try {
                if (closed || callbacksStopped) return method.getReturnType().isPrimitive() ? primitiveDefault(method.getReturnType()) : null;
                JsonArray parameters = new JsonArray();
                if (args != null) for (Object arg : args) parameters.add(encode(arg));
                byte[] result = NativeScriptManager.apiCallbackDispatch(function, user, JSON.toJson(parameters).getBytes(StandardCharsets.UTF_8));
                JsonObject reply = parseJson(new String(result, StandardCharsets.UTF_8)).getAsJsonObject();
                if (reply.has("error")) throw new IllegalStateException(reply.get("error").getAsString());
                return method.getReturnType() == void.class ? null : convert(reply.get("value"), method.getReturnType());
            } finally {
                if (previous == null) ACTIVE.remove(); else ACTIVE.set(previous);
                lifetime.readLock().unlock();
            }
        });
    }

    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == void.class) return null;
        if (type == long.class) return 0L;
        if (type == double.class) return 0D;
        if (type == float.class) return 0F;
        if (type == short.class) return (short)0;
        if (type == byte.class) return (byte)0;
        return 0;
    }

    private static Class<?> box(Class<?> type) {
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == boolean.class) return Boolean.class;
        if (type == byte.class) return Byte.class;
        if (type == short.class) return Short.class;
        if (type == char.class) return Character.class;
        return type;
    }

    private Object decode(JsonElement json) {
        if (json == null || json.isJsonNull()) return null;
        if (json.isJsonPrimitive()) {
            JsonPrimitive value = json.getAsJsonPrimitive();
            if (value.isBoolean()) return value.getAsBoolean();
            if (value.isString()) return value.getAsString();
            String number = value.getAsString();
            return number.contains(".") || number.contains("e") || number.contains("E") ? (Number)Double.valueOf(number) : (Number)Long.valueOf(number);
        }
        if (json.isJsonObject() && json.getAsJsonObject().has("$handle")) {
            Object value = objects.get(json.getAsJsonObject().get("$handle").getAsLong());
            if (value == null) throw new IllegalArgumentException("Expired native object handle");
            return value;
        }
        if (json.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            json.getAsJsonArray().forEach(e -> list.add(decode(e)));
            return list;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        json.getAsJsonObject().entrySet().forEach(e -> map.put(e.getKey(), decode(e.getValue())));
        return map;
    }

    private JsonElement encode(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof JsonElement) return (JsonElement)value;
        if (value instanceof Number) return new JsonPrimitive((Number)value);
        if (value instanceof Boolean) return new JsonPrimitive((Boolean)value);
        if (value instanceof String || value instanceof Character) return new JsonPrimitive(value.toString());
        JsonObject result = new JsonObject();
        synchronized (identities) {
            long id = identities.computeIfAbsent(value, k -> NEXT_HANDLE.getAndIncrement());
            /* C++ release protocol: the bridge drops every $handle it ever
             * observed exactly ONCE (each wrapper destructor fires a single
             * release). Re-encoding the SAME Java object returns the same
             * handle without a matching C++ release, so the previous
             * references.merge(id, 1, Integer::sum) grew the count without
             * bound — the release decremented an N back to N-1 and the object
             * stayed pinned in objects/identities forever. First-registration
             * counting: the count is set to 1 only when the handle is new,
             * and objects gains its entry on that same first registration. */
            if (references.putIfAbsent(id, 1) == null) {
                objects.put(id, value);
            }
            result.addProperty("$handle", Long.toString(id));
        }
        if (value instanceof Enum<?>) {
            result.addProperty("$enum", ((Enum<?>)value).getDeclaringClass().getName());
            result.addProperty("name", ((Enum<?>)value).name());
        }
        result.addProperty("$type", value.getClass().getName());
        return result;
    }

    private void release(long id) {
        synchronized (identities) {
            Integer count = references.get(id);
            if (count == null) return;
            if (count > 1) references.put(id, count - 1);
            else { references.remove(id); Object value = objects.remove(id); if (value != null) identities.remove(value); }
        }
    }

    /** Stop callbacks and wait for active native calls before destroying C++ state. */
    public static void quiesce(String key) {
        NativeApiSession session = SESSIONS.get(key);
        if (session == null) return;
        session.callbacksStopped = true;
        session.tasks.forEach(task -> task.cancel(true));
        session.lifetime.writeLock().lock();
        session.lifetime.writeLock().unlock();
    }

    public static void quiesceAll() { new ArrayList<>(SESSIONS.keySet()).forEach(NativeApiSession::quiesce); }

    public static void dispose(String key) {
        quiesce(key);
        NativeApiSession session = SESSIONS.get(key);
        if (session == null) return;
        session.lifetime.writeLock().lock();
        try {
            session.closed = true;
            synchronized (session.owned) {
                for (Object object : session.owned) {
                    try { object.getClass().getMethod("close").invoke(object); }
                    catch (ReflectiveOperationException ignored) {}
                }
                session.owned.clear();
            }
            session.objects.clear(); session.identities.clear(); session.references.clear();
            SESSIONS.remove(key, session);
            SESSIONS_BY_KEY.remove(session.byteKey, session);
        } finally { session.lifetime.writeLock().unlock(); }
    }

    public static void reset() { new ArrayList<>(SESSIONS.keySet()).forEach(NativeApiSession::dispose); }

    public static final class Background {
        private final NativeApiSession session;
        private Background(NativeApiSession session) { this.session = session; }
        public void submit(Runnable task) {
            if (session.callbacksStopped || session.closed) throw new IllegalStateException("native API session is stopping");
            session.tasks.removeIf(Future::isDone);
            session.tasks.add(BACKGROUND.submit(task));
        }
    }

    public static final class NativeTiming {
        private double previous;
        private double elapsed;
        private double delta;
        private void step() { elapsed = com.lx862.mtrscripting.core.util.TimingJS.globalElapsed(); delta = elapsed - previous; previous = elapsed; }
        public double elapsed() { return elapsed; }
        public double delta() { return delta; }
        public long currentTimeMillis() { return System.currentTimeMillis(); }
        public long nanoTime() { return System.nanoTime(); }
    }

    /* ------------------------------------------------------------------ */
    /* Byte-keyed session lookup + allocation-light JSON I/O (review E)    */
    /* ------------------------------------------------------------------ */

    /** Immutable byte-content key; a separate mutable probe is reused for
     *  lookups so no String/ByteKey object is allocated per invoke_api. */
    static final class ByteKey {
        byte[] bytes;
        int length;
        int hash;

        ByteKey() { this.bytes = new byte[0]; }

        private ByteKey(byte[] bytes, int length) {
            this.bytes = bytes;
            this.length = length;
            this.hash = computeHash(bytes, 0, length);
        }

        static ByteKey of(String text) {
            final byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            return new ByteKey(bytes, bytes.length);
        }

        ByteKey set(byte[] source, int offset, int length) {
            if (this.bytes.length < length) this.bytes = new byte[Math.max(length, 64)];
            System.arraycopy(source, offset, this.bytes, 0, length);
            this.length = length;
            this.hash = computeHash(this.bytes, 0, length);
            return this;
        }

        private static int computeHash(byte[] data, int offset, int length) {
            int h = 0x811C9DC5;
            for (int i = 0; i < length; i++) h = (h ^ (data[offset + i] & 0xFF)) * 0x01000193;
            return h;
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof ByteKey key) || key.length != length || key.hash != hash) return false;
            for (int i = 0; i < length; i++) if (bytes[i] != key.bytes[i]) return false;
            return true;
        }
    }

    /** Growable UTF-8 JSON output buffer; reused per thread. */
    static final class JsonOutput {
        private byte[] buf;
        private int count;

        JsonOutput(int capacity) { buf = new byte[Math.max(64, capacity)]; }

        void reset() { count = 0; }
        byte[] buffer() { return buf; }
        int length() { return count; }

        private void ensure(int extra) {
            if (count + extra <= buf.length) return;
            int capacity = buf.length;
            while (capacity < count + extra) capacity = Math.max(capacity * 2, count + extra + 64);
            buf = Arrays.copyOf(buf, capacity);
        }

        void writeByte(int b) {
            ensure(1);
            buf[count++] = (byte) b;
        }

        void writeAscii(String s) {
            final int n = s.length();
            ensure(n);
            for (int i = 0; i < n; i++) buf[count++] = (byte) s.charAt(i);
        }

        void beginObjectValue() { writeAscii("{\"value\":"); }
        void endObjectValue() { writeByte('}'); }
        void beginError(String message) {
            writeAscii("{\"error\":");
            writeString(message);
            writeByte('}');
        }

        void writeString(String s) {
            writeByte('"');
            for (int i = 0, n = s.length(); i < n; i++) {
                final char c = s.charAt(i);
                switch (c) {
                    case '"': writeAscii("\\\""); break;
                    case '\\': writeAscii("\\\\"); break;
                    case '\b': writeAscii("\\b"); break;
                    case '\f': writeAscii("\\f"); break;
                    case '\n': writeAscii("\\n"); break;
                    case '\r': writeAscii("\\r"); break;
                    case '\t': writeAscii("\\t"); break;
                    default:
                        if (c < 0x20) {
                            writeAscii("\\u00");
                            buf[count++] = HEX[(c >> 4) & 0xF];
                            buf[count++] = HEX[c & 0xF];
                        } else if (c < 0x80) {
                            ensure(1);
                            buf[count++] = (byte) c;
                        } else if (c < 0x800) {
                            ensure(2);
                            buf[count++] = (byte) (0xC0 | (c >> 6));
                            buf[count++] = (byte) (0x80 | (c & 0x3F));
                        } else if (Character.isHighSurrogate(c) && i + 1 < n
                                && Character.isLowSurrogate(s.charAt(i + 1))) {
                            final int cp = Character.toCodePoint(c, s.charAt(++i));
                            ensure(4);
                            buf[count++] = (byte) (0xF0 | (cp >> 18));
                            buf[count++] = (byte) (0x80 | ((cp >> 12) & 0x3F));
                            buf[count++] = (byte) (0x80 | ((cp >> 6) & 0x3F));
                            buf[count++] = (byte) (0x80 | (cp & 0x3F));
                        } else {
                            ensure(3);
                            buf[count++] = (byte) (0xE0 | (c >> 12));
                            buf[count++] = (byte) (0x80 | ((c >> 6) & 0x3F));
                            buf[count++] = (byte) (0x80 | (c & 0x3F));
                        }
                }
            }
            writeByte('"');
        }

        private static final byte[] HEX = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

        void writeJson(JsonElement element) {
            if (element == null || element.isJsonNull()) { writeAscii("null"); return; }
            if (element.isJsonPrimitive()) {
                final JsonPrimitive primitive = element.getAsJsonPrimitive();
                if (primitive.isBoolean()) writeAscii(primitive.getAsBoolean() ? "true" : "false");
                else if (primitive.isNumber()) writeAscii(primitive.getAsNumber().toString());
                else writeString(primitive.getAsString());
                return;
            }
            if (element.isJsonArray()) {
                writeByte('[');
                boolean first = true;
                for (JsonElement child : element.getAsJsonArray()) {
                    if (!first) writeByte(',');
                    first = false;
                    writeJson(child);
                }
                writeByte(']');
                return;
            }
            writeByte('{');
            boolean first = true;
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                if (!first) writeByte(',');
                first = false;
                writeString(entry.getKey());
                writeByte(':');
                writeJson(entry.getValue());
            }
            writeByte('}');
        }
    }

    /** UTF-8 byte[] -> char Reader without materialising an intermediate String. */
    static final class Utf8Reader extends Reader {
        private byte[] data;
        private int end;
        private int pos;
        private int pending = -1;

        Utf8Reader reset(byte[] data, int offset, int length) {
            this.data = data;
            this.pos = offset;
            this.end = Math.min(data.length, offset + Math.max(0, length));
            this.pending = -1;
            return this;
        }

        @Override
        public void close() { }

        @Override
        public int read(char[] target, int offset, int length) {
            if (length == 0) return 0;
            int written = 0;
            if (pending >= 0) {
                target[offset + written++] = (char) pending;
                pending = -1;
            }
            while (written < length && pos < end) {
                final int b0 = data[pos++] & 0xFF;
                int cp;
                if (b0 < 0x80) {
                    cp = b0;
                } else if ((b0 & 0xE0) == 0xC0 && pos < end) {
                    cp = ((b0 & 0x1F) << 6) | (data[pos++] & 0x3F);
                } else if ((b0 & 0xF0) == 0xE0 && pos + 1 < end) {
                    cp = ((b0 & 0x0F) << 12) | ((data[pos++] & 0x3F) << 6) | (data[pos++] & 0x3F);
                } else if ((b0 & 0xF8) == 0xF0 && pos + 2 < end) {
                    cp = ((b0 & 0x07) << 18) | ((data[pos++] & 0x3F) << 12)
                            | ((data[pos++] & 0x3F) << 6) | (data[pos++] & 0x3F);
                    if (cp >= 0x10000) {
                        cp -= 0x10000;
                        target[offset + written++] = (char) (0xD800 + (cp >>> 10));
                        if (written >= length) {
                            pending = 0xDC00 + (cp & 0x3FF);
                            break;
                        }
                        cp = 0xDC00 + (cp & 0x3FF);
                    }
                } else {
                    cp = 0xFFFD;
                }
                target[offset + written++] = (char) cp;
            }
            return written == 0 && pos >= end ? -1 : written;
        }
    }
}
