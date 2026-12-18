package com.lx862.jcm.mod.block;

import com.lx862.jcm.mod.block.entity.PIDS1ABlockEntity;
import org.mtr.block.IBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import com.lx862.jcm.mod.registry.JCMRegistry;

public class PIDS1ABlock extends JCMPIDSBlock {

    public PIDS1ABlock(net.minecraft.world.level.block.state.BlockBehaviour.Properties settings) {
        /* Apply the PIDS 1A defaults to the registry-supplied properties
           instead of ignoring them. The 4.0 line used the no-arg constructor
           (createDefaultBlockSettings(true, state -> 5)); the port's factory
           passed the bare registry Properties and this constructor ignored
           them, so PIDS 1A lost its light level, strength, noOcclusion and
           push reaction — the "PIDS does not light up after placing" report.
           Building on the passed object keeps the 1.21.4 registry id. */
        super(settings
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)
                .strength(3.0F)
                .lightLevel(state -> 5)
                .noOcclusion());
    }

    public PIDS1ABlock() {
        super(JCMRegistry.createDefaultBlockSettings(true, (state) -> 5).noOcclusion());
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        VoxelShape shape1 = IBlock.getVoxelShapeByDirection(6, 0, 0, 10, 11, 16, IBlock.getStatePropertySafe(state, FACING));
        VoxelShape shape2 = IBlock.getVoxelShapeByDirection(7.5, 11, 12.5, 8.5, 16, 13.5, IBlock.getStatePropertySafe(state, FACING));
        return Shapes.or(shape1, shape2);
    }

    @Override
    public net.minecraft.world.level.block.entity.BlockEntity newBlockEntity(BlockPos blockPos, BlockState blockState) {
        return new PIDS1ABlockEntity(blockPos, blockState);
    }
}
