package com.lx862.mtrscripting.core.util.render;

import com.lx862.jcm.mod.render.RenderHelper;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import java.util.ArrayDeque;
import java.util.List;
import com.lx862.mtrscripting.core.util.ScriptVector3f;
import org.mtr.data.IGui;
import org.mtr.render.MainRenderer;
import org.mtr.render.QueuedRenderLayer;
import org.mtr.render.StoredMatrixTransformations;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

public class QuadDrawCall extends RenderDrawCall<QuadDrawCall> {
    private static final ResourceLocation WHITE_TEXTURE = ResourceLocation.fromNamespaceAndPath("mtr", "textures/block/white.png");
    private final QuadDefinition quadDefinition;
    private Direction normalOverride = null;
    private ResourceLocation textureId;
    private QueuedRenderLayer renderType;
    private int color = 0xFFFFFF;
    private int lightOverride = -1;
    private float u1 = 0;
    private float v1 = 0;
    private float u2 = 1;
    private float v2 = 1;

    public QuadDrawCall() {
        this.textureId = WHITE_TEXTURE;
        this.quadDefinition = new QuadDefinition();
        this.renderType = QueuedRenderLayer.LIGHT;
    }

    public static QuadDrawCall create() {
        return new QuadDrawCall();
    }

    public static QuadDrawCall create(String comment) {
        return create();
    }

    public QuadDrawCall quad(ScriptVector3f pos1, ScriptVector3f pos2, ScriptVector3f pos3, ScriptVector3f pos4) {
        this.corner1(pos1);
        this.corner2(pos2);
        this.corner3(pos3);
        this.corner4(pos4);
        return this;
    }

    public QuadDrawCall corner1(float x, float y, float z) {
        return this.corner1(new ScriptVector3f(x, y, z));
    }

    public QuadDrawCall corner2(float x, float y, float z) {
        return this.corner2(new ScriptVector3f(x, y, z));
    }

    public QuadDrawCall corner3(float x, float y, float z) {
        return this.corner3(new ScriptVector3f(x, y, z));
    }

    public QuadDrawCall corner4(float x, float y, float z) {
        return this.corner4(new ScriptVector3f(x, y, z));
    }

    public QuadDrawCall corner1(ScriptVector3f pos) {
        this.quadDefinition.setPair1(pos);
        return this;
    }

    public QuadDrawCall corner2(ScriptVector3f pos) {
        this.quadDefinition.setPair2(pos);
        return this;
    }

    public QuadDrawCall corner3(ScriptVector3f pos) {
        this.quadDefinition.setPair3(pos);
        return this;
    }

    public QuadDrawCall corner4(ScriptVector3f pos) {
        this.quadDefinition.setPair4(pos);
        return this;
    }

    public QuadDrawCall uv(float u1, float v1, float u2, float v2) {
        this.u1 = u1;
        this.v1 = v1;
        this.u2 = u2;
        this.v2 = v2;
        return this;
    }

    public QuadDrawCall uv(float u2, float v2) {
        this.u1 = 0;
        this.v1 = 0;
        this.u2 = u2;
        this.v2 = v2;
        return this;
    }

    public QuadDrawCall texture(String id) {
        return texture(ResourceLocation.parse(id));
    }

    public QuadDrawCall texture(ResourceLocation id) {
        this.textureId = id;
        return this;
    }

    public QuadDrawCall color(int color) {
        this.color = 0xFF000000 | color;
        return this;
    }

    public QuadDrawCall alpha(float alpha) {
        if(alpha < 0 || alpha > 1) throw new IllegalArgumentException("Alpha [" + alpha + "] out of range 0.0 - 1.0!");
        int alphaValue = Math.round(alpha*255);
        this.color = (alphaValue << 24) | (color & 0x00FFFFFF);
        return this;
    }

    public QuadDrawCall normal(int x, int y, int z) {
#if MC_VERSION == "12104"
        // fromDelta was removed in 1.21.2; getNearest(int,int,int,Direction)
        // takes the same axis deltas with an explicit zero-vector fallback.
        this.normalOverride = Direction.getNearest(x, y, z, Direction.UP);
#else
        this.normalOverride = Direction.fromDelta(x, y, z);
#endif
        return this;
    }

    public QuadDrawCall renderType(String renderType) {
        this.renderType = QueuedRenderLayer.valueOf(renderType);
        return this;
    }

    public QuadDrawCall light(int light) {
        this.lightOverride = light;
        return this;
    }

    public QuadDrawCall copy() {
        QuadDrawCall copy = new QuadDrawCall()
                .texture(this.textureId)
                .corner1(new ScriptVector3f(this.quadDefinition.x1, this.quadDefinition.y1, this.quadDefinition.z1))
                .corner2(new ScriptVector3f(this.quadDefinition.x2, this.quadDefinition.y2, this.quadDefinition.z2))
                .corner3(new ScriptVector3f(this.quadDefinition.x3, this.quadDefinition.y3, this.quadDefinition.z3))
                .corner4(new ScriptVector3f(this.quadDefinition.x4, this.quadDefinition.y4, this.quadDefinition.z4))
                .color(this.color)
                .light(this.lightOverride)
                .uv(this.u1, this.v1, this.u2, this.v2)
                .renderType(this.renderType.toString())
                .setMatrices(storedMatrixTransformations);
        copy.normalOverride = this.normalOverride;
        return copy;
    }

    @Override
    public void run(Level world, StoredMatrixTransformations storedMatrixTransformations, Direction facing, int light) {
        super.run(world, storedMatrixTransformations, facing, light);

        final boolean renderTypeIsInterior = this.renderType == QueuedRenderLayer.INTERIOR || this.renderType == QueuedRenderLayer.INTERIOR_TRANSLUCENT;
        final int color = this.color;
        final int drawLight = this.lightOverride != -1 ? this.lightOverride : renderTypeIsInterior ? IGui.MAX_LIGHT_INTERIOR : light;
        final Direction direction = this.normalOverride != null ? this.normalOverride : facing;

        MainRenderer.scheduleRender(textureId, false, renderType, (poseStack, vertexConsumer, offset) -> {
            drawOne(poseStack, vertexConsumer, offset, storedMatrixTransformations,
                    quadDefinition.x1, quadDefinition.y1, quadDefinition.z1,
                    quadDefinition.x2, quadDefinition.y2, quadDefinition.z2,
                    quadDefinition.x3, quadDefinition.y3, quadDefinition.z3,
                    quadDefinition.x4, quadDefinition.y4, quadDefinition.z4,
                    u1, v1, u2, v2, direction, color, drawLight);
        });
    }

    private static void drawOne(com.mojang.blaze3d.vertex.PoseStack poseStack,
                                com.mojang.blaze3d.vertex.VertexConsumer vertexConsumer,
                                net.minecraft.world.phys.Vec3 offset,
                                StoredMatrixTransformations transform,
                                float x1, float y1, float z1,
                                float x2, float y2, float z2,
                                float x3, float y3, float z3,
                                float x4, float y4, float z4,
                                float bu1, float bv1, float bu2, float bv2,
                                Direction direction, int color, int drawLight) {
        transform.transform(poseStack, offset);
        try {
            poseStack.mulPose(com.mojang.math.Axis.XP.rotationDegrees(-180));
            /* MTR 4.1's IDrawing.drawTexture maps V1=(u1,v1)
               V2=(u1,v2) V3=(u2,v2) V4=(u2,v1); the 4.0 method this
               migrated from mapped the vertices to (u1,v2)..(u1,v1), so
               starting the cyclic vertex order at corner 1 keeps the
               original UV orientation (review B). */
            org.mtr.client.IDrawing.drawTexture(
                    poseStack, vertexConsumer,
                    x1, y1, z1, x2, y2, z2, x3, y3, z3, x4, y4, z4,
                    bu1, bv1, bu2, bv2,
                    direction, color, drawLight
            );
        } finally {
            /* transform() pushed; an exception mid-draw used to leak the
               pose and corrupt every subsequent queued draw of the frame
               (see PSD-SHADER-BACKING.md's own analysis). */
            poseStack.popPose();
        }
    }

    /** Two consecutive quads can share one scheduled callback when they draw
     *  with the same texture on the same render layer: the callback replays
     *  each quad's own transform snapshot and light in order. */
    @ApiInternal
    public boolean sameBatchTarget(RenderDrawCall<?> other) {
        if (!(other instanceof QuadDrawCall)) return false;
        final QuadDrawCall quad = (QuadDrawCall) other;
        return renderType == quad.renderType
                && (textureId == null ? quad.textureId == null : textureId.equals(quad.textureId));
    }

    /** Runs calls[start..end) (all QuadDrawCall with equal texture+layer) as
     *  ONE MainRenderer.scheduleRender callback, preserving per-quad order,
     *  transform snapshots, light and winding. */
    @ApiInternal
    public static void runBatch(List<RenderDrawCall<?>> calls, int start, int end, Level world,
                                StoredMatrixTransformations base, Direction facing, int light) {
        final int n = end - start;
        final QuadDrawCall first = (QuadDrawCall) calls.get(start);
        final BatchData data = acquireBatch(n);
        final StoredMatrixTransformations[] snapshots = data.snapshots;
        final float[] geometry = data.geometry;
        final float[] uv = data.uv;
        final int[] colors = data.colors;
        final int[] lights = data.lights;
        final Direction[] directions = data.directions;
        for (int i = 0; i < n; i++) {
            final QuadDrawCall quad = (QuadDrawCall) calls.get(start + i);
            final StoredMatrixTransformations snapshot = TransformCapturePool.acquire(base);
            quad.prepareGrouped(world, snapshot, facing, light);
            snapshots[i] = snapshot;
            final int g = i * 12;
            geometry[g] = quad.quadDefinition.x1; geometry[g + 1] = quad.quadDefinition.y1; geometry[g + 2] = quad.quadDefinition.z1;
            geometry[g + 3] = quad.quadDefinition.x2; geometry[g + 4] = quad.quadDefinition.y2; geometry[g + 5] = quad.quadDefinition.z2;
            geometry[g + 6] = quad.quadDefinition.x3; geometry[g + 7] = quad.quadDefinition.y3; geometry[g + 8] = quad.quadDefinition.z3;
            geometry[g + 9] = quad.quadDefinition.x4; geometry[g + 10] = quad.quadDefinition.y4; geometry[g + 11] = quad.quadDefinition.z4;
            final int u = i * 4;
            uv[u] = quad.u1; uv[u + 1] = quad.v1; uv[u + 2] = quad.u2; uv[u + 3] = quad.v2;
            colors[i] = quad.color;
            final boolean interior = quad.renderType == QueuedRenderLayer.INTERIOR || quad.renderType == QueuedRenderLayer.INTERIOR_TRANSLUCENT;
            lights[i] = quad.lightOverride != -1 ? quad.lightOverride : interior ? IGui.MAX_LIGHT_INTERIOR : light;
            directions[i] = quad.normalOverride != null ? quad.normalOverride : facing;
        }
        MainRenderer.scheduleRender(first.textureId, false, first.renderType,
                (poseStack, vertexConsumer, offset) -> {
            try {
                        for (int i = 0; i < n; i++) {
                            final int g = i * 12, u = i * 4;
                            drawOne(poseStack, vertexConsumer, offset, snapshots[i],
                                    geometry[g], geometry[g + 1], geometry[g + 2],
                                    geometry[g + 3], geometry[g + 4], geometry[g + 5],
                                    geometry[g + 6], geometry[g + 7], geometry[g + 8],
                                    geometry[g + 9], geometry[g + 10], geometry[g + 11],
                                    uv[u], uv[u + 1], uv[u + 2], uv[u + 3],
                                    directions[i], colors[i], lights[i]);
                        }
        
            } finally {
                data.release(n);
            }        });
    }


    /** Reusable per-batch payload: arrays are pooled on the render thread and
     *  returned at the end of the scheduled callback (steady state zero
     *  allocation, address the review-6 B1 GC regression). A callback that a
     *  cancelled render frame drops simply lets its holder be collected. */
    private static final class BatchData {
        StoredMatrixTransformations[] snapshots = new StoredMatrixTransformations[0];
        float[] geometry = new float[0];
        float[] uv = new float[0];
        int[] colors = new int[0];
        int[] lights = new int[0];
        Direction[] directions = new Direction[0];

        void ensure(int n) {
            if (snapshots.length < n) snapshots = new StoredMatrixTransformations[grow(snapshots.length, n)];
            if (geometry.length < n * 12) geometry = new float[grow(geometry.length, n * 12)];
            if (uv.length < n * 4) uv = new float[grow(uv.length, n * 4)];
            if (colors.length < n) colors = new int[grow(colors.length, n)];
            if (lights.length < n) lights = new int[grow(lights.length, n)];
            if (directions.length < n) directions = new Direction[grow(directions.length, n)];
        }

        private static int grow(int current, int needed) {
            return Math.max(needed, Math.max(8, current * 2));
        }

        void release(int n) {
            for (int i = 0; i < n; i++) {
                snapshots[i] = null;
                directions[i] = null;
            }
            final ArrayDeque<BatchData> pool = BATCH_POOL.get();
            if (pool.size() < 16) pool.offerFirst(this);
        }
    }

    private static final ThreadLocal<ArrayDeque<BatchData>> BATCH_POOL =
            ThreadLocal.withInitial(ArrayDeque::new);

    private static BatchData acquireBatch(int n) {
        final ArrayDeque<BatchData> pool = BATCH_POOL.get();
        final BatchData data = pool.pollFirst();
        final BatchData out = data == null ? new BatchData() : data;
        out.ensure(n);
        return out;
    }
    private void prepareGrouped(Level world, StoredMatrixTransformations snapshot, Direction facing, int light) {
        super.run(world, snapshot, facing, light);
    }


    @Override
    public void validate() {
        if(!this.quadDefinition.isValid()) {
            throw new IllegalStateException("Quad definition must have the position of the 4 vertices specified!");
        }
    }

    public static class QuadDefinition {
        private float x1;
        private float y1;
        private float z1;

        private float x2;
        private float y2;
        private float z2;

        private float x3;
        private float y3;
        private float z3;

        private float x4;
        private float y4;
        private float z4;

        private boolean pair1Initialized;
        private boolean pair2Initialized;
        private boolean pair3Initialized;
        private boolean pair4Initialized;

        public QuadDefinition() {
        }

        public void setPair1(ScriptVector3f pos) {
            this.x1 = pos.x();
            this.y1 = pos.y();
            this.z1 = pos.z();
            pair1Initialized = true;
        }

        public void setPair2(ScriptVector3f pos) {
            this.x2 = pos.x();
            this.y2 = pos.y();
            this.z2 = pos.z();
            pair2Initialized = true;
        }

        public void setPair3(ScriptVector3f pos) {
            this.x3 = pos.x();
            this.y3 = pos.y();
            this.z3 = pos.z();
            pair3Initialized = true;
        }

        public void setPair4(ScriptVector3f pos) {
            this.x4 = pos.x();
            this.y4 = pos.y();
            this.z4 = pos.z();
            pair4Initialized = true;
        }

        public boolean isValid() {
            return pair1Initialized && pair2Initialized && pair3Initialized && pair4Initialized;
        }
    }
}
