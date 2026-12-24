package com.lx862.jcm.mod.scripting.psd;

import com.lx862.jcm.mod.scripting.psd.PSDWrapper.PSDRouteWrapper;
import com.lx862.jcm.mod.scripting.psd.PSDWrapper.PSDStopWrapper;
import org.mtr.core.data.Route;
import org.mtr.core.data.SimplifiedRoute;
import org.mtr.core.data.SimplifiedRoutePlatform;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Memo for the per-route stop graphs of {@code psd.routes().get(i).stops()} —
 * the same steady-state problem the vehicle wrapper solved with its
 * LIMITED_CACHE: building one route's stop list walks the client's station
 * interchange maps and exit lists for every stop, and the PSD render path
 * (JS wrapper + native snapshot) asks for the SAME routes every frame.
 *
 * <p>Entries are keyed by route id, validated against a cheap signature
 * (platform count + first/last station names, so route edits invalidate) and
 * expire after {@value #TTL_NANOS} ns — route data is client-side static, so
 * the TTL only exists to eventually drop stale entries of deleted routes.
 * The cache is bounded and cleared when the world changes (see
 * {@link #reset()}).</p>
 */
public final class PSDRouteStopCache {

    private static final long TTL_NANOS = 1_000_000_000L;
    private static final int MAX_ENTRIES = 256;

    /* ConcurrentHashMap: JS executors + native render thread both read/write. */
    private static final Map<Long, Entry> CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private PSDRouteStopCache() {
    }

    private static final class Entry {
        final long signature;
        final long builtAtNanos;
        final List<PSDStopWrapper> stops;

        Entry(long signature, long builtAtNanos, List<PSDStopWrapper> stops) {
            this.signature = signature;
            this.builtAtNanos = builtAtNanos;
            this.stops = stops;
        }
    }

    public static void reset() {
        CACHE.clear();
    }

    /** The route's stops, memoized per route id. {@code simplified == null}
     *  is the dataFetchMode SKIP case — no stop data, nothing to cache. */
    static List<PSDStopWrapper> stopsOf(Route route, SimplifiedRoute simplified) {
        if (simplified == null) return new ArrayList<>();
        final ObjectArrayList<SimplifiedRoutePlatform> platforms = simplified.getPlatforms();
        final long signature = signatureOf(platforms);
        final long now = System.nanoTime();

        final Entry entry = CACHE.get(route.getId());
        if (entry != null && entry.signature == signature && now - entry.builtAtNanos < TTL_NANOS) {
            /* Shallow copy: scripts may sort/mutate the returned list without
               poisoning the shared memo (review-6 R2). */
            return new ArrayList<>(entry.stops);
        }

        final String terminusDestination = platforms.isEmpty() ? "" : platforms.get(platforms.size() - 1).getDestination();
        final List<PSDStopWrapper> stops = new ArrayList<>(platforms.size());
        for (SimplifiedRoutePlatform routePlatform : platforms) {
            stops.add(new PSDWrapper.PSDStopWrapper(route, routePlatform, terminusDestination));
        }

        final List<PSDStopWrapper> cachedStops = java.util.Collections.unmodifiableList(new ArrayList<>(stops));
        final Entry newEntry = new Entry(signature, now, cachedStops);
        if (CACHE.size() >= MAX_ENTRIES) {
            // Cheap pressure valve: drop the lot rather than the LRU bookkeeping —
            // the next frame rebuilds at most MAX_ENTRIES lists.
            CACHE.clear();
        }
        CACHE.put(route.getId(), newEntry);
        return new ArrayList<>(cachedStops);
    }

    private static long signatureOf(ObjectArrayList<SimplifiedRoutePlatform> platforms) {
        if (platforms.isEmpty()) return 0;
        /* Full-content 64-bit FNV over every platform (station + platform id,
           station name + destination) so intermediate stop edits invalidate
           the memo (review-6 R2: first/last/count was too weak). */
        long hash = 0xcbf29ce484222325L ^ platforms.size();
        for (int i = 0; i < platforms.size(); i++) {
            final SimplifiedRoutePlatform platform = platforms.get(i);
            hash = (hash ^ platform.getStationId()) * 0x100000001b3L;
            hash = (hash ^ platform.getPlatformId()) * 0x100000001b3L;
            final String stationName = platform.getStationName();
            final String destination = platform.getDestination();
            hash = (hash ^ (stationName == null ? 0 : stationName.hashCode())) * 0x100000001b3L;
            hash = (hash ^ (destination == null ? 0 : destination.hashCode())) * 0x100000001b3L;
        }
        return hash;
    }
}
