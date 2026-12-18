package com.lx862.jcm.mod.block.base;

import com.lx862.jcm.mod.data.BlockProperties;
import com.lx862.jcm.mod.render.HolderBase;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.Property;

public abstract class DirectionalBlock extends JCMBlock {
    // EnumProperty<Direction> works on 1.21.1 (DirectionProperty subclass)
    // and 1.21.4 (DirectionProperty removed) alike.
    public static final EnumProperty<Direction> FACING = BlockProperties.FACING;

    public DirectionalBlock(BlockBehaviour.Properties settings) {
        super(settings);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    public void addBlockProperties(List<Property<?>> properties) {
        super.addBlockProperties(properties);
        properties.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState superState = super.getStateForPlacement(ctx);
        if(superState == null) return null;
        /* HORIZONTAL_FACING: use the player's horizontal facing directly.
           getNearestLookingDirection() is UP/DOWN when looking at the floor
           or ceiling; from2DDataValue(-1) silently mapped that to EAST
           (positive modulo on the 2D value), which put every directional
           block on the wrong wall when placed while looking down. */
        return superState.setValue(FACING, ctx.getHorizontalDirection());
    }
}
