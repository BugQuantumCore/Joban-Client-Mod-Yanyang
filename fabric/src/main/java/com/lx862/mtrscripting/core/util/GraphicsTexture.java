package com.lx862.mtrscripting.core.util;

import com.lx862.jcm.mapping.LoaderImplClient;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.mod.MTRScriptingMod;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
import org.mtr.mapping.holder.*;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.Closeable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@SuppressWarnings("unused")
public class GraphicsTexture implements Closeable {
    private final NativeImageBackedTexture dynamicTexture;
    public final Identifier identifier;

    /** Null for native-only canvases (C++ scripts read/write the NativeImage
     *  directly; no per-texture Java heap BufferedImage/Graphics2D). */
    public final BufferedImage bufferedImage;
    public final Graphics2D graphics;

    public final int width, height;

    /* Native-canvas recycling pool (review-6 E main sync): released native
       canvases keep their GL texture + direct NativeImage for same-size reuse
       by another instance, removing the per-instance ~157 MiB heap/allocation
       burst. Bounded by byte budget and per-size queue length. */
    private static final Map<Long, ArrayDeque<GraphicsTexture>> NATIVE_POOL = new ConcurrentHashMap<>();
    private static final AtomicLong NATIVE_POOL_BYTES = new AtomicLong();
    private static final long NATIVE_POOL_BUDGET = 192L << 20;
    private static final byte[] ZERO_CHUNK = new byte[65536];
    private final boolean nativeCanvas;
    private boolean pooled;
    private volatile boolean closed;

    private static long poolKey(int width, int height) {
        return ((long) width << 32) ^ (height & 0xFFFFFFFFL);
    }

    private static long textureBytes(int width, int height) {
        return (long) width * (long) height * 4L;
    }

    public static GraphicsTexture acquireNative(int width, int height) {
        final ArrayDeque<GraphicsTexture> queue = NATIVE_POOL.get(poolKey(width, height));
        if (queue != null) {
            final GraphicsTexture reused;
            synchronized (queue) {
                reused = queue.pollFirst();
            }
            if (reused != null) {
                NATIVE_POOL_BYTES.addAndGet(-textureBytes(reused.width, reused.height));
                reused.pooled = false;
                reused.closed = false;
                reused.clearNativeImage();
                /* Clear the recycled GL texture too: CPU NativeImage is zeroed
                   and incremental upload trusts GL == CPU (review-6 E1). */
                reused.queueNativeUpload(0, 0, reused.width, reused.height);
                return reused;
            }
        }
        return new GraphicsTexture(width, height, true);
    }

    public static void resetNativePool() {
        NATIVE_POOL_BYTES.set(0);
        for (ArrayDeque<GraphicsTexture> queue : NATIVE_POOL.values()) {
            if (queue == null) continue;
            synchronized (queue) {
                GraphicsTexture texture;
                while ((texture = queue.pollFirst()) != null) texture.releaseResourceOnly();
            }
        }
        NATIVE_POOL.clear();
    }

    public GraphicsTexture(int width, int height) {
        this(width, height, false);
    }

    private GraphicsTexture(int width, int height, boolean nativeCanvas) {
        this.width = width;
        this.height = height;
        this.nativeCanvas = nativeCanvas;
        this.dynamicTexture = new NativeImageBackedTexture(new NativeImage(width, height, false));
        this.identifier = MTRScriptingMod.id("dynamic/graphics/" + UUID.randomUUID());

        MinecraftClient.getInstance().execute(() -> {
            // Use GL Swizzle to remap color. MC's NativeImage is BGRA
            int prevTextureBinding = GL33.glGetInteger(GL33.GL_TEXTURE_BINDING_2D);
            this.dynamicTexture.bindTexture();
            GL33.glTexParameteriv(GL33.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA,
                    new int[] { GL33.GL_BLUE, GL33.GL_GREEN, GL33.GL_RED, GL33.GL_ALPHA });
            GlStateManager._bindTexture(prevTextureBinding);

            // Register the texture to MC!
            MinecraftClient.getInstance().getTextureManager().registerTexture(identifier, new AbstractTexture(this.dynamicTexture.data));
        });
        if (nativeCanvas) {
            bufferedImage = null;
            graphics = null;
        } else {
            bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            graphics = bufferedImage.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        }
    }

    public GraphicsTexture fullAA() {
        if (graphics != null) {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
        return this;
    }

    public GraphicsTexture noAA() {
        if (graphics != null) {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
        }
        return this;
    }

    @ApiInternal
    public static BufferedImage createArgbBufferedImage(BufferedImage src) {
        BufferedImage newImage = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = newImage.createGraphics();
        graphics.drawImage(src, 0, 0, null);
        graphics.dispose();
        return newImage;
    }

    /**
     * Upload the full image
     */
    public void upload() {
        if (bufferedImage == null) {
            queueNativeUpload(0, 0, width, height);
            return;
        }
        copyBuffer(this.bufferedImage, this.dynamicTexture, 0, 0, 0, 0, this.width, this.height, this.width, this.height, this.width, this.height);
        RenderSystem.recordRenderCall(dynamicTexture::upload);
    }

    public void upload(int x, int y, int width, int height) {
        upload(x, y, x, y, width, height);
    }

    public void upload(int dstOffsetX, int dstOffsetY, int srcOffsetX, int srcOffsetY, int uploadWidth, int uploadHeight) {
        upload(this.bufferedImage, dstOffsetX, dstOffsetY, srcOffsetX, srcOffsetY, uploadWidth, uploadHeight);
    }

    public void upload(BufferedImage sourceImage, int dstOffsetX, int dstOffsetY, int srcOffsetX, int srcOffsetY, int uploadWidth, int uploadHeight) {
        if (sourceImage == null || bufferedImage == null) return;
        int srcImgWidth = sourceImage.getWidth();
        int srcImgHeight = sourceImage.getHeight();
        if(dstOffsetX + uploadWidth > this.width) {
            throw new IllegalArgumentException("Destination offsetX + width should not be larger than the destination image size! Have you subtracted width from offset?" +
                    "\nGraphicsTexture width: " + this.width +
                    "\ndstOffsetX: " + dstOffsetX +
                    "\nuploadWidth: " + uploadWidth
            );
        }
        if(dstOffsetY + uploadHeight > this.height) {
            throw new IllegalArgumentException("Destination offsetY + height should not be larger than the destination image size! Have you subtracted height from offset?" +
                    "\nGraphicsTexture height: " + this.height +
                    "\ndstOffsetY: " + dstOffsetY +
                    "\nuploadHeight: " + uploadHeight
            );
        }
        if (srcOffsetX + uploadWidth > srcImgWidth) {
            throw new IllegalArgumentException("Source offsetX + width should not be larger than the source image width!" +
                    "\nSource Image width: " + srcImgWidth +
                    "\nsrcOffsetX: " + srcOffsetX +
                    "\nuploadWidth: " + uploadWidth
            );
        }
        if (srcOffsetY + uploadHeight > srcImgHeight) {
            throw new IllegalArgumentException("Source offsetY + height should not be larger than the source image height!" +
                    "\nSource Image height: " + srcImgHeight +
                    "\nsrcOffsetY: " + srcOffsetY +
                    "\nuploadHeight: " + uploadHeight
            );
        }
        copyBuffer(sourceImage, this.dynamicTexture, dstOffsetX, dstOffsetY, srcOffsetX, srcOffsetY, uploadWidth, uploadHeight, this.width, this.height, srcImgWidth, srcImgHeight);
        RenderSystem.recordRenderCall(() -> {
            NativeImage nativeImage = dynamicTexture.getImage();
            if(nativeImage != null) {
                dynamicTexture.bindTexture();
                nativeImage.upload(0, dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY, uploadWidth, uploadHeight, false, false, false, false);
            }
        });
    }

    private static void copyBuffer(
            BufferedImage source,
            NativeImageBackedTexture destination,
            int dstX, int dstY,
            int srcX, int srcY,
            int width, int height,
            int dstImgWidth, int dstImgHeight,
            int srcImgWidth, int srcImgHeight
    ) {
        int[] sourceData = ((DataBufferInt)source.getRaster().getDataBuffer()).getData();
        NativeImage destImg = destination.getImage();
        long destImgPointer = LoaderImplClient.getNativeImagePointer(destination.getImage());
        IntBuffer buffer = MemoryUtil.memByteBuffer(destImgPointer, dstImgWidth * dstImgHeight * 4).asIntBuffer();
        int srcPixelStart = srcY * srcImgWidth + srcX;
        int dstPixelStart = dstY * dstImgWidth + dstX;
        for(int i = 0; i < height; i++) {
            buffer.position(dstPixelStart);
            buffer.put(sourceData, srcPixelStart, width);
            srcPixelStart += srcImgWidth;  // To next line
            dstPixelStart += dstImgWidth;  // To next line
        }
    }

    /**
     * Upload a rectangle from raw <b>BGRA bytes</b> (little-endian ARGB —
     * exactly how a native script stores its {@code uint32} pixels) into
     * {@link #bufferedImage} at (dstOffsetX, dstOffsetY), then push that
     * rectangle to the GL texture.
     *
     * <p>Why this exists: {@link #upload()} copies and uploads the WHOLE
     * image. A native script usually repaints only a small band (a blinking
     * progress segment, one changed glyph), so a vehicle LCD with 12 textures
     * would move ~150 MB per repaint frame instead of a few hundred KB.
     *
     * <p>The conversion is done row-at-a-time with {@link System#arraycopy}
     * plus a 4-byte lookup table rather than per pixel: a 4 Mpx rect costs a
     * few ms instead of tens of ms.
     *
     * @param source   {@code width*height*4} bytes, row-major, BGRA order
     * @param ppm      lookup table of size {@code 4 * (maxByteValue + 1)}
     */
    public void uploadRawABGR(byte[] source, int dstOffsetX, int dstOffsetY,
                              int width, int height, int[] ppm) {
        if (source == null || width <= 0 || height <= 0) return;
        if (dstOffsetX < 0 || dstOffsetY < 0
                || dstOffsetX + width > this.width
                || dstOffsetY + height > this.height) {
            throw new IllegalArgumentException("uploadRawABGR rect is outside the texture");
        }
        if (source.length < width * height * 4) {
            throw new IllegalArgumentException("uploadRawABGR source is too short");
        }
        if (nativeCanvas) {
            /* Native canvas stores raw BGRA bytes directly (same layout as a
               little-endian ARGB int): diff against direct memory and only
               upload the changed bounding rectangle. */
            final NativeImage img = dynamicTexture.getImage();
            if (img == null) return;
            final long ptr = LoaderImplClient.getNativeImagePointer(img);
            if (ptr == 0) return;
            final ByteBuffer dest = MemoryUtil.memByteBuffer(ptr, this.width * this.height * 4).order(ByteOrder.LITTLE_ENDIAN);
            final ByteBuffer src = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
            int minX = width, minY = height, maxX = -1, maxY = -1;
            for (int row = 0; row < height; row++) {
                final int sp0 = row * width * 4;
                final int dp0 = (dstOffsetY + row) * this.width * 4 + dstOffsetX * 4;
                for (int col = 0; col < width; col++) {
                    final int sp = sp0 + col * 4;
                    final int dp = dp0 + col * 4;
                    final int value = src.getInt(sp);
                    if (dest.getInt(dp) != value) {
                        dest.putInt(dp, value);
                        if (col < minX) minX = col;
                        if (col > maxX) maxX = col;
                        if (row < minY) minY = row;
                        if (row > maxY) maxY = row;
                    }
                }
            }
            if (maxX >= minX) {
                queueNativeUpload(dstOffsetX + minX, dstOffsetY + minY, maxX - minX + 1, maxY - minY + 1);
            }
            return;
        }
        if (!(bufferedImage.getRaster().getDataBuffer() instanceof DataBufferInt)) return;

        final int[] dst =
                ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        final int stride = this.width;
        final int lutB = 0, lutG = 256, lutR = 512, lutA = 768;

        /* Incremental upload (review-6 C): track the bounding box of pixels
           that actually changed; identical repaints skip the GL upload. */
        int minX = width, minY = height, maxX = -1, maxY = -1;
        int src = 0;
        for (int row = 0; row < height; row++) {
            final int base = (dstOffsetY + row) * stride + dstOffsetX;
            for (int col = 0; col < width; col++) {
                final int value = ppm[lutA + (source[src + 3] & 0xFF)]
                                | ppm[lutR + (source[src + 2] & 0xFF)]
                                | ppm[lutG + (source[src + 1] & 0xFF)]
                                | ppm[lutB + (source[src + 0] & 0xFF)];
                if (dst[base + col] != value) {
                    dst[base + col] = value;
                    if (col < minX) minX = col;
                    if (col > maxX) maxX = col;
                    if (row < minY) minY = row;
                    if (row > maxY) maxY = row;
                }
                src += 4;
            }
        }
        if (maxX < minX) return;
        final int changedX = dstOffsetX + minX, changedY = dstOffsetY + minY;
        final int changedW = maxX - minX + 1, changedH = maxY - minY + 1;

        copyBuffer(bufferedImage, this.dynamicTexture,
                changedX, changedY, changedX, changedY, changedW, changedH,
                this.width, this.height, this.width, this.height);
        RenderSystem.recordRenderCall(() -> {
            NativeImage nativeImage = this.dynamicTexture.getImage();
            if (nativeImage != null) {
                this.dynamicTexture.bindTexture();
                nativeImage.upload(0, changedX, changedY, changedX, changedY,
                        changedW, changedH, false, false, false, false);
            }
        });
    }

    /** Internal native-frame path. Consume the arena before the next bridge call;
     * only our owned image memory is used by the queued GPU upload. */
    @ApiInternal
    public void uploadRawARGB(ByteBuffer source, int byteOffset, int sourceStride,
                              int sourceX, int sourceY, int dstX, int dstY, int w, int h) {
        if (dstY < 0 || h <= 0 || (long) dstY + h > height) {
            throw new IllegalArgumentException("Native upload is outside the texture");
        }
        if (nativeCanvas) {
            if (source == null || byteOffset < 0 || sourceStride <= 0
                    || sourceX < 0 || sourceY < 0 || w <= 0
                    || (long) sourceX + w > sourceStride
                    || dstX < 0 || (long) dstX + w > width) {
                throw new IllegalArgumentException("Invalid native pixel rectangle");
            }
            final long firstPixel = (long) sourceY * sourceStride + sourceX;
            final long lastPixel = (long) (sourceY + h - 1) * sourceStride + sourceX + w;
            if (byteOffset > source.limit() || lastPixel > (source.limit() - byteOffset) / 4) {
                throw new IllegalArgumentException("Native pixel rectangle exceeds its buffer");
            }
            final NativeImage img = dynamicTexture.getImage();
            if (img == null) return;
            final long ptr = LoaderImplClient.getNativeImagePointer(img);
            if (ptr == 0) return;
            final ByteBuffer dest = MemoryUtil.memByteBuffer(ptr, this.width * this.height * 4).order(ByteOrder.LITTLE_ENDIAN);
            final ByteBuffer src = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            int srcPos = (int) (byteOffset + firstPixel * 4L);
            int dstPos = (dstY * this.width + dstX) * 4;
            final int srcStrideBytes = sourceStride * 4;
            final int dstStrideBytes = this.width * 4;
            int minX = w, minY = h, maxX = -1, maxY = -1;
            for (int row = 0; row < h; row++) {
                int sp = srcPos, dp = dstPos;
                for (int col = 0; col < w; col++, sp += 4, dp += 4) {
                    final int value = src.getInt(sp);
                    if (dest.getInt(dp) != value) {
                        dest.putInt(dp, value);
                        if (col < minX) minX = col;
                        if (col > maxX) maxX = col;
                        if (row < minY) minY = row;
                        if (row > maxY) maxY = row;
                    }
                }
                srcPos += srcStrideBytes;
                dstPos += dstStrideBytes;
            }
            if (maxX >= minX) {
                queueNativeUpload(dstX + minX, dstY + minY, maxX - minX + 1, maxY - minY + 1);
            }
            return;
        }
        final int[] pixels = ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        /* Incremental native upload: copy only changed pixels and upload the
           changed bounding rect (or nothing when the frame repaints identical
           pixels). */
        final java.nio.ByteBuffer view = source.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int row = 0; row < h; row++) {
            final int sp = (int) (byteOffset + ((long) (sourceY + row) * sourceStride + sourceX) * 4L);
            final int dp = (dstY + row) * width + dstX;
            for (int col = 0; col < w; col++) {
                final int value = view.getInt(sp + col * 4);
                if (pixels[dp + col] != value) {
                    pixels[dp + col] = value;
                    if (col < minX) minX = col;
                    if (col > maxX) maxX = col;
                    if (row < minY) minY = row;
                    if (row > maxY) maxY = row;
                }
            }
        }
        if (maxX < minX) return;
        final int changedX = dstX + minX, changedY = dstY + minY;
        final int changedW = maxX - minX + 1, changedH = maxY - minY + 1;
        copyBuffer(bufferedImage, this.dynamicTexture,
                changedX, changedY, changedX, changedY, changedW, changedH,
                this.width, this.height, this.width, this.height);
        RenderSystem.recordRenderCall(() -> {
            NativeImage nativeImage = dynamicTexture.getImage();
            if (nativeImage != null) {
                dynamicTexture.bindTexture();
                nativeImage.upload(0, changedX, changedY, changedX, changedY,
                        changedW, changedH, false, false, false, false);
            }
        });
    }

    private void clearNativeImage() {
        final NativeImage img = dynamicTexture.getImage();
        if (img == null) return;
        final long ptr = LoaderImplClient.getNativeImagePointer(img);
        if (ptr == 0) return;
        final long bytes = (long) width * height * 4L;
        if (bytes <= 0 || bytes > Integer.MAX_VALUE) return;
        final ByteBuffer buffer = MemoryUtil.memByteBuffer(ptr, (int) bytes);
        int offset = 0;
        final int length = (int) bytes;
        while (offset < length) {
            final int chunk = Math.min(ZERO_CHUNK.length, length - offset);
            buffer.position(offset);
            buffer.put(ZERO_CHUNK, 0, chunk);
            offset += chunk;
        }
    }

    private void queueNativeUpload(int x, int y, int w, int h) {
        if (closed) return;
        RenderSystem.recordRenderCall(() -> {
            if (closed) return;
            final NativeImage nativeImage = dynamicTexture.getImage();
            if (nativeImage != null) {
                dynamicTexture.bindTexture();
                nativeImage.upload(0, x, y, x, y, w, h, false, false, false, false);
            }
        });
    }

    private boolean tryPoolNative() {
        if (!nativeCanvas || pooled) return false;
        final long bytes = textureBytes(width, height);
        if (NATIVE_POOL_BYTES.addAndGet(bytes) > NATIVE_POOL_BUDGET) {
            NATIVE_POOL_BYTES.addAndGet(-bytes);
            return false;
        }
        final ArrayDeque<GraphicsTexture> queue =
                NATIVE_POOL.computeIfAbsent(poolKey(width, height), k -> new ArrayDeque<>());
        synchronized (queue) {
            if (queue.size() >= 64) {
                NATIVE_POOL_BYTES.addAndGet(-bytes);
                return false;
            }
            pooled = true;
            queue.offerFirst(this);
        }
        return true;
    }

    private void releaseResourceOnly() {
        closed = true;
        pooled = false;
        MinecraftClient.getInstance().execute(() -> {
            MinecraftClient.getInstance().getTextureManager().destroyTexture(identifier);
        });
        if (graphics != null) graphics.dispose();
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (nativeCanvas && tryPoolNative()) return;
        releaseResourceOnly();
    }
}
