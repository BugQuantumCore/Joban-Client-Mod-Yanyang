package com.lx862.jcm.mixin.mtrpatch;

import com.lx862.jcm.mod.extra.JCMPatchForMTR;
import com.lx862.jcm.mod.render.FrameRenderContext;
import com.lx862.mtrscripting.core.util.render.TransformCapturePool;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;
import org.mtr.render.MainRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MainRenderer.class, remap = false)
public class MainRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private static void jsblock$updateRenderingShadow(PoseStack matrixStack, MultiBufferSource vertexConsumerProvider, Vec3 cameraShakeOffset, CallbackInfo ci) {
        JCMPatchForMTR.updateRenderingShadow();
        /* Publish this invocation's world-render context so the script model
           replay (running synchronously deeper inside this same call, from
           RenderVehicles.render) can emit its degenerate quads INLINE through
           the frame's buffer source instead of deferring them to the tail
           scheduleRender drain — see FrameRenderContext.

           The guard mirrors MTR's own early return (no world / no player):
           on that path render() exits before its TAIL, so beginning the
           context there would leave a stale "live" frame for the rest of
           that tick — block-entity script draws (eyecandy) would then emit
           against the wrong matrix stack. With the guard, the no-world frame
           simply keeps the context inactive and everything falls back to the
           deferred path. */
        if (net.minecraft.client.Minecraft.getInstance().level != null
                        && net.minecraft.client.Minecraft.getInstance().player != null) {
            FrameRenderContext.begin(matrixStack, vertexConsumerProvider, cameraShakeOffset);
        }
    }

    /* TAIL (not RETURN): only reached after this method's queue-flush loops
       have run. The early returns (no world / disabled shadow pass) skip the
       flush and must also skip recycling — their scheduled callbacks are
       still pending and read their transform snapshots on a later frame.
       See TransformCapturePool's recycling invariant. The render entry's
       only early return (no world / no player) can't leave a meaningful
       stale context: nothing scripted draws without a world. */
    @Inject(method = "render", at = @At("TAIL"))
    private static void jsblock$recycleCapturedTransforms(PoseStack matrixStack, MultiBufferSource vertexConsumerProvider, Vec3 cameraShakeOffset, CallbackInfo ci) {
        FrameRenderContext.end();
        TransformCapturePool.recycleAll();
    }
}
