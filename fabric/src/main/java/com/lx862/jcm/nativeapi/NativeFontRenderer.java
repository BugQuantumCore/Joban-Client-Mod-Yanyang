package com.lx862.jcm.nativeapi;

import com.lx862.jcm.mod.util.JCMLogger;
import com.lx862.mtrscripting.core.util.ScriptResourceUtil;
import net.minecraft.resources.ResourceLocation;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Resource-pack fonts for native canvases, with the same baseline and metrics
 * as JavaScript Graphics2D.
 *
 * <p><b>Content-addressed display cache (review B/C):</b> metrics and glyph
 * masks are looked up by the final displayed content — font resource bytes,
 * rendered text bytes, size, scale, compression and sub-pixel phase — never by
 * the calling script, call statement or call site. Any two call points whose
 * rendered text is identical share the same cached coverage mask, even when
 * they come from different scripts/modules; the same script drawing different
 * text produces a different key and is never merged. Lookup hashes the UTF-8
 * bytes directly (no String / key String per call) and cached masks store only
 * one coverage byte per pixel in direct memory instead of a 32-bit
 * BufferedImage/int[] on the Java heap (review C).
 */
final class NativeFontRenderer {
    private static final long MASK_BUDGET = 32L * 1024 * 1024;
    private static final AffineTransform IDENTITY = new AffineTransform();
    private static final ThreadLocal<int[]> BOUNDS = ThreadLocal.withInitial(() -> new int[4]);

    private final Map<String, Font> baseFonts = new HashMap<>();
    private final Map<String, Font> fonts = new HashMap<>();
    /** Hash bucket -> metrics entry chain (insertion/access order for reset cap). */
    private final LinkedHashMap<Long, MetricsEntry> metricBuckets = new LinkedHashMap<>(64, 0.75f, true);
    private int metricCount;
    /** Hash bucket -> mask entry chain, access-ordered for LRU eviction. */
    private final LinkedHashMap<Long, Mask> maskBuckets = new LinkedHashMap<>(64, 0.75f, true);
    private long maskBytes;

    /** Scratch 1x1 Graphics2D for metrics probes; never retained per call. */
    private BufferedImage probeImage;
    private Graphics2D probeGraphics;

    private static final class MetricsEntry {
        final byte[] font;
        final byte[] text;
        final double size, sx, sy;
        final double[] result;
        MetricsEntry next;
        MetricsEntry(byte[] font, byte[] text, double size, double sx, double sy, double[] result) {
            this.font = font; this.text = text; this.size = size; this.sx = sx; this.sy = sy; this.result = result;
        }
    }

    private static final class Mask {
        final int x, y, width, height;
        /** Direct-memory alpha coverage, one byte per pixel (width*height). */
        final ByteBuffer alpha;
        final byte[] font;
        final byte[] text;
        final double size, sx, sy, textSx, phaseX, phaseY;
        Mask next;
        Mask(int x, int y, int width, int height, ByteBuffer alpha,
             byte[] font, byte[] text, double size, double sx, double sy,
             double textSx, double phaseX, double phaseY) {
            this.x = x; this.y = y; this.width = width; this.height = height;
            this.alpha = alpha;
            this.font = font; this.text = text;
            this.size = size; this.sx = sx; this.sy = sy;
            this.textSx = textSx; this.phaseX = phaseX; this.phaseY = phaseY;
        }
        long bytes() { return (long) width * height; }
    }

    private static long mixByte(long hash, int value) {
        return (hash ^ (value & 0xFF)) * 1099511628211L;
    }

    private static long mixBytes(long hash, byte[] data, int length) {
        for (int i = 0; i < length; i++) hash = mixByte(hash, data[i]);
        return hash;
    }

    private static long mixDouble(long hash, double value) {
        final long bits = Double.doubleToLongBits(value);
        hash ^= bits;
        return hash * 1099511628211L;
    }

    private static long mixLong(long hash, long value) {
        hash ^= value;
        return hash * 1099511628211L;
    }

    private static boolean sameBytes(byte[] a, byte[] b, int bLength) {
        return a.length == bLength && Arrays.equals(a, 0, bLength, b, 0, bLength);
    }

    private Graphics2D probeGraphics() {
        if (probeGraphics == null) {
            probeImage = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            probeGraphics = probeImage.createGraphics();
        }
        return probeGraphics;
    }

    private void releaseProbe() {
        if (probeGraphics != null) {
            probeGraphics.dispose();
            probeGraphics = null;
        }
        probeImage = null;
    }

    private Font font(String path, double size) {
        Font base = baseFonts.get(path);
        if (base == null) {
            base = ScriptResourceUtil.readFont(ResourceLocation.parse(path));
            if (base == null) {
                JCMLogger.warn("Native font {} is unavailable; using bundled Noto Sans.", path);
                base = ScriptResourceUtil.getSystemFont("Noto Sans");
            }
            if (base == null) return null;
            if (baseFonts.size() >= 64) baseFonts.clear();
            baseFonts.put(path, base);
        }
        final String key = path + '/' + size;
        Font derived = fonts.get(key);
        if (derived == null) {
            derived = base.deriveFont(Font.PLAIN, (float) size);
            if (fonts.size() >= 256) fonts.clear();
            fonts.put(key, derived);
        }
        return derived;
    }

    private static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
    }

    double[] measure(byte[] resource, byte[] utf8, double size, double sx, double sy) {
        return measure(resource, resource == null ? 0 : resource.length,
                utf8, utf8 == null ? 0 : utf8.length, size, sx, sy);
    }

    synchronized double[] measure(byte[] resource, int resourceLength, byte[] utf8, int utf8Length,
                                  double size, double sx, double sy) {
        if (resource == null || utf8 == null || resourceLength <= 0 || utf8Length < 0 || !valid(size, sx, sy)) return null;
        long hash = 0xcbf29ce484222325L;
        hash = mixBytes(hash, resource, resourceLength);
        hash = mixByte(hash, '/');
        hash = mixBytes(hash, utf8, utf8Length);
        hash = mixDouble(hash, size);
        hash = mixDouble(hash, sx);
        hash = mixDouble(hash, sy);
        final Long bucketKey = hash;
        MetricsEntry head = metricBuckets.get(bucketKey);
        for (MetricsEntry e = head; e != null; e = e.next) {
            if (e.size == size && e.sx == sx && e.sy == sy
                    && sameBytes(e.font, resource, resourceLength)
                    && sameBytes(e.text, utf8, utf8Length)) {
                return e.result;
            }
        }
        final String path = new String(resource, 0, resourceLength, StandardCharsets.UTF_8);
        final String text = new String(utf8, 0, utf8Length, StandardCharsets.UTF_8);
        final Font font = font(path, size);
        if (font == null) return null;
        final double[] result;
        final Graphics2D g = probeGraphics();
        try {
            g.setTransform(IDENTITY);
            hints(g);
            g.scale(sx, sy);
            final FontMetrics fm = g.getFontMetrics(font);
            result = new double[]{fm.stringWidth(text), fm.getAscent(), fm.getDescent(), fm.getHeight()};
        } finally {
            g.setTransform(IDENTITY);
        }
        final MetricsEntry entry = new MetricsEntry(
                Arrays.copyOf(resource, resourceLength), Arrays.copyOf(utf8, utf8Length),
                size, sx, sy, result);
        entry.next = head;
        metricBuckets.put(bucketKey, entry);
        if (++metricCount > 4096) {
            final Long oldest = metricBuckets.isEmpty() ? null : metricBuckets.keySet().iterator().next();
            if (oldest != null) {
                MetricsEntry evicted = metricBuckets.remove(oldest);
                while (evicted != null) { metricCount--; evicted = evicted.next; }
            }
        }
        return result;
    }

    int[] draw(byte[] resource, byte[] utf8, double size, double x, double baseline,
               double sx, double sy, double compression, int color,
               int clipX0, int clipY0, int clipX1, int clipY1,
               ByteBuffer target, int width, int height) {
        return draw(resource, resource == null ? 0 : resource.length,
                utf8, utf8 == null ? 0 : utf8.length, size, x, baseline, sx, sy,
                compression, color, clipX0, clipY0, clipX1, clipY1, target, width, height);
    }

    synchronized int[] draw(byte[] resource, int resourceLength, byte[] utf8, int utf8Length,
                            double size, double x, double baseline,
                            double sx, double sy, double compression, int color,
                            int clipX0, int clipY0, int clipX1, int clipY1,
                            ByteBuffer target, int width, int height) {
        final int[] boundsOut = BOUNDS.get();
        boundsOut[0] = boundsOut[1] = boundsOut[2] = boundsOut[3] = 0;
        if (resource == null || utf8 == null || resourceLength <= 0 || utf8Length < 0
                || target == null || !valid(size, sx, sy)
                || !Double.isFinite(x) || !Double.isFinite(baseline)
                || !Double.isFinite(compression) || compression <= 0 || width <= 0 || height <= 0
                || (long) width * height * 4 > target.capacity()) return null;
        if (utf8Length == 0 || (color >>> 24) == 0) return boundsOut;
        final double dx = x * sx, dy = baseline * sy, textSx = sx * compression;
        final int ix = (int) Math.floor(dx), iy = (int) Math.floor(dy);
        final double phaseX = dx - ix, phaseY = dy - iy;

        /* Content key = the final displayed text appearance; independent of
           the script / call site that requested it. */
        long hash = 0xcbf29ce484222325L;
        hash = mixBytes(hash, resource, resourceLength);
        hash = mixByte(hash, '/');
        hash = mixBytes(hash, utf8, utf8Length);
        hash = mixDouble(hash, size);
        hash = mixDouble(hash, textSx);
        hash = mixDouble(hash, sy);
        hash = mixDouble(hash, phaseX);
        hash = mixDouble(hash, phaseY);
        final Long bucketKey = hash;
        Mask head = maskBuckets.get(bucketKey);
        Mask mask = null;
        for (Mask e = head; e != null; e = e.next) {
            if (e.size == size && e.textSx == textSx && e.sy == sy
                    && e.phaseX == phaseX && e.phaseY == phaseY
                    && sameBytes(e.font, resource, resourceLength)
                    && sameBytes(e.text, utf8, utf8Length)) {
                mask = e;
                break;
            }
        }
        if (mask == null) {
            final String path = new String(resource, 0, resourceLength, StandardCharsets.UTF_8);
            final String text = new String(utf8, 0, utf8Length, StandardCharsets.UTF_8);
            final Font font = font(path, size);
            if (font == null) return null;
            final AffineTransform transform = new AffineTransform(textSx, 0, 0, sy, phaseX, phaseY);
            final Graphics2D probe = probeGraphics();
            final java.awt.Rectangle bounds;
            try {
                probe.setTransform(IDENTITY);
                hints(probe);
                probe.setTransform(transform);
                final TextLayout layout = new TextLayout(text, font, probe.getFontRenderContext());
                bounds = transform.createTransformedShape(layout.getBounds()).getBounds();
                bounds.grow(3, 3);
            } finally {
                probe.setTransform(IDENTITY);
            }
            final long count = (long) bounds.width * bounds.height;
            if (bounds.width <= 0 || bounds.height <= 0 || count > MASK_BUDGET) return null;
            final BufferedImage image = new BufferedImage(bounds.width, bounds.height, BufferedImage.TYPE_INT_ARGB);
            final Graphics2D g = image.createGraphics();
            try {
                hints(g);
                g.translate(-bounds.x, -bounds.y);
                g.transform(transform);
                g.setFont(font);
                g.setColor(Color.WHITE);
                g.drawString(text, 0f, 0f);
            } finally {
                g.dispose();
            }
            final int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            final ByteBuffer alpha = ByteBuffer.allocateDirect(pixels.length);
            for (int i = 0; i < pixels.length; i++) alpha.put(i, (byte) (pixels[i] >>> 24));
            mask = new Mask(bounds.x, bounds.y, bounds.width, bounds.height, alpha,
                    Arrays.copyOf(resource, resourceLength), Arrays.copyOf(utf8, utf8Length),
                    size, sx, sy, textSx, phaseX, phaseY);
            mask.next = head;
            maskBuckets.put(bucketKey, mask);
            maskBytes += mask.bytes();
            /* LRU eviction by bucket; each bucket is one distinct appearance. */
            while (maskBytes > MASK_BUDGET && !maskBuckets.isEmpty()) {
                final Long oldestKey = maskBuckets.keySet().iterator().next();
                Mask evicted = maskBuckets.remove(oldestKey);
                while (evicted != null) {
                    maskBytes -= evicted.bytes();
                    evicted = evicted.next;
                }
            }
        }
        final int originX = ix + mask.x, originY = iy + mask.y;
        final int x0 = Math.max(Math.max(0, clipX0), originX);
        final int y0 = Math.max(Math.max(0, clipY0), originY);
        final int x1 = Math.min(Math.min(width, clipX1), originX + mask.width);
        final int y1 = Math.min(Math.min(height, clipY1), originY + mask.height);
        if (x1 <= x0 || y1 <= y0) return boundsOut;
        target.order(ByteOrder.nativeOrder());
        final ByteBuffer alpha = mask.alpha;
        final int alphaStride = mask.width;
        for (int py = y0; py < y1; py++) {
            final int rowBase = (py - originY) * alphaStride - originX;
            for (int px = x0; px < x1; px++) {
                final int coverage = alpha.get(rowBase + px) & 0xFF;
                final int alphaValue = (coverage * (color >>> 24) + 127) / 255;
                if (alphaValue == 0) continue;
                final int offset = (py * width + px) * 4;
                final int dst = target.getInt(offset);
                final int remaining = ((dst >>> 24) * (255 - alphaValue) + 127) / 255;
                final int outAlpha = alphaValue + remaining;
                final int r = blend(color >>> 16 & 255, dst >>> 16 & 255, alphaValue, remaining, outAlpha);
                final int g = blend(color >>> 8 & 255, dst >>> 8 & 255, alphaValue, remaining, outAlpha);
                final int b = blend(color & 255, dst & 255, alphaValue, remaining, outAlpha);
                target.putInt(offset, outAlpha << 24 | r << 16 | g << 8 | b);
            }
        }
        boundsOut[0] = x0; boundsOut[1] = y0; boundsOut[2] = x1; boundsOut[3] = y1;
        return boundsOut;
    }

    private static int blend(int src, int dst, int alpha, int remaining, int outAlpha) {
        return (src * alpha + dst * remaining + outAlpha / 2) / outAlpha;
    }

    private static boolean valid(double size, double sx, double sy) {
        return Double.isFinite(size) && size > 0 && Double.isFinite(sx) && sx > 0
                && Double.isFinite(sy) && sy > 0;
    }

    synchronized void reset() {
        baseFonts.clear();
        fonts.clear();
        metricBuckets.clear();
        metricCount = 0;
        maskBuckets.clear();
        maskBytes = 0;
        releaseProbe();
    }
}
