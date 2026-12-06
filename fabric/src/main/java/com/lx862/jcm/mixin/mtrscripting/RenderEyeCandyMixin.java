package com.lx862.jcm.mixin.mtrscripting;

import com.lx862.mtrscripting.core.util.ScriptVector3f;
import com.lx862.mtrscripting.mod.resource.EyecandyResourceProvider;
import com.lx862.mtrscripting.mod.resource.MtrScriptingResourceManager;
import com.lx862.mtrscripting.mod.impl.mtr.MTRContentScripting;
import com.lx862.mtrscripting.mod.impl.mtr.eyecandy.EyeCandyScriptContext;
import com.lx862.mtrscripting.mod.impl.mtr.eyecandy.EyeCandyScriptInstance;
import com.lx862.mtrscripting.mod.impl.mtr.eyecandy.EyecandyBlockEntityWrapper;
import com.lx862.mtrscripting.core.primitive.ParsedScript;
import com.lx862.mtrscripting.core.primitive.UniqueKey;
import com.lx862.mtrscripting.core.primitive.ScriptInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import com.lx862.jcm.mod.render.GraphicsHolder;
import com.lx862.jcm.mod.render.EyeCandyTransformCache;
import org.mtr.block.BlockEyeCandy;
import org.mtr.block.IBlock;
import org.mtr.render.RenderEyeCandy;
import org.mtr.render.StoredMatrixTransformations;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.level.block.entity.BlockEntity;
import com.lx862.jcm.mod.extra.JCMPatchForMTR;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

@Mixin(value = RenderEyeCandy.class, remap = false)
public class RenderEyeCandyMixin {
    private static final Map<BlockEyeCandy.EyeCandyBlockEntity, EyeCandyTransformCache> TRANSFORMS = new WeakHashMap<>();

    private static StoredMatrixTransformations transformOf(BlockEyeCandy.EyeCandyBlockEntity blockEntity, Direction facing) {
        EyeCandyTransformCache cache = TRANSFORMS.get(blockEntity);
        if (cache == null) {
            cache = new EyeCandyTransformCache();
            TRANSFORMS.put(blockEntity, cache);
        }
        if (!cache.matches(blockEntity, facing)) {
            /* Rebuild swaps in a fresh anchored holder — safe even mid-frame:
               in-flight pooled snapshots copied the old consumers at acquire
               time and never alias this list. */
            cache.rebuild(blockEntity, facing);
        }
        return cache.transform;
    }

    @Inject(method = "render", at = @At(value = "INVOKE", target = "Lorg/mtr/block/BlockEyeCandy$EyeCandyBlockEntity;getModelId()Ljava/lang/String;"), cancellable = true)
    public void jsblock$executeAndRenderScript(BlockEyeCandy.EyeCandyBlockEntity blockEntity, PoseStack matrixStack, MultiBufferSource vertexConsumerProvider, ClientLevel clientWorld, LocalPlayer clientPlayer, float tickDelta, int light, int overlay, CallbackInfo ci) {
        Level world = blockEntity.getLevel();
        if(world == null) return;
        if(world.getBlockEntity(blockEntity.getBlockPos()) == null) return; // Cached BE can continue to render outside the render distance

        String eyecandyId = blockEntity.getModelId();
        EyecandyResourceProvider.EyecandyScriptConfiguration eyecandyScriptEntry = MtrScriptingResourceManager.eyecandy.getScriptEntry(eyecandyId);
        if(eyecandyScriptEntry == null) return;
        String nativeId=MtrScriptingResourceManager.eyecandy.getScriptEntryId(eyecandyId);
        if(com.lx862.jcm.nativeapi.NativeScriptManager.isLoaded(nativeId)) {
            Direction facing=IBlock.getStatePropertySafe(world,blockEntity.getBlockPos(),com.lx862.jcm.mod.data.BlockProperties.FACING);
            /* Cached base (rebuilt only on NBT change): invoke replays every
               draw call against pooled snapshots seeded from this base, so
               the cached instance serves directly as the replay root. */
            StoredMatrixTransformations transforms=transformOf(blockEntity, facing);
            /* Shadow-pass guard, the same discipline the JS branch below has:
               during the shader shadow phase the native script must NOT run
               again (no re-render, no context reset, no event consumption, no
               sounds, no texture uploads) — only the draw calls captured by
               the last main pass replay, so shadow-casting models keep their
               silhouette. */
            com.lx862.jcm.nativeapi.NativeContentDriver.eyecandy(nativeId,blockEntity,world,transforms,facing,light,JCMPatchForMTR.isRenderingShadow());
            if(MtrScriptingResourceManager.eyecandy.isScriptControlledRendering(eyecandyId)) ci.cancel();
            /* Yanyang: mixed entries (JS + C++ modules under one script id)
               keep running — the JS part below executes in addition to the
               native modules above; ci.cancel() only suppresses MTR's
               built-in model, not the rest of this injector. */
        }
        ParsedScript parsedScript = eyecandyScriptEntry.parsedScript();
        if(parsedScript == null) return; /* native-only entry: nothing left to drive */

        ScriptInstance<EyecandyBlockEntityWrapper> scriptInstance = MTRContentScripting.getScriptManager().getInstanceManager().getInstance(new UniqueKey("eyecandy", eyecandyId, blockEntity.getBlockPos().getX(), blockEntity.getBlockPos().getY(), blockEntity.getBlockPos().getZ()), () -> new EyeCandyScriptInstance(blockEntity, new EyeCandyScriptContext(blockEntity), parsedScript));
        if(!(scriptInstance instanceof EyeCandyScriptInstance)) return;

        if(MtrScriptingResourceManager.eyecandy.isScriptControlledRendering(eyecandyId)) {
            ci.cancel();
        }

        EyeCandyScriptInstance eyeCandyScriptInstance = (EyeCandyScriptInstance) scriptInstance;
        EyeCandyScriptContext eyeCandyScriptContext = (EyeCandyScriptContext)scriptInstance.getContextObject();

        if(!JCMPatchForMTR.isRenderingShadow()) {
            EyecandyBlockEntityWrapper eyecandyWrapper = new EyecandyBlockEntityWrapper(blockEntity);
            scriptInstance.setWrapperObject(eyecandyWrapper);
            scriptInstance.getScript().invokeRenderFunctions(scriptInstance, () -> {
                eyeCandyScriptInstance.updateRenderer(eyeCandyScriptContext.getRenderManager());
                eyeCandyScriptInstance.updateSound(eyeCandyScriptContext.getSoundManager());
                eyeCandyScriptContext.resetForNextRun();
            });
        }

        Direction facing = IBlock.getStatePropertySafe(blockEntity.getLevel(), blockEntity.getBlockPos(), com.lx862.jcm.mod.data.BlockProperties.FACING);

        /* Same cached base as the native path (see above). */
        StoredMatrixTransformations storedMatrixTransformations = transformOf(blockEntity, facing);

        eyeCandyScriptInstance.getRenderManager().invoke(world, storedMatrixTransformations, facing, light);
        eyeCandyScriptInstance.getSoundManager().invoke(world, new ScriptVector3f(blockEntity.getBlockPos()));
    }
}
