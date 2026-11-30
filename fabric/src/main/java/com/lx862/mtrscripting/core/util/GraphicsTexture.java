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
import java.nio.IntBuffer;
import java.util.UUID;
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
    /** Set by {@link #close()} BEFORE the TextureManager release is posted:
     *  late uploads racing the release used to keep writing pixels (and
     *  recordRenderCall kept re-uploading) into a texture whose GL object
     *  and NativeImage were already gone — address 0 writes on the
     *  render thread. All upload paths check this and degrade silently. */
    private volatile boolean closed;
    /** One-shot latch: the first upload-after-close logs once, later ones
     *  stay silent (a disposing instance may be asked to repaint for a few
     *  more frames and that must not spam the log). */
    private final java.util.concurrent.atomic.AtomicBoolean closedUploadWarned =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** Yanyang/diag: log-only counter for texture registrations. */
    private static final java.util.concurrent.atomic.AtomicInteger DIAG_TEXTURES = new java.util.concurrent.atomic.AtomicInteger();
    /** Yanyang/diag (build.130+): one-shot per texture for the first native upload sample. */
    private static final java.util.Set<String> DIAG_SAMPLES =
            java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
    public final ResourceLocation identifier;

    public final BufferedImage bufferedImage;
    public final Graphics2D graphics;

    public final int width, height;

    public GraphicsTexture(int width, int height) {
        this.width = width;
        this.height = height;
        this.dynamicTexture = new DynamicTexture(new NativeImage(width, height, false));
        this.identifier = MTRScriptingMod.id(String.format("dynamic/graphics/%s", UUID.randomUUID()));
        // Under VulkanMod there is no OpenGL context at all: the first raw
        // org.lwjgl.opengl.GL* touch throws ExceptionInInitializerError out of
        // GL$ICDStatic$WriteOnce, and because the failure is cached per class every
        // later attempt degrades to NoClassDefFoundError — the 2026-11-21 native-vehicle
        // session lost ALL of its module textures/models this way
        // ("NativeHost: failed to create a NxN GraphicsTexture"). Skip the raw-GL swizzle
        // entirely on that backend and swap channels in software (see copyBuffer);
        // GlStateManager/NativeImage/TextureManager calls stay — VulkanMod patches those.
        this.swapChannelsInSoftware = org.mtr.client.VulkanCompat.isVulkanModActive();

        /* Register synchronously when already on the render thread (the
           native vehicle path creates its canvases from an FFM upcall that
           runs exactly there). A queued Minecraft.execute task leaves the
           texture unregistered for the rest of THIS frame — every RenderType
           bound to the identifier in that window resolves through
           TextureManager.getTexture, which eagerly registers a SimpleTexture
           (a pack resource lookup) under our id and swaps in the missing
           texture. Although a later register() overwrites the entry, the draw
           that raced samples the missing texture, and any mid-frame
           task-pump hiccup stretches that window arbitrarily. Off the render
           thread (JS scripts on executor threads) the task indirection is
           still required. */
        if (com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) {
            registerWithMinecraft();
        } else {
            Minecraft.getInstance().execute(this::registerWithMinecraft);
        }
        bufferedImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        graphics = bufferedImage.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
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
           reached the TextureManager (a script drawing against an
           unregistered identifier renders as missingno, not nothing —
           but a never-executed registration task IS invisible). */
        if (DIAG_TEXTURES.incrementAndGet() <= 3) {
            com.lx862.jcm.mod.util.JCMLogger.info(
                    "[JCM][diag] GraphicsTexture #{} registered: {} ({}x{}, swizzle={})",
                    DIAG_TEXTURES.get(), identifier, width, height,
                    swapChannelsInSoftware ? "software" : "gl");
        }
    }

    public GraphicsTexture fullAA() {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return this;
    }

    public GraphicsTexture noAA() {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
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
        if (rejectClosedUpload()) return;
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

    private void copyBuffer(
            BufferedImage source,
            DynamicTexture destination,
            int dstX, int dstY,
            int srcX, int srcY,
            int width, int height,
            int dstImgWidth, int dstImgHeight,
            int srcImgWidth, int srcImgHeight
    ) {
        /* Closed (or already-released) destination: the NativeImage pointer
           below is 0/null then, and memByteBuffer(0, size) is a hard JVM
           crash — a disposing texture simply stops copying. */
        if (closed) return;
        int[] sourceData = ((DataBufferInt)source.getRaster().getDataBuffer()).getData();
        NativeImage destImg = destination.getPixels();
        if (destImg == null) return;
        long destImgPointer = LoaderImplClient.getNativeImagePointer(destImg);
        if (destImgPointer == 0) return;
        IntBuffer buffer = MemoryUtil.memByteBuffer(destImgPointer, dstImgWidth * dstImgHeight * 4).asIntBuffer();
        int srcPixelStart = srcY * srcImgWidth + srcX;
        int dstPixelStart = dstY * dstImgWidth + dstX;
        if (swapChannelsInSoftware) {
            // No GL swizzle installed (VulkanMod backend): the NativeImage is consumed
            // as ABGR, so convert the BufferedImage's ARGB ints while copying. Same
            // pixels the swizzle would have produced, with no OpenGL dependency.
            for (int i = 0; i < height; i++) {
                buffer.position(dstPixelStart);
                for (int c = 0; c < width; c++) {
                    final int argb = sourceData[srcPixelStart + c];
                    buffer.put((argb & 0xFF00FF00) | ((argb >>> 16) & 0x000000FF) | ((argb & 0x000000FF) << 16));
                }
                srcPixelStart += srcImgWidth;  // To next line
                dstPixelStart += dstImgWidth;  // To next line
            }
        } else {
            for (int i = 0; i < height; i++) {
                buffer.position(dstPixelStart);
                buffer.put(sourceData, srcPixelStart, width);
                srcPixelStart += srcImgWidth;  // To next line
                dstPixelStart += dstImgWidth;  // To next line
            }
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
        RenderSystem.recordRenderCall(() -> {
            NativeImage nativeImage = this.dynamicTexture.getPixels();
            if (nativeImage != null) {
                GlStateManager._bindTexture(this.dynamicTexture.getId());
#if MC_VERSION == "12104"
                nativeImage.upload(0, dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY,
                        width, height, false);
#else
                nativeImage.upload(0, dstOffsetX, dstOffsetY, dstOffsetX, dstOffsetY,
                        width, height, false, false, false, false);
#endif
            }
        });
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
        final int[] pixels = ((DataBufferInt) bufferedImage.getRaster().getDataBuffer()).getData();
        com.lx862.jcm.nativeapi.NativePixelBuffer.copy(source, byteOffset, sourceStride,
                sourceX, sourceY, pixels, width, dstX, dstY, w, h);
        /* Yanyang/diag (build.130+): one-shot per texture — sample the centre
           of the first uploaded rect AFTER the copy. entityCutout discards
           alpha < 0.1, so a canvas whose painted pixels carry alpha 0 renders
           as nothing while every pipeline breadcrumb stays green; this line
           makes the actual content visible in the log. */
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
        /* Mark FIRST: uploads racing this close (native frame translation
           still in flight) see the flag and skip, instead of repainting a
           texture the release below is about to tear down. */
        closed = true;
        Minecraft.getInstance().execute(() -> {
            Minecraft.getInstance().getTextureManager().release(identifier);
        });
        graphics.dispose();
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
