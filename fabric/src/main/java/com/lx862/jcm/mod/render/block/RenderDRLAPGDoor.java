package com.lx862.jcm.mod.render.block;

import com.lx862.jcm.mod.block.entity.APGDoorDRLBlockEntity;
import com.lx862.jcm.mod.config.JCMClientConfig;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.mtr.block.BlockAPGGlass;
import org.mtr.block.BlockAPGGlassEnd;
import org.mtr.block.BlockPSDAPGDoorBase;
import org.mtr.block.IBlock;
import org.mtr.block.TripleHorizontalBlock;
import org.mtr.block.IBlock;

import org.mtr.render.BlockEntityRendererExtension;
import org.mtr.render.MainRenderer;
import org.mtr.render.QueuedRenderLayer;
import org.mtr.render.StoredMatrixTransformations;
import org.mtr.tool.Drawing;

import java.util.function.Consumer;

/**
 * DRL APG door renderer, ported to the MTR 4.1 render pipeline. The
 * 4.0-era mapping-layer EntityModel/ModelPart wrappers are replaced by the
 * same vanilla-ModelPart pattern MTR 4.1's own RenderPSDAPGDoor uses.
 */
public class RenderDRLAPGDoor<T extends APGDoorDRLBlockEntity> extends BlockEntityRendererExtension<T> {

    private static final ResourceLocation TEXTURE_APG_DOOR_LIGHT_OFF = ResourceLocation.fromNamespaceAndPath("mtr", "textures/block/apg_door_light_off.png");
    private static final ResourceLocation TEXTURE_APG_DOOR_LIGHT_ON = ResourceLocation.fromNamespaceAndPath("mtr", "textures/block/apg_door_light_on.png");
    /* The four door panels live under assets/jsblock/textures/block/psdapg/drlapg/
       (the layout main's RenderDRLAPGDoor already uses). This file referenced
       jsblock:textures/block/apg_door_1_*.png, which has never existed in the
       jar — every panel failed to load ("Failed to load texture:
       jsblock:textures/block/apg_door_1_top_right.png" in the log) and the
       DRL APG fell through to its block/stone placeholder model. */
    private static final ResourceLocation TEXTURE_APG_DOOR_TOP_LEFT = ResourceLocation.fromNamespaceAndPath("jsblock", "textures/block/psdapg/drlapg/apg_door_top_left.png");
    private static final ResourceLocation TEXTURE_APG_DOOR_TOP_RIGHT = ResourceLocation.fromNamespaceAndPath("jsblock", "textures/block/psdapg/drlapg/apg_door_top_right.png");
    private static final ResourceLocation TEXTURE_APG_DOOR_BOTTOM_LEFT = ResourceLocation.fromNamespaceAndPath("jsblock", "textures/block/psdapg/drlapg/apg_door_bottom_left.png");
    private static final ResourceLocation TEXTURE_APG_DOOR_BOTTOM_RIGHT = ResourceLocation.fromNamespaceAndPath("jsblock", "textures/block/psdapg/drlapg/apg_door_bottom_right.png");
    /* No dedicated lock badge exists in either JCM or MTR 4.1; reuse MTR's
       APG light-off plate (the 6x6 badge model tints it) instead of pointing at
       a missing file. */
    private static final ResourceLocation TEXTURE_APG_DOOR_LOCKED = ResourceLocation.fromNamespaceAndPath("mtr", "textures/block/apg_door_light_off.png");

    private static ResourceLocation drlapgDoorTexture(boolean half, boolean side) {
        if (half) return side ? TEXTURE_APG_DOOR_TOP_RIGHT : TEXTURE_APG_DOOR_TOP_LEFT;
        return side ? TEXTURE_APG_DOOR_BOTTOM_RIGHT : TEXTURE_APG_DOOR_BOTTOM_LEFT;
    }

    private final int type;

    private static final ModelPart MODEL_APG_TOP = createSingleCube(34, 9, 0, 15, 1, 16, 8, 1);
    private static final ModelPart MODEL_APG_BOTTOM = createModelPart(parent -> {
        createModelPartData(parent, "part0", 0, 0, -8, -16, -7, 16, 16, 1, 0, 0, 0, 0, 0, 0, 0);
        createModelPartData(parent, "part1", 0, 17, -8, -6, -8, 16, 6, 1, 0, 0, 0, 0, 0, 0, 0);
        /* The former part2 was a 45-degree bottom skirt (UV 0,24): its 16x2
           box maps onto a 1.5-unit strip in the DRL texture, leaving a
           transparent quarter of an out-of-place grey wedge hanging off the
           door. MTR 4.1's own RenderPSDAPGDoor removed the same skirt for the
           same reason; the door body (part0) and mid panel (part1) suffice. */
    }, 34, 27);
    private static final ModelPart MODEL_APG_LIGHT = createModelPart(parent -> {
        /* JCM's DRL APG door is a half-height door with its own 8x texture
           layout (upstream JCM 4.0 ModelAPGDoorLight lights sit at y=-2 /
           -2.05). The previous numbers (-9 / -9.05) were copied from MTR's
           full-height APG door and hung the indicator 7/16 of a block too low. */
        createModelPartData(parent, "part0", 0, 4, -0.5F, -2, -7, 1, 1, 3, 0.05F, 0, 0, 0, 0, 0, 0);
        createModelPartData(parent, "part1", 0, 0, -0.5F, 0.05F, -3.05F, 1, 1, 3, 0.05F, 0, -2.05F, -4.95F, 0.3927F, 0, 0);
    }, 8, 8);
    private static final ModelPart MODEL_APG_DOOR_LOCKED = createSingleCube(6, 6, 5, 17, 1, 6, 6, 0);

    public RenderDRLAPGDoor(BlockEntityRendererProvider.Context dispatcher, int type) {
        this.type = type;
    }

    @Override
    public void render(T entity, PoseStack matrixStack, MultiBufferSource vertexConsumerProvider, ClientLevel clientWorld, LocalPlayer clientPlayer, float tickDelta, int light, int overlay) {
        final Level world = entity.getLevel();
        if (world == null) {
            return;
        }
        /* The door value/tick state only advances here (MTR's own
           RenderPSDAPGDoor ticks first as well): without it getDoorValue()
           stayed 0 — panels never slid and the close-door indicator (open > 0)
           never lit up. */
        entity.tick(tickDelta);

        final BlockPos blockPos = entity.getBlockPos();
        /* Ticked above so the animation keeps running while culled; fails
           open when no culling frame is active. */
        if (!org.mtr.render.BlockEntityRenderCulling.isVisible(clientWorld, blockPos, 2)) {
            return;
        }
        final Direction facing = IBlock.getStatePropertySafe(world, blockPos, com.lx862.jcm.mod.data.BlockProperties.FACING);
        final boolean side = IBlock.getStatePropertySafe(world, blockPos, IBlock.SIDE) == IBlock.EnumSide.RIGHT;
        final boolean half = IBlock.getStatePropertySafe(world, blockPos, IBlock.HALF) == IBlock.DoubleBlockHalf.UPPER;
        final boolean unlocked = IBlock.getStatePropertySafe(world, blockPos, BlockPSDAPGDoorBase.UNLOCKED);
        final double open = Math.min(entity.getDoorValue(), type >= 3 ? 0.75F : 1);

        final StoredMatrixTransformations storedMatrixTransformations = new StoredMatrixTransformations(0.5 + blockPos.getX(), blockPos.getY(), 0.5 + blockPos.getZ());
        storedMatrixTransformations.add(matrixStackNew -> {
            Drawing.rotateYDegrees(matrixStackNew, -facing.toYRot());
            Drawing.rotateXDegrees(matrixStackNew, 180);
        });
        final StoredMatrixTransformations storedMatrixTransformationsLight = storedMatrixTransformations.copy();

        switch (type) {
            case 2:
                if (half) {
                    final Block block = world.getBlockState(blockPos.relative(side ? facing.getClockWise() : facing.getCounterClockWise())).getBlock();
                    if (block instanceof BlockAPGGlass || block instanceof BlockAPGGlassEnd) {
                        MainRenderer.scheduleRender(open > 0 ? TEXTURE_APG_DOOR_LIGHT_ON : TEXTURE_APG_DOOR_LIGHT_OFF, false, open > 0 ? QueuedRenderLayer.LIGHT_TRANSLUCENT : QueuedRenderLayer.EXTERIOR, (matrixStackNew, vertexConsumer, offset) -> {
                            storedMatrixTransformationsLight.transform(matrixStackNew, offset);
                            try {
                                matrixStackNew.translate(side ? -0.515625 : 0.515625, 0, 0);
                                matrixStackNew.scale(0.5F, 1, 1);
                                MODEL_APG_LIGHT.render(matrixStackNew, vertexConsumer, light, OverlayTexture.NO_OVERLAY);
                            } finally {
                                matrixStackNew.popPose(); /* transform() pushed — never leak the pose */
                            }
                        });
                    }
                }
                break;
        }

        storedMatrixTransformations.add(matrixStackNew -> matrixStackNew.translate(open * (side ? -1 : 1), 0, 0));

        switch (type) {
            case 2:
                MainRenderer.scheduleRender(drlapgDoorTexture(half, side), false, QueuedRenderLayer.EXTERIOR, (matrixStackNew, vertexConsumer, offset) -> {
                    storedMatrixTransformations.transform(matrixStackNew, offset);
                    try {
                        (half ? MODEL_APG_TOP : MODEL_APG_BOTTOM).render(matrixStackNew, vertexConsumer, light, OverlayTexture.NO_OVERLAY);
                    } finally {
                        matrixStackNew.popPose(); /* transform() pushed — never leak the pose */
                    }
                });
                if (half && !unlocked) {
                    MainRenderer.scheduleRender(TEXTURE_APG_DOOR_LOCKED, false, QueuedRenderLayer.EXTERIOR, (matrixStackNew, vertexConsumer, offset) -> {
                        storedMatrixTransformations.transform(matrixStackNew, offset);
                        try {
                            MODEL_APG_DOOR_LOCKED.render(matrixStackNew, vertexConsumer, light, OverlayTexture.NO_OVERLAY);
                        } finally {
                            matrixStackNew.popPose(); /* transform() pushed — never leak the pose */
                        }
                    });
                }
                break;
            case 4:
                if (IBlock.getStatePropertySafe(world, blockPos, TripleHorizontalBlock.CENTER)) {
                    break;
                }
                storedMatrixTransformations.add(matrixStackNew -> matrixStackNew.translate(side ? 0.5 : -0.5, 0, 0));
        }
    }

    @Override
    public boolean shouldRenderOffScreen(T blockEntity) {
        return true;
    }

    @Override
    public boolean shouldRender(T blockEntity, Vec3 position) {
        return true;
    }

    /* The same ModelPart factories MTR 4.1's RenderPSDAPGDoor uses, kept
       package-local here so the DRL door keeps rendering its textured cuboids
       through the vanilla part renderer. */
    private static ModelPart createSingleCube(int textureWidth, int textureHeight, int x, int y, int z, int sizeX, int sizeY, int sizeZ) {
        return createModelPart(parent -> createModelPartData(parent, "part", 0, 0, x - 8, y - 16, z - 8, sizeX, sizeY, sizeZ, 0, 0, 0, 0, 0, 0, 0), textureWidth, textureHeight);
    }

    private static ModelPart createModelPart(Consumer<PartDefinition> builder, int textureWidth, int textureHeight) {
        final net.minecraft.client.model.geom.builders.MeshDefinition modelData = new net.minecraft.client.model.geom.builders.MeshDefinition();
        builder.accept(modelData.getRoot());
        return net.minecraft.client.model.geom.builders.LayerDefinition.create(modelData, textureWidth, textureHeight).bakeRoot();
    }

    private static void createModelPartData(PartDefinition parent, String name, int textureX, int textureY, float offsetX, float offsetY, float offsetZ, float sizeX, float sizeY, float sizeZ, float dilation, float pivotX, float pivotY, float pivotZ, float rotateX, float rotateY, float rotateZ) {
        /* Vanilla stores ModelPart children in a NAME-KEYED map: every cube of a
           part must use a distinct child name, otherwise addOrReplaceChild
           silently discards all but the last cube (the DRL APG door bottom
           used to render as just its 2-pixel skirt — the 16x16 door body and
           the 16x6 mid panel vanished). */
        parent.addOrReplaceChild(name, CubeListBuilder.create()
                .texOffs(textureX, textureY)
                .addBox(offsetX, offsetY, offsetZ, sizeX, sizeY, sizeZ, new net.minecraft.client.model.geom.builders.CubeDeformation(dilation)),
                PartPose.offsetAndRotation(pivotX, pivotY, pivotZ, rotateX, rotateY, rotateZ));
    }
}
