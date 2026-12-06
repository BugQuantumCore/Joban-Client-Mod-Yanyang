package com.lx862.jcm.mod.render;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.mtr.block.BlockEyeCandy;
import org.mtr.render.StoredMatrixTransformations;

/**
 * Per-block-entity transform cache for the eyecandy script renderer.
 *
 * <p>This class deliberately lives in a NORMAL package rather than
 * {@code com.lx862.jcm.mixin}. It used to be a private nested class of
 * {@code RenderEyeCandyMixin}. Sponge Mixin treats every class under the
 * package declared by {@code jsblock.mixins.json} / {@code mtrscripting.mixins.json}
 * ({@code com.lx862.jcm.mixin}) as mixin-owned, so as soon as MTR's
 * {@code BlockEntityRenderers} resolved the nested class during a resource
 * reload it threw:
 *
 * <pre>
 * IllegalClassLoadError: com.lx862.jcm.mixin.mtrscripting.RenderEyeCandyMixin$TransformCache
 * is in a defined mixin package com.lx862.jcm.mixin.* ... and cannot be referenced directly
 * </pre>
 *
 * <p>That exception aborted the {@code BlockEntityRenderDispatcher} reload
 * listener, made vanilla report "Caught error loading resourcepacks, removing
 * all selected resourcepacks", retry the whole reload and stay on the red
 * loading overlay. Keeping the cache in a regular package means the Mixin
 * transformer never claims it.
 *
 * <p><b>Capture discipline:</b> the cached consumer must capture PRIMITIVES
 * only. The caller's map is a {@link java.util.WeakHashMap} keyed by the block
 * entity — a lambda capturing {@code be} would be stored in the value and
 * strongly reference the key, making the entry permanently reachable (the
 * classic WeakHashMap self-reference leak).
 *
 * <p><b>World anchor:</b> the cached holder is built with MTR's own
 * {@code RenderEyeCandy} base pattern — the 4-arg constructor carrying the
 * block's world position, with ONLY local transforms (NBT translate +
 * rotations) as consumers. The anchor participates in the flush-time
 * {@code translate(initialTranslate - offset)} camera compensation; a world
 * translate stuffed into a consumer is NOT compensated and displaces the
 * geometry by the rendering entity's position.
 */
public final class EyeCandyTransformCache {
    public StoredMatrixTransformations transform;
    public int px, py, pz;
    public float tx, ty, tz, rx, ry, rz;
    public Direction facing;
    public boolean initialized;

    public boolean matches(BlockEyeCandy.EyeCandyBlockEntity be, Direction facing) {
        BlockPos pos = be.getBlockPos();
        return this.initialized
                && this.px == pos.getX() && this.py == pos.getY() && this.pz == pos.getZ()
                && this.tx == be.getTranslateX() && this.ty == be.getTranslateY() && this.tz == be.getTranslateZ()
                && this.rx == be.getRotateX() && this.ry == be.getRotateY() && this.rz == be.getRotateZ()
                && this.facing == facing;
    }

    public void rebuild(BlockEyeCandy.EyeCandyBlockEntity be, Direction facing) {
        final BlockPos pos = be.getBlockPos();
        /* Primitives only — see the capture discipline note above. */
        final double bx = 0.5 + pos.getX(), by = pos.getY(), bz = 0.5 + pos.getZ();
        final float ltx = be.getTranslateX(), lty = be.getTranslateY(), ltz = be.getTranslateZ();
        final float lrx = be.getRotateX(), lry = be.getRotateY(), lrz = be.getRotateZ();
        final float facingRot = -(float) Math.toRadians(facing.toYRot()) + (float) Math.PI;
        /* 4-arg world anchor (MTR's RenderEyeCandy pattern): consumers carry
           ONLY the local NBT translate + rotations. */
        final StoredMatrixTransformations transform = new StoredMatrixTransformations(bx, by, bz);
        transform.add(poseStack -> {
            poseStack.translate(ltx, lty, ltz);
            poseStack.mulPose(com.mojang.math.Axis.YP.rotation(facingRot));
            poseStack.mulPose(com.mojang.math.Axis.XP.rotation(lrx + (float) Math.PI));
            poseStack.mulPose(com.mojang.math.Axis.YP.rotation(lry));
            poseStack.mulPose(com.mojang.math.Axis.ZP.rotation(lrz));
        });
        this.transform = transform;
        this.px = pos.getX();
        this.py = pos.getY();
        this.pz = pos.getZ();
        this.tx = ltx;
        this.ty = lty;
        this.tz = ltz;
        this.rx = lrx;
        this.ry = lry;
        this.rz = lrz;
        this.facing = facing;
        this.initialized = true;
    }
}
