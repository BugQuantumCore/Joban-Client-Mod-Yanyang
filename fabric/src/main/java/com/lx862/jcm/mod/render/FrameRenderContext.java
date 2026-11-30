package com.lx862.jcm.mod.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;

/**
 * The live world-render context of the {@code MainRenderer.render} invocation
 * that is currently on the stack.
 *
 * <h2>Why this exists (2026-11-30, the "LCD and train number still don't
 * display" report)</h2>
 *
 * <p>Script models replay during {@code RenderVehicles.render} — deep inside
 * {@code MainRenderer.render} — but the previous draw path wrapped every
 * model's vertices in a <b>deferred</b> {@code MainRenderer.scheduleRender}
 * callback, executed only at the tail of that same method. That indirection
 * was exhaustively verified against the yanyang.20 bytecode (callback runs,
 * no failures logged, emission contract-identical to MTR's own
 * {@code QuadReplayRecorder}) yet the scripted LCD/train-number quads stay
 * invisible on the reporting setup (VulkanMod + Beryl, yanyang.20) across
 * BOTH the immediate {@code renderModel} path (build.124) and the deferred
 * scheduled path (build.129), while MTR's own models — drawn
 * <b>synchronously mid-frame</b> through the very same
 * {@code RenderType#setupRenderState}/{@code VertexBuffer#drawWithShader}
 * brackets — render fine.</p>
 *
 * <p>The remaining difference is therefore the deferral itself. This holder
 * lets {@code OptimizedModelWrapper} emit its degenerate quads
 * <b>inline</b>, through the frame's own {@link MultiBufferSource}, at the
 * exact moment the replay runs — the same point in the frame at which
 * vanilla entities and MTR's own vehicle models issue their draws, and the
 * point every rendering backend in the ecosystem is built to handle. The
 * deferred scheduled path remains as a fallback when the context is absent
 * (a future MTR build renumbering the render entry point) or when the JVM
 * property {@code jsblock.forceDeferredModelPath} is set for A/B testing.</p>
 *
 * <h2>Lifecycle</h2>
 * <p>{@link #begin} at {@code MainRenderer.render}'s HEAD (the existing
 * {@code com.lx862.jcm.mixin.mtrpatch.MainRendererMixin} hook),
 * {@link #end} at its TAIL. The method's only early return (no world /
 * no player) draws nothing scripted either, so a missed TAIL there cannot
 * leave a stale context that anything meaningful consumes; every other
 * return path falls through to the method end where the TAIL injection
 * fires. {@link #isLive()} is the sole gate — consumers must treat a
 * {@code false} as "not inside MainRenderer.render" and fall back.</p>
 */
public final class FrameRenderContext {

    private FrameRenderContext() {
    }

    private static volatile PoseStack matrixStack;
    private static volatile MultiBufferSource consumers;
    private static volatile Vec3 offset;
    private static volatile boolean active;

    /** Called at MainRenderer.render HEAD. */
    public static void begin(PoseStack poseStack, MultiBufferSource vertexConsumerProvider, Vec3 cameraOffset) {
        matrixStack = poseStack;
        consumers = vertexConsumerProvider;
        offset = cameraOffset;
        active = true;
    }

    /** Called at MainRenderer.render TAIL (also on the Beryl grace-window branch). */
    public static void end() {
        active = false;
        matrixStack = null;
        consumers = null;
        offset = null;
    }

    /**
     * @return true only while the calling code runs synchronously inside a
     * {@code MainRenderer.render} invocation — the window in which inline
     * emission through {@link #consumers()} is valid.
     */
    public static boolean isLive() {
        return active && matrixStack != null && consumers != null;
    }

    public static PoseStack matrixStack() {
        return matrixStack;
    }

    public static MultiBufferSource consumers() {
        return consumers;
    }

    public static Vec3 offset() {
        return offset;
    }
}
