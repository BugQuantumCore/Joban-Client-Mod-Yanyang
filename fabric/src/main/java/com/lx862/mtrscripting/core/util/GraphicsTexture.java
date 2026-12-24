package com.lx862.mtrscripting.core.util;

import com.lx862.jcm.mapping.LoaderImplClient;
import com.lx862.jcm.mod.util.JCMLogger;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.mod.MTRScriptingMod;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryUtil;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

@SuppressWarnings("unused")
public class GraphicsTexture implements Closeable {
    private final DynamicTexture dynamicTexture;
    /**
     * True when the GL channel swizzle could not be installed (VulkanMod owns the
     * context and raw org.lwjgl.opengl.* calls are unavailable — see the constructor),
     * so copyBuffer performs the ARGB→ABGR channel swap in software instead.
     */
    private final boolean swapChannelsInSoftware;
    /** True for native-only canvases: pixels live only in the DynamicTexture's
     *  NativeImage (direct memory); no Java-heap BufferedImage / Graphics2D is
     *  allocated. Native scripts upload raw BGRA bytes straight into NativeImage. */
    private final boolean nativeCanvas;
    /** Set when this native canvas currently sits in the recycle pool. */
    private boolean pooled;
    /** Set by {@link #close()} BEFORE the TextureManager release is posted:
     *  late uploads racing the release used to keep writing pixels (and
     *  recordRenderCall kept re-uploading) into a texture whose GL object
     *  and NativeImage were already gone — address 0 writes on the
     *  render thread. All upload paths check this and degrade silently. */
    private volatile boolean closed;
    /** One-shot latch: the first upload-after-close logs once, later ones
     *  stay silent (a disposing instance may be asked to repaint for a few
     *  more frames and that must not spam the log). */
    private final AtomicBoolean closedUploadWarned = new AtomicBoolean();
    /** Yanyang/diag: log-only counter for texture registrations. */
    private static final java.util.concurrent.atomic.AtomicInteger DIAG_TEXTURES = new java.util.concurrent.atomic.AtomicInteger();
    /** Yanyang/diag (build.130+): one-shot per texture for the first native upload sample. */
    private static final java.util.Set<String> DIAG_SAMPLES =
            java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
    public final ResourceLocation identifier;

    /** Null for native-only canvases (see {@link #nativeCanvas}); non-null for
     *  JS-facing GraphicsTextures and DisplayHelper. */
    public final BufferedImage bufferedImage;
    public final Graphics2D graphics;

    public final int width, height;

    /* ------------------------------------------------------------------ */
    /* Native-canvas recycling pool                                        */
    /* ------------------------------------------------------------------ */

    /** Released native canvases keep their GL texture / identifier and direct
     *  NativeImage alive for reuse by another instance. Reusing the allocation
     *  removes the 157 MiB re-create burst when a scripted vehicle leaves the
     *  frustum and returns, or when several vehicles share a script. Bounded
     *  so a large fleet cannot pin unbounded GPU/CPU memory. */
    private static final Map<Long, ArrayDeque<GraphicsTexture>> NATIVE_POOL = new ConcurrentHashMap<>();
    private static final AtomicLong NATIVE_POOL_BYTES = new AtomicLong();
    private static final long NATIVE_POOL_BUDGET = 192L << 20;
    private static final byte[] ZERO_CHUNK = new byte[65536];

    private static long poolKey(int width, int height) {
        return ((long) width << 32) ^ (height & 0xFFFFFFFFL);
    }

    /** Acquire a native-only canvas, reusing a recycled canvas of the same size. */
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
                reused.closedUploadWarned.set(false);
                reused.clearNativeImage();
                /* The CPU image was zeroed, but the GL texture still holds the
                 * previous instance's pixels; upload the cleared image so
                 * incremental diffing (which trusts GL == CPU) cannot leave
                 * ghost texels when the canvas is recycled (review-6 E1). */
                reused.queueRectUpload(0, 0, reused.width, reused.height);
                return reused;
            }
        }
        return new GraphicsTexture(width, height, true);
    }

    private static long textureBytes(int width, int height) {
        return (long) width * (long) height * 4L;
    }

    private static void releasePooledLater(GraphicsTexture texture) {
        texture.releaseResourceOnly();
    }

    /** Release every recycled canvas (resource reload / world unload). */
    @ApiInternal
    public static void resetNativePool() {
        NATIVE_POOL_BYTES.set(0);
        for (ArrayDeque<GraphicsTexture> queue : NATIVE_POOL.values()) {
            if (queue == null) continue;
            synchronized (queue) {
                GraphicsTexture texture;
                while ((texture = queue.pollFirst()) != null) {
                    texture.releaseResourceOnly();
                }
            }
        }
        NATIVE_POOL.clear();
    }

    private void clearNativeImage() {
        final NativeImage img = dynamicTexture.getPixels();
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

    public GraphicsTexture(int width, int height) {
        this(width, height, false);
    }

    private GraphicsTexture(int width, int height, boolean nativeCanvas) {
        this.width = width;
        this.height = height;
        this.nativeCanvas = nativeCanvas;
        this.dynamicTexture = new DynamicTexture(new NativeImage(width, height, false));
        this.identifier = MTRScriptingMod.id(String.format("dynamic/graphics/%s", UUID.randomUUID()));
        this.swapChannelsInSoftware = org.mtr.client.VulkanCompat.isVulkanModActive();
        if (RenderSystem.isOnRenderThread()) {
            registerWithMinecraft();
        } else {
            Minecraft.getInstance().execute(this::registerWithMinecraft);
        }
        if (nativeCanvas) {
            this.bufferedImage = null;
            this.graphics = null;
        } else {
            this.bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            this.graphics = bufferedImage.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        }
    }

    /** Render-thread side of the constructor: GL swizzle (non-Vulkan backends) + TextureManager registration. */
    private void registerWithMinecraft() {
        if (!swapChannelsInSoftware) {
            // Use GL Swizzle to remap color. MC's NativeImage is BGRA
            int prevTextureBinding = GL33.glGetInteger(GL33.GL_TEXTURE_BINDING_2D);
            GlStateManager._bindTexture(this.dynamicTexture.getId());
            GL33.glTexParameteriv(GL33.GL_TEXTURE_2D, GL33.GL_TEXTURE_SWIZZLE_RGBA,
                    new int[] { GL33.GL_BLUE, GL33.GL_GREEN, GL33.GL_RED, GL33.GL_ALPHA });
            GlStateManager._bindTexture(prevTextureBinding);
        }

        // Register the texture to MC!
        Minecraft.getInstance().getTextureManager().register(identifier, this.dynamicTexture);
        /* Yanyang/diag: one-shot breadcrumb proving the texture object
           reached the TextureManager. */
        if (DIAG_TEXTURES.incrementAndGet() <= 3) {
            JCMLogger.info(
                    "[JCM][diag] GraphicsTexture #{} registered: {} ({}x{}, swizzle={})",
                    DIAG_TEXTURES.get(), identifier, width, height,
                    swapChannelsInSoftware ? "software" : "gl");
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

    /** Queue (or immediately perform on the render thread) a dirty-rect upload
     *  from the Managed NativeImage into the GL texture. */
    private void queueRectUpload(int x, int y, int w, int h) {
        if (closed) return;
        if (RenderSystem.isOnRenderThread()) {
            uploadRectNow(x, y, w, h);
        } else {
            final int fx = x, fy = y, fw = w, fh = h;
            RenderSystem.recordRenderCall(() -> uploadRectNow(fx, fy, fw, fh));
        }
    }

    private void uploadRectNow(int x, int y, int w, int h) {
        if (closed) return;
        final NativeImage nativeImage = dynamicTexture.getPixels();
        if (nativeImage == null) return;
        GlStateManager._bindTexture(dynamicTexture.getId());
        #if MC_VERSION == "12104"
        nativeImage.upload(0, x, y, x, y, w, h, false);
        #else
        nativeImage.upload(0, x, y, x, y, w, h, false, false, false, false);
        #endif
    }

    /**
     * Upload the full image
     */
    public void upload() {
        if (rejectClosedUpload()) return;
        if (nativeCanvas) {
            queueRectUpload(0, 0, width, height);
            return;
        }
        copyBuffer(this.bufferedImage, this.dynamicTexture, 0, 0, 0, 0, this.width, this.height, this.width, this.height, this.width, this.height);
        if (RenderSystem.isOnRenderThread()) dynamicTexture.upload();
        else RenderSystem.recordRenderCall(dynamicTexture::upload);
    }

    public void upload(int x, int y, int width, int height) {
        upload(x, y, x, y, width, height);
    }

    public void upload(int dstOffsetX, int dstOffsetY, int srcOffsetX, int srcOffsetY, int uploadWidth, int uploadHeight) {
        if (bufferedImage == null) {
            if (nativeCanvas) queueRectUpload(dstOffsetX, dstOffsetY, uploadWidth, uploadHeight);
            return;
        }
        upload(this.bufferedImage, dstOffsetX, dstOffsetY, srcOffsetX, srcOffsetY, uploadWidth, uploadHeight);
    }

    public void upload(BufferedImage sourceImage, int dstOffsetX, int dstOffsetY, int srcOffsetX, int srcOffsetY, int uploadWidth, int uploadHeight) {
        if (rejectClosedUpload()) return;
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
        if (RenderSystem.isOnRenderThread()) {
            uploadRectNow(dstOffsetX, dstOffsetY, uploadWidth, uploadHeight);
        } else {
            RenderSystem.recordRenderCall(() -> {
                NativeImage nativeImage = dynamicTexture.getPixels();
                if(nativeImage != null) {
                    GlStateManager._bindTexture(dynamicTexture.getId());
                    #if MC_VERSION == "12104"
                    nativeImage.upload(0, dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY, uploadWidth, uploadHeight, false);
                    #else
                    nativeImage.upload(0, dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY, uploadWidth, uploadHeight, false, false, false, false);
                    #endif
                }
            });
        }
    }

    private void copyBuffer(
            BufferedImage source,
            DynamicTexture destination,
            int dstX, int dstY,
            int srcX, int srcY,
            int width, int height,
            int dstImgWidth, int dstImgHeight,
            int srcImgWidth, int srcImgHeight
    ) {
        if (closed || source == null) return;
        int[] sourceData = ((DataBufferInt)source.getRaster().getDataBuffer()).getData();
        NativeImage destImg = destination.getPixels();
        if (destImg == null) return;
        long destImgPointer = LoaderImplClient.getNativeImagePointer(destImg);
        if (destImgPointer == 0) return;
        IntBuffer buffer = MemoryUtil.memByteBuffer(destImgPointer, dstImgWidth * dstImgHeight * 4).asIntBuffer();
        int srcPixelStart = srcY * srcImgWidth + srcX;
        int dstPixelStart = dstY * dstImgWidth + dstX;
        if (swapChannelsInSoftware) {
            for (int i = 0; i < height; i++) {
                buffer.position(dstPixelStart);
                for (int c = 0; c < width; c++) {
                    final int argb = sourceData[srcPixelStart + c];
                    buffer.put((argb & 0xFF00FF00) | ((argb >>> 16) & 0x000000FF) | ((argb & 0x000000FF) << 16));
                }
                srcPixelStart += srcImgWidth;
                dstPixelStart += dstImgWidth;
            }
        } else {
            for (int i = 0; i < height; i++) {
                buffer.position(dstPixelStart);
                buffer.put(sourceData, srcPixelStart, width);
                srcPixelStart += srcImgWidth;
                dstPixelStart += dstImgWidth;
            }
        }
    }

    /**
     * Upload a rectangle from raw <b>BGRA bytes</b> (little-endian ARGB —
     * exactly how a native script stores its {@code uint32} pixels) into this
     * texture, then push that rectangle to the GL texture.
     */
    public void uploadRawABGR(byte[] source, int dstOffsetX, int dstOffsetY,
                              int width, int height, int[] ppm) {
        if (rejectClosedUpload()) return;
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
            uploadRawBGRA(source, width, height, 0, 0, width, height, dstOffsetX, dstOffsetY);
            return;
        }
        if (!(bufferedImage.getRaster().getDataBuffer() instanceof DataBufferInt)) return;

        final int[] dst =
                ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        final int stride = this.width;
        final int lutB = 0, lutG = 256, lutR = 512, lutA = 768;

        int src = 0;
        for (int row = 0; row < height; row++) {
            final int base = (dstOffsetY + row) * stride + dstOffsetX;
            for (int col = 0; col < width; col++) {
                dst[base + col] = ppm[lutA + (source[src + 3] & 0xFF)]
                                | ppm[lutR + (source[src + 2] & 0xFF)]
                                | ppm[lutG + (source[src + 1] & 0xFF)]
                                | ppm[lutB + (source[src + 0] & 0xFF)];
                src += 4;
            }
        }

        copyBuffer(bufferedImage, this.dynamicTexture,
                dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY, width, height,
                this.width, this.height, this.width, this.height);
        queueRectUpload(dstOffsetX, dstOffsetY, width, height);
    }

    /**
     * Clipped raw BGRA byte upload: the legacy byte[] path used to allocate a
     * whole cropped copy per call. For native canvases the rows are copied
     * straight into the NativeImage's direct memory; only the changed rect is
     * uploaded. Works for both native and heap canvases (heap falls back to
     * the light PPM conversion above).
     */
    @ApiInternal
    public void uploadRawBGRA(byte[] source, int sourceWidth, int sourceHeight,
                              int x, int y, int width, int height,
                              int dstOffsetX, int dstOffsetY) {
        if (rejectClosedUpload()) return;
        if (source == null || sourceWidth <= 0 || sourceHeight <= 0 || width <= 0 || height <= 0) return;
        if (x < 0 || y < 0 || dstOffsetX < 0 || dstOffsetY < 0
                || (long) x + width > sourceWidth || (long) y + height > sourceHeight
                || (long) dstOffsetX + width > this.width || (long) dstOffsetY + height > this.height) {
            throw new IllegalArgumentException("uploadRawBGRA rect is outside the texture");
        }
        if ((long) sourceWidth * sourceHeight * 4L > source.length) {
            throw new IllegalArgumentException("uploadRawBGRA source is too short");
        }
        if (nativeCanvas) {
            final NativeImage img = dynamicTexture.getPixels();
            if (img == null) return;
            final long ptr = LoaderImplClient.getNativeImagePointer(img);
            if (ptr == 0) return;
            final int destBytes = this.width * this.height * 4;
            final ByteBuffer dest = MemoryUtil.memByteBuffer(ptr, destBytes).order(ByteOrder.LITTLE_ENDIAN);
            final ByteBuffer src = ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN);
            final int srcStrideBytes = sourceWidth * 4;
            int srcPos = (y * sourceWidth + x) * 4;
            int dstPos = (dstOffsetY * this.width + dstOffsetX) * 4;
            final int rowBytes = width * 4;
            /* Incremental upload (review-6 C): compare against the live
               texture pixels and only push the changed bounding rectangle;
               a steady script screen (same pixels) costs zero GL uploads. */
            int minX = width, minY = height, maxX = -1, maxY = -1;
            if (swapChannelsInSoftware) {
                for (int row = 0; row < height; row++) {
                    int sp = srcPos, dp = dstPos;
                    for (int col = 0; col < width; col++, sp += 4, dp += 4) {
                        final int argb = src.getInt(sp);
                        final int out = (argb & 0xFF00FF00) | ((argb >>> 16) & 0xFF) | ((argb & 0xFF) << 16);
                        if (dest.getInt(dp) != out) {
                            dest.putInt(dp, out);
                            if (col < minX) minX = col;
                            if (col > maxX) maxX = col;
                            if (row < minY) minY = row;
                            if (row > maxY) maxY = row;
                        }
                    }
                    srcPos += srcStrideBytes;
                    dstPos += this.width * 4;
                }
            } else {
                for (int row = 0; row < height; row++) {
                    int sp = srcPos, dp = dstPos;
                    for (int col = 0; col < width; col++, sp += 4, dp += 4) {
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
                    dstPos += this.width * 4;
                }
            }
            if (maxX >= minX) {
                queueRectUpload(dstOffsetX + minX, dstOffsetY + minY,
                        maxX - minX + 1, maxY - minY + 1);
            }
            return;
        }
        if (this.bufferedImage == null) return;
        final int[] dst =
                ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        int srcPos = (y * sourceWidth + x) * 4;
        for (int row = 0; row < height; row++) {
            final int base = (dstOffsetY + row) * this.width + dstOffsetX;
            for (int col = 0; col < width; col++, srcPos += 4) {
                dst[base + col] = ((source[srcPos + 3] & 0xFF) << 24)
                        | ((source[srcPos + 2] & 0xFF) << 16)
                        | ((source[srcPos + 1] & 0xFF) << 8)
                        | (source[srcPos] & 0xFF);
            }
            srcPos += (sourceWidth - width) * 4;
        }
        copyBuffer(bufferedImage, this.dynamicTexture,
                dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY, width, height,
                this.width, this.height, this.width, this.height);
        queueRectUpload(dstOffsetX, dstOffsetY, width, height);
    }

    /** Internal native-frame path. Consume the arena before the next bridge call;
     * only our owned image memory is used by the queued GPU upload. */
    @ApiInternal
    public void uploadRawARGB(ByteBuffer source, int byteOffset, int sourceStride,
                              int sourceX, int sourceY, int dstX, int dstY, int w, int h) {
        if (rejectClosedUpload()) return;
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
            final NativeImage img = dynamicTexture.getPixels();
            if (img == null) return;
            final long ptr = LoaderImplClient.getNativeImagePointer(img);
            if (ptr == 0) return;
            final ByteBuffer dest = MemoryUtil.memByteBuffer(ptr, this.width * this.height * 4)
                    .order(ByteOrder.LITTLE_ENDIAN);
            final ByteBuffer src = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            int srcPos = (int) (byteOffset + firstPixel * 4L);
            int dstPos = (dstY * this.width + dstX) * 4;
            final int srcStrideBytes = sourceStride * 4;
            final int dstStrideBytes = this.width * 4;
            final int rowBytes = w * 4;
            /* Incremental upload (review-6 C): diff against the current
               NativeImage and GL-upload only the changed bounding rect. */
            int minX = w, minY = h, maxX = -1, maxY = -1;
            if (swapChannelsInSoftware) {
                for (int row = 0; row < h; row++) {
                    int sp = srcPos, dp = dstPos;
                    for (int col = 0; col < w; col++, sp += 4, dp += 4) {
                        final int argb = src.getInt(sp);
                        final int out = (argb & 0xFF00FF00) | ((argb >>> 16) & 0xFF) | ((argb & 0xFF) << 16);
                        if (dest.getInt(dp) != out) {
                            dest.putInt(dp, out);
                            if (col < minX) minX = col;
                            if (col > maxX) maxX = col;
                            if (row < minY) minY = row;
                            if (row > maxY) maxY = row;
                        }
                    }
                    srcPos += srcStrideBytes;
                    dstPos += dstStrideBytes;
                }
            } else {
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
            }
            /* One-shot diagnostic sample (same as the legacy path). */
            if (DIAG_SAMPLES.add(identifier.toString())) {
                final int sx = Math.min(width - 1, Math.max(0, dstX + w / 2));
                final int sy = Math.min(height - 1, Math.max(0, dstY + h / 2));
                final int px = dest.getInt((sy * width + sx) * 4);
                JCMLogger.info("[JCM][diag] GraphicsTexture first upload sample: {} rect=({},{},{}x{}) centreARGB={}",
                        identifier, dstX, dstY, w, h, String.format("%08X", px));
            }
            if (maxX >= minX) {
                queueRectUpload(dstX + minX, dstY + minY, maxX - minX + 1, maxY - minY + 1);
            }
            return;
        }
        final int[] pixels = ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        com.lx862.jcm.nativeapi.NativePixelBuffer.copy(source, byteOffset, sourceStride,
                sourceX, sourceY, pixels, width, dstX, dstY, w, h);
        if (DIAG_SAMPLES.add(identifier.toString())) {
            final int sx = Math.min(width - 1, Math.max(0, dstX + w / 2));
            final int sy = Math.min(height - 1, Math.max(0, dstY + h / 2));
            JCMLogger.info("[JCM][diag] GraphicsTexture first upload sample: {} rect=({},{},{}x{}) centreARGB={}",
                    identifier, dstX, dstY, w, h, String.format("%08X", pixels[sy * width + sx]));
        }
        upload(dstX, dstY, w, h);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (nativeCanvas && tryPoolNative()) return;
        releaseResourceOnly();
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
        Minecraft.getInstance().execute(() -> {
            Minecraft.getInstance().getTextureManager().release(identifier);
        });
        if (graphics != null) graphics.dispose();
    }

    /** Upload-path guard: true (and a one-time warn) when the texture is
     *  already closed — every upload silently degrades from then on. */
    private boolean rejectClosedUpload() {
        if (!closed) return false;
        if (closedUploadWarned.compareAndSet(false, true)) {
            JCMLogger.warn("GraphicsTexture {} received an upload after close; the upload is skipped (a disposing script instance is still repainting)", identifier);
        }
        return true;
    }
}
