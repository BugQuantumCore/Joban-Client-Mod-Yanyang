package com.lx862.jcm.mod.block.base;

import com.lx862.jcm.mod.util.BlockUtil;
import org.mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
#if MC_VERSION == "12104"
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.util.RandomSource;
#endif

/**
 * Cheap way for a horizontal multi block, with 2 same block facing each other.
 */
public abstract class Horizontal2MirroredBlock extends DirectionalBlock {
    public Horizontal2MirroredBlock(BlockBehaviour.Properties settings) {
        super(settings);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        /* The player's HORIZONTAL facing, not the nearest looking direction:
           the latter is UP/DOWN while looking at the floor or ceiling, and
           FACING is BlockStateProperties.HORIZONTAL_FACING — setting UP/DOWN
           on it throws IllegalArgumentException ("Cannot set property facing
           to up on Block{mtr:pids_1a}") and crashes the client the moment a
           two-block PIDS is placed while looking down (the 2026-12 report).
           This also matches the 4.0 line, which used the player facing. */
        Direction placeDirection = ctx.getHorizontalDirection().getOpposite();
        if (!BlockUtil.isReplacable(ctx.getLevel(), ctx.getClickedPos(), placeDirection, ctx, 2)) return null;
        BlockState superState = super.getStateForPlacement(ctx);
        return superState == null ? null : superState.setValue(FACING, placeDirection);
    }

    @Override
    public void setPlacedBy(Level world, BlockPos pos, BlockState state, LivingEntity placer, ItemStack itemStack) {
        if(world.isClientSide()) return;

        Direction facing = IBlock.getStatePropertySafe(state, FACING);
        world.setBlock(pos.relative(facing), state.setValue(FACING, facing.getOpposite()), 3, 3);
    }

    @Override
    public BlockState playerWillDestroy(Level world, BlockPos breakPos, BlockState breakState, Player player) {
        breakWithoutDropIfCreative(world, breakPos, breakState, player, this, this::getLootDropPos);
        return super.playerWillDestroy(world, breakPos, breakState, player);
    }

    @Override
    #if MC_VERSION == "12104"
public BlockState updateShape(BlockState state, LevelReader world, ScheduledTickAccess tickView, BlockPos pos, Direction direction, BlockPos neighborPos, BlockState neighborState, RandomSource random) {
#else
public BlockState updateShape(BlockState state, Direction direction, BlockState neighborState, LevelAccessor world, BlockPos pos, BlockPos neighborPos) {
#endif
        if(IBlock.getStatePropertySafe(state, FACING) == direction && !(neighborState.is(this))) {
            return Blocks.AIR.defaultBlockState();
        }
        return state;
    }

    @Override
    public BlockPos[] getAllPos(BlockState state, LevelAccessor world, BlockPos pos) {
        Direction facing = IBlock.getStatePropertySafe(state, FACING);
        BlockPos otherPos = pos.relative(facing);
        return new BlockPos[]{ pos, otherPos };
    }

    public BlockPos getLootDropPos(BlockState state, BlockPos pos) {
        Direction facing = IBlock.getStatePropertySafe(state, FACING);
        if(facing == Direction.EAST || facing == Direction.NORTH) return pos;
        return pos.relative(facing);
    }
}