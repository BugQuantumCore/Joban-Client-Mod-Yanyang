package com.lx862.jcm.mod.render.block;

import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.block.entity.ButterflyLightBlockEntity;
import com.lx862.jcm.mod.data.BlockProperties;
import com.lx862.jcm.mod.render.RenderHelper;
import org.mtr.core.operation.ArrivalResponse;
import org.mtr.core.tool.Utilities;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.LongImmutableList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import com.lx862.jcm.mod.render.GraphicsHolder;
import org.mtr.MTRClient;
import org.mtr.block.IBlock;
import org.mtr.data.ArrivalsCacheClient;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import org.mtr.render.MoreRenderLayers;

public class ButterflyLightRenderer extends JCMBlockEntityRenderer<ButterflyLightBlockEntity> {
    private static final ResourceLocation BUTTERFLY_LIGHT_TEXTURE = Constants.id("textures/block/butterfly_light_dotmatrix.png");

    public ButterflyLightRenderer(BlockEntityRendererProvider.Context dispatcher) {
        super(dispatcher);
    }

    @Override
    public void renderCurated(ButterflyLightBlockEntity blockEntity, GraphicsHolder graphicsHolder, Level world, BlockState state, BlockPos pos, float tickDelta, int light, int i1) {
        int startBlinkingSeconds = blockEntity.getStartBlinkingSeconds();
        Direction facing = IBlock.getStatePropertySafe(state, BlockProperties.FACING);

        /* Nearby platforms via the short-TTL cache (the findClosePlatform scan
           ran every frame); only the FIRST platform id is used, as before. */
        final LongImmutableList closestPlatforms = ClosePlatformCache.get(world, pos);
        if (closestPlatforms.isEmpty()) return;

        ObjectArrayList<ArrivalResponse> arrivals = ArrivalsCacheClient.INSTANCE.requestArrivals(LongImmutableList.of(closestPlatforms.getLong(0)));
        ArrivalResponse firstArrival = Utilities.getElement(arrivals, 0);
        if (firstArrival == null) return;

        boolean arrived = firstArrival.getArrival() - ArrivalsCacheClient.INSTANCE.getMillisOffset() <= System.currentTimeMillis();
        long dwellLeft = firstArrival.getDeparture() - ArrivalsCacheClient.INSTANCE.getMillisOffset() - System.currentTimeMillis();
        if (!arrived) return;

        long secondsLeft = dwellLeft / 1000;

        if(secondsLeft <= startBlinkingSeconds && MTRClient.getGameTick() % 40 > 20) {
            graphicsHolder.push();
            /* MTR 4.1 already pre-translates the stack to (0.5, 0, 0.5); the
               old 4.0 corner-origin (0.5, 0.5, 0.5) translate added here
               shifted the blinking quad half a block out. Preserve the same
               block-centre position with only the vertical centring. */
            graphicsHolder.translate(0, 0.5, 0);
            graphicsHolder.scale(1/16F, 1/16F, 1/16F);
            rotateToBlockDirection(graphicsHolder, blockEntity);
            graphicsHolder.rotateZDegrees(180);
            graphicsHolder.translate(-8, 3, -2.05);

            /* The light quad is written by IDrawing.drawTexture, which emits
               the FULL vertex format (pos/color/uv/overlay/light/normal).
               RenderType.beaconBeam uses the 3-element BEACON format — the
               mismatch made the butterfly light's blinking overlay draw
               nothing. MoreRenderLayers.getLight is the full-format layer
               every other JCM light quad (StaticSignalLightRenderer et al.)
               draws through. */
            graphicsHolder.createVertexConsumer(MoreRenderLayers.getLight(BUTTERFLY_LIGHT_TEXTURE, false));
            RenderHelper.drawTexture(graphicsHolder, 2, 0, 4, 12, 5, facing, ARGB_WHITE, MAX_RENDER_LIGHT);
            graphicsHolder.pop();
        }
    }
}
