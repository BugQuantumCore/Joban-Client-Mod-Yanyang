package com.lx862.jcm.mod.render.mesh;

import com.lx862.jcm.mod.render.FrameRenderContext;
import com.lx862.jcm.mod.util.JCMLogger;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.model.NewOptimizedModel;
import org.mtr.model.StoredVertexData;
import org.mtr.render.MainRenderer;
import org.mtr.render.MoreRenderLayers;
import org.mtr.render.QueuedRenderLayer;
import org.mtr.render.StoredMatrixTransformations;
import org.mtr.resource.RenderStage;

/**
 * Compatibility wrapper for the removed MTR 4.0
 * {@code org.mtr.resource.OptimizedModelWrapper}. In MTR 4.1 a loaded model is
 * the batched map produced by {@link NewOptimizedModelGroup#build}, rendered
 * through {@link MainRenderer#renderModel}.
 *
 * <h2>Inline emission (2026-11-30) and the QUADS-mode fix (2026-11-27)</h2>
 *
 * <p>Script models are TRIANGLES-mode streams (3 vertices per face, 6 with the
 * double-sided reverse copy — see {@link RawMesh#upload}). MTR's scheduled
 * render path resolves every {@code QueuedRenderLayer} to a QUADS-mode
 * {@code RenderType} ({@code RenderType.entityCutout} &amp; co. via
 * {@code MoreRenderLayers}), and a {@code BufferBuilder} in QUADS mode
 * interprets its vertex stream in groups of four — a raw triangle stream
 * appended there is sheared into fragments. The replay therefore emits each
 * triangle as a <b>degenerate quad</b> (v0, v1, v2, v2), exactly like MTR
 * yanyang.20's own {@code QuadReplayRecorder} does for its multi-instance
 * OBJ meshes.</p>
 *
 * <p><b>Inline vs deferred.</b> The 2026-11-27 deferred replay (emitting
 * inside {@code MainRenderer.scheduleRender} callbacks drained at the tail of
 * {@code MainRenderer.render}) was verified end-to-end against the actual
 * yanyang.20 bytecode — callbacks invoked, no failures logged, emission
 * contract-identical to MTR's own — yet the reporting setup (VulkanMod +
 * Beryl, yanyang.20) still showed zero script pixels, on this path (build.129)
 * exactly as on the immediate {@code renderModel} path before it (build.124).
 * The one structural difference left between a script quad and every draw
 * that provably renders on that setup (vanilla entities, MTR's own vehicle
 * models) was <b>when</b> the draw is issued: mid-frame, synchronously, from
 * inside the render call — not re-entered from a deferred callback after the
 * entity phase. The replay now emits <b>inline</b>, through the frame's own
 * {@code MultiBufferSource} captured by {@link FrameRenderContext}, at the
 * moment the replay runs (inside {@code RenderVehicles.render}); the deferred
 * scheduled path remains as the fallback (context absent, or
 * {@code -Djsblock.forceDeferredModelPath=true}).</p>
 *
 * <p>The GL models are still built and closed exactly as before (dual-path).
 * {@code -Djsblock.forceImmediateModelPath=true} A/B tests against the legacy
 * {@code renderModel} path.</p>
 */
public final class OptimizedModelWrapper {

        public final Object2ObjectOpenHashMap<RenderStage, ObjectArrayList<NewOptimizedModel>> models;

        /**
         * Retained per-(stage, texture) vertex lists from the upload — the
         * buffered replay's data source. {@code null} on wrappers built before
         * the retention existed (or by direct callers); those keep the legacy
         * {@link MainRenderer#renderModel} path on every backend.
         */
        private final Object2ObjectOpenHashMap<RenderStage, Object2ObjectOpenHashMap<ResourceLocation, ObjectArrayList<StoredVertexData>>> bufferedVertices;

        /** Latched decision for the session; the backend set cannot change while the client runs. */
        private static volatile Boolean cachedBufferedDecision;
        private static volatile boolean decisionLogged;

        /** Yanyang/diag (build.122+): one-shot breadcrumbs for the model draw path. */
        private static final java.util.Set<String> DIAG_PATH_LOGGED =
                        java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        /** Yanyang/diag (build.122+): one-shot proof that the drain actually INVOKED a scheduled emission. */
        private static final java.util.Set<String> DIAG_DRAINED_LOGGED =
                        java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
        /** Yanyang/diag (build.130+): one-shot proof of an INLINE emission, with the
         * world-space position of the first vertex — pinpoints placement from the
         * log alone if anything is still invisible. */
        private static final java.util.Set<String> DIAG_INLINE_LOGGED =
                        java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

        public OptimizedModelWrapper(Object2ObjectOpenHashMap<RenderStage, ObjectArrayList<NewOptimizedModel>> models) {
                this(models, null);
        }

        public OptimizedModelWrapper(
                        Object2ObjectOpenHashMap<RenderStage, ObjectArrayList<NewOptimizedModel>> models,
                        Object2ObjectOpenHashMap<RenderStage, Object2ObjectOpenHashMap<ResourceLocation, ObjectArrayList<StoredVertexData>>> bufferedVertices) {
                this.models = models;
                this.bufferedVertices = bufferedVertices;
        }

        public Object2ObjectOpenHashMap<RenderStage, ObjectArrayList<NewOptimizedModel>> getModels() {
                return models;
        }

        /**
         * Queues this model for rendering this frame at the given transform and
         * light. Equivalent to the old
         * {@code CustomResourceLoader.OPTIMIZED_RENDERER_WRAPPER.queue}.
         */
        public void queue(StoredMatrixTransformations storedMatrixTransformations, int light) {
                if (useBufferedModelPath() && bufferedVertices != null && !bufferedVertices.isEmpty()) {
                        queueBuffered(storedMatrixTransformations, light);
                        return;
                }
                MainRenderer.renderModel(models, storedMatrixTransformations, light);
        }

        /**
         * @return true when script models should replay through the frame's
         * buffer source instead of {@code MainRenderer.renderModel}'s
         * VAO/captured drain. That is every backend EXCEPT Radiance: plain
         * OpenGL (the raw VAO draw fights Sodium/Iris-style stacks) and the
         * whole VulkanMod family — with Beryl active the [wrvk] recorder is
         * off and the GL drain's multi-instance batching (MTR yanyang.19+)
         * regroups TRIANGLES streams into QUADS-mode scheduled buffers, and
         * without Beryl the native recorder would additionally need every
         * script texture (including the dynamic GraphicsTexture canvases)
         * registered in MTR's native texture manager, which JCM does not do.
         * Radiance alone keeps the renderModel path: its captured drain
         * tessellates the model's own TRIANGLES mode, which is proven
         * correct. The decision latches per session — the installed backend
         * set cannot change while the client runs.
         */
        private static boolean useBufferedModelPath() {
                if (Boolean.getBoolean("jsblock.forceImmediateModelPath")) {
                        return false;
                }
                Boolean decision = cachedBufferedDecision;
                if (decision == null) {
                        decision = !org.mtr.client.VulkanCompat.isRadianceActive();
                        cachedBufferedDecision = decision;
                        if (!decisionLogged) {
                                decisionLogged = true;
                                JCMLogger.info("[JCM][diag] model draw path decision: {} (radiance={}, vulkanMod={})",
                                                decision ? "buffered (QUADS-safe replay)" : "immediate (renderModel)",
                                                org.mtr.client.VulkanCompat.isRadianceActive(),
                                                org.mtr.client.VulkanCompat.isVulkanModActive());
                        }
                }
                return decision;
        }

        /**
         * The RenderType a queued render layer resolves to — the exact mapping
         * MTR's own drain pass uses (verified against the yanyang.18 source
         * and the yanyang.20 bytecode; the enum's declaration order changed
         * between the two, so this MUST switch on the value, never the
         * ordinal).
         */
        private static RenderType renderLayerFor(QueuedRenderLayer queuedRenderLayer, ResourceLocation texture) {
                switch (queuedRenderLayer) {
                        case LIGHT:
                                return MoreRenderLayers.getLight(texture, false);
                        case LIGHT_TRANSLUCENT:
                                return MoreRenderLayers.getLight(texture, true);
                        case LIGHT_2:
                                return MoreRenderLayers.getLight2(texture);
                        case INTERIOR:
                                return MoreRenderLayers.getInterior(texture);
                        case INTERIOR_TRANSLUCENT:
                                return MoreRenderLayers.getInteriorTranslucent(texture);
                        case EXTERIOR:
                                return MoreRenderLayers.getExterior(texture);
                        case EXTERIOR_TRANSLUCENT:
                                return MoreRenderLayers.getExteriorTranslucent(texture);
                        case LINES:
                        default:
                                /* Unreachable for model data (RenderStage never maps to
                                 * LINES), and RenderType.lines() is LINES-mode with the
                                 * POSITION_COLOR_NORMAL format — emitting NEW_ENTITY
                                 * vertices into it would throw mid-frame. Fall back to a
                                 * format-compatible layer instead of crashing. */
                                return MoreRenderLayers.getExterior(texture);
                }
        }

        /**
         * Buffered replay: one draw per (stage, texture) bucket, each emitting
         * its retained vertices through the frame's {@code VertexConsumer}
         * against the caller's transform.
         *
         * <p><b>Inline first:</b> when the replay runs synchronously inside
         * {@code MainRenderer.render} (the vehicle path does — the replay is
         * invoked from {@code RenderVehicles.render}), the quads are emitted
         * immediately through the frame's own buffer source, mirroring the
         * timing of every draw that provably works on the reporting setup
         * (vanilla entities, MTR's own vehicle models). Otherwise (or with
         * {@code -Djsblock.forceDeferredModelPath=true}) the vertices are
         * emitted from a {@link MainRenderer#scheduleRender} callback drained
         * at the tail of {@code MainRenderer.render} — the previous
         * behaviour, kept as the fallback and for A/B testing.</p>
         *
         * <p><b>Primitive-mode contract:</b> the resolved RenderType is
         * QUADS-mode (entityCutout &amp; co.), and a QUADS {@code BufferBuilder}
         * groups its stream in fours. The retained lists are TRIANGLES streams
         * (3 vertices per face, 6 with the double-sided reverse copy), so each
         * triangle is emitted as a <b>degenerate quad</b> (v0, v1, v2, v2) —
         * the same replay MTR yanyang.20 uses for its own OBJ meshes. The
         * zero-area v0v2v2 tail triangle is discarded by the rasterizer, and
         * the geometry that lands in the buffer is bit-exact.</p>
         */
        private void queueBuffered(StoredMatrixTransformations storedMatrixTransformations, int light) {
                bufferedVertices.forEach((renderStage, textures) -> {
                        final QueuedRenderLayer queuedRenderLayer = renderStage.queuedRenderLayer;
                        final int bakedLight = renderStage.isFullBrightness ? LightTexture.FULL_BRIGHT : toPackedLight(light);
                        final boolean inline = FrameRenderContext.isLive()
                                        && !Boolean.getBoolean("jsblock.forceDeferredModelPath")
                                        && com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread();
                        textures.forEach((texture, vertices) -> {
                                if (inline) {
                                        emitInline(renderStage, texture, vertices, storedMatrixTransformations, bakedLight);
                                } else {
                                        emitDeferred(renderStage, queuedRenderLayer, texture, vertices, storedMatrixTransformations, bakedLight);
                                }
                        });
                });
        }

        /**
         * Inline emission: transform, emit, restore — against the frame's live
         * matrix stack and buffer source. The buffer the {@code getBuffer}
         * call begins stays pending exactly like a vanilla entity's batch and
         * is flushed by the frame's normal {@code endBatch} (or by the next
         * different-type batch begun through the same source).
         */
        private static void emitInline(RenderStage renderStage, ResourceLocation texture,
                        ObjectArrayList<StoredVertexData> vertices, StoredMatrixTransformations storedMatrixTransformations, int bakedLight) {
                final RenderType renderLayer = renderLayerFor(renderStage.queuedRenderLayer, texture);
                final com.mojang.blaze3d.vertex.PoseStack poseStack = FrameRenderContext.matrixStack();
                /* transform() pushes exactly ONE pose and the caller pops it — the
                   contract of every drain inside MTR itself (MainRenderer.renderModel
                   and the scheduleRender drain both pair each transform with a
                   single popPose; QuadDrawCall's scheduled path pairs them the same
                   way). The pushPose that used to be here added a SECOND, unpaired
                   push per emission: one leaked pose per quad on the frame's own
                   PoseStack, so the first frame with an inline emission tripped
                   vanilla's end-of-renderLevel "Pose stack not empty" check and
                   crashed the client (the build.144 entry-world report). */
                try {
                        storedMatrixTransformations.transform(poseStack, FrameRenderContext.offset());
                        final com.mojang.blaze3d.vertex.PoseStack.Pose pose = poseStack.last();
                        if (DIAG_INLINE_LOGGED.add(renderStage + ":" + texture)) {
                                JCMLogger.info("[JCM][diag] model draw path: INLINE (degenerate-quad, doubleSided={}) — stage={}, texture={}, triangles={}({} vertices), firstVertexWorld={}",
                                                RawMesh.isDoubleSidedEmission(), renderStage, texture,
                                                vertices.size() / 3, vertices.size(), describeWorldVertex(pose, vertices));
                        }
                        emitTriangleStreamAsDegenerateQuads(pose, FrameRenderContext.consumers().getBuffer(renderLayer), vertices, bakedLight);
                } finally {
                        poseStack.popPose();
                }
        }

        /** Deferred emission — the scheduleRender callback drained at MainRenderer.render's tail. */
        private static void emitDeferred(RenderStage renderStage, QueuedRenderLayer queuedRenderLayer, ResourceLocation texture,
                        ObjectArrayList<StoredVertexData> vertices, StoredMatrixTransformations storedMatrixTransformations, int bakedLight) {
                if (DIAG_PATH_LOGGED.add(renderStage + ":" + texture)) {
                        JCMLogger.info("[JCM][diag] model draw path: buffered (deferred degenerate-quad replay, doubleSided={}) — stage={}, texture={}, triangles={}({} vertices)",
                                        RawMesh.isDoubleSidedEmission(), renderStage, texture, vertices.size() / 3, vertices.size());
                }
                MainRenderer.scheduleRender(texture, false, queuedRenderLayer, (poseStack, vertexConsumer, offset) -> {
                        if (DIAG_DRAINED_LOGGED.add(renderStage + ":" + texture)) {
                                JCMLogger.info("[JCM][diag] model draw path: buffered DRAINED (deferred degenerate-quad replay, doubleSided={}) — stage={}, texture={}, triangles={}({} vertices)",
                                                RawMesh.isDoubleSidedEmission(), renderStage, texture, vertices.size() / 3, vertices.size());
                        }
                        storedMatrixTransformations.transform(poseStack, offset);
                        try {
                                final com.mojang.blaze3d.vertex.PoseStack.Pose pose = poseStack.last();
                                emitTriangleStreamAsDegenerateQuads(pose, vertexConsumer, vertices, bakedLight);
                        } finally {
                                poseStack.popPose();
                        }
                });
        }

        /** Diagnostic: the first retained vertex transformed into world (camera-relative) space. */
        private static String describeWorldVertex(com.mojang.blaze3d.vertex.PoseStack.Pose pose, ObjectArrayList<StoredVertexData> vertices) {
                if (vertices.isEmpty()) {
                        return "(empty)";
                }
                final StoredVertexData first = vertices.get(0);
                final Vector3f world = new Vector3f(first.x(), first.y(), first.z());
                pose.pose().transformPosition(world);
                return String.format(java.util.Locale.ROOT, "(%.2f, %.2f, %.2f)", world.x, world.y, world.z);
        }

        /**
         * Emits a retained TRIANGLES stream into a QUADS-mode consumer as
         * degenerate quads. Public for the model-upload contract test
         * (different package): (v0, v1, v2, v2) per triangle — the
         * zero-area tail triangle is discarded by the rasterizer and the
         * visible geometry is exact.
         */
        public static void emitTriangleStreamAsDegenerateQuads(com.mojang.blaze3d.vertex.PoseStack.Pose pose, com.mojang.blaze3d.vertex.VertexConsumer vertexConsumer, ObjectArrayList<StoredVertexData> vertices, int bakedLight) {
                for (int i = 0; i < vertices.size(); i++) {
                        final StoredVertexData vertex = vertices.get(i);
                        emitVertex(pose, vertexConsumer, vertex, bakedLight);
                        // Degenerate-quad completion: after the 3rd vertex of a
                        // triangle, repeat it as the 4th. The QUADS-mode builder
                        // groups in fours, so (v0, v1, v2, v2) reconstructs the
                        // exact triangle and discards the zero-area tail.
                        if (i % 3 == 2) {
                                emitVertex(pose, vertexConsumer, vertex, bakedLight);
                        }
                }
        }

        /** One vertex of the degenerate-quad replay: position/UV/colour/light/normal straight from the retained data. */
        private static void emitVertex(com.mojang.blaze3d.vertex.PoseStack.Pose pose, com.mojang.blaze3d.vertex.VertexConsumer vertexConsumer, StoredVertexData vertex, int bakedLight) {
                vertexConsumer
                                .addVertex(pose, vertex.x(), vertex.y(), vertex.z())
                                .setColor(vertex.color().getRGB())
                                .setUv(vertex.u(), vertex.v())
                                .setOverlay(OverlayTexture.NO_OVERLAY)
                                .setLight(bakedLight)
                                .setNormal(pose, vertex.normalX(), vertex.normalY(), vertex.normalZ());
        }

        /**
         * Legacy brightness adaptation for the buffered path, replicating MTR's
         * (package-private) {@code CapturedModelLight.toPackedLight}: callers
         * pass either a raw 0-15 brightness or an already packed lightmap;
         * packed values are at least 16, so only 1-15 need expanding.
         */
        private static int toPackedLight(int brightnessOrPackedLight) {
                return brightnessOrPackedLight >= 0 && brightnessOrPackedLight <= 15
                                ? brightnessOrPackedLight << 4 | brightnessOrPackedLight << 20
                                : brightnessOrPackedLight;
        }

        /**
         * Releases the GL resources owned by this model's meshes. Idempotent per
         * mesh (see {@link NewOptimizedModel#close}). The retained vertex lists
         * need no teardown — they are plain Java data reclaimed with the
         * wrapper.
         */
        public void close() {
                models.values().forEach(list -> list.forEach(NewOptimizedModel::close));
        }
}
