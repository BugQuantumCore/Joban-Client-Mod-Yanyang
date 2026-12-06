package com.lx862.jcm.mixin;

import com.lx862.mtrscripting.mod.impl.mtr.server.DoorDirectionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.mtr.block.BlockPSDAPGDoorBase;
import org.mtr.block.PlatformHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Feeds the server-side door-direction memory whenever a world-API block
 * write touches a platform block or a PSD/APG door — directly, or by
 * replacing/removing one (that direction only runs for chunks the manager's
 * index says contain a route-served platform).
 *
 * <p><b>Why {@code LevelChunk.setBlockState} and not {@code Level.setBlock}:</b>
 * {@code Level.setBlock} has two overloads, {@code (pos, state, flags)} and
 * {@code (pos, state, flags, recursionLeft)}, and every world-API write ends
 * up in {@code LevelChunk.setBlockState(pos, state, isMoving)}, whose name is
 * unique. Under Sinytra Connector the mixture's reference map is rewritten a
 * second time (intermediary -> Mojang); for an <em>overloaded</em> name that
 * rewrite loses the descriptor, the selector then resolves by name only and
 * lands on the wrong overload, and the callback's argument list no longer
 * matches the target:
 * {@code InvalidInjectionException: Invalid descriptor ... Expected
 * (BlockPos, BlockState, int, CallbackInfoReturnable) but found
 * (BlockPos, BlockState, int, int, CallbackInfoReturnable)} — the client dies
 * during startup. A unique method name cannot resolve to the wrong member, so
 * this hook is immune to that failure mode and does not depend on the
 * descriptor surviving the rewrite at all.
 *
 * <p>Hooking the chunk also gives the replaced state for free:
 * {@code setBlockState} returns the state it replaced (or {@code null} when
 * nothing changed), so removal/replacement of a door is detected without an
 * extra world lookup.
 *
 * <p>Bulk editors that write chunk sections directly — Axiom's
 * set-block-buffer operations being the flagship example — bypass this hook;
 * {@code DoorHeightmapMixin} closes that gap at the heightmap convergence
 * point that all three write styles (world API, chunk API, section writers)
 * must pass.
 *
 * <p>The platform/PSD-APG test is deliberately inlined rather than factored
 * into a helper class: {@code com.lx862.jcm.mixin} is a mixin package
 * declared by the mixin configs, and Mixin refuses to load any plain class
 * living in such a package at runtime ({@code IllegalClassLoadError}), so
 * nothing but mixins may sit next to this file.
 */
@Mixin(LevelChunk.class)
public class DoorBlockChangeMixin {

    /* No descriptor on purpose: the name is unique in LevelChunk, so Mixin
       resolves it correctly even when the selector's descriptor is dropped by
       the Connector refmap rewrite (see the class comment). The third
       parameter is a boolean (isMoving), not the int flags of Level.setBlock —
       verified against the 1.21.1 and 1.21.4 javadoc. */
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void jsblock$trackDoorBlockChange(BlockPos pos, BlockState state, boolean isMoving, CallbackInfoReturnable<BlockState> cir) {
        if (!DoorDirectionManager.isServerThread()) return;
        final LevelChunk chunk = (LevelChunk) (Object) this;
        final Level world = chunk.getLevel();
        if (!(world instanceof ServerLevel)) return;

        final Object newBlock = state.getBlock();
        if (newBlock instanceof PlatformHelper || newBlock instanceof BlockPSDAPGDoorBase) {
            DoorDirectionManager.onDoorBlockChange(world, pos.getX(), pos.getY(), pos.getZ());
            return;
        }

        if (!DoorDirectionManager.chunkMayContainPlatforms(world, pos.getX() >> 4, pos.getZ() >> 4)) return;
        final BlockState replacedState = cir.getReturnValue();
        if (replacedState == null) return;
        final Object replacedBlock = replacedState.getBlock();
        if (replacedBlock instanceof PlatformHelper || replacedBlock instanceof BlockPSDAPGDoorBase) {
            DoorDirectionManager.onDoorBlockChange(world, pos.getX(), pos.getY(), pos.getZ());
        }
    }
}
