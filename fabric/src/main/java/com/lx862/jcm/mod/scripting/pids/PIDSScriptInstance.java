package com.lx862.jcm.mod.scripting.pids;

import com.lx862.jcm.mod.block.entity.PIDSBlockEntity;
import com.lx862.jcm.mod.util.JCMLogger;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.core.integration.MinecraftClientWrapper;
import com.lx862.mtrscripting.core.util.ScriptVector3f;
import com.lx862.mtrscripting.core.util.render.ScriptRenderManager;
import com.lx862.mtrscripting.core.util.sound.ScriptSoundManager;
import com.lx862.mtrscripting.core.primitive.ParsedScript;
import com.lx862.mtrscripting.core.primitive.ScriptInstance;
import com.lx862.mtrscripting.mod.gui.hud.SortableScriptInstance;
import net.minecraft.client.Minecraft;

import java.util.Objects;

@ApiInternal
public class PIDSScriptInstance extends ScriptInstance<PIDSWrapper> implements SortableScriptInstance {
    private final PIDSBlockEntity blockEntity;
    private ScriptSoundManager soundManager;
    private ScriptRenderManager renderManager;

    public PIDSScriptInstance(PIDSBlockEntity blockEntity, ParsedScript script) {
        super(new PIDSScriptContext(blockEntity.getPresetId()), script);
        this.blockEntity = blockEntity;
        this.soundManager = new ScriptSoundManager();
        this.renderManager = new ScriptRenderManager();
    }

    public void saveRenderCalls(ScriptRenderManager renderManager) {
        /* Swap, not copy: the old line allocated a new manager plus a full
           list copy per scripted PIDS per frame. */
        this.renderManager.takeFrom(renderManager);
    }

    public void saveSoundCalls(ScriptSoundManager soundManager) {
        this.soundManager.takeFrom(soundManager);
    }

    public ScriptSoundManager getSoundManager() {
        return this.soundManager;
    }

    public ScriptRenderManager getRenderManager() {
        return this.renderManager;
    }

    public boolean shouldInvalidate() {
        /* A broken block entity keeps its Level field, but a chunk unload
           can clear it; the old unguarded getLevel() NPE'd the client tick
           (and every instance sweep after a PIDS was broken and replaced).
           Treat a detached/removed block entity as invalid. */
        net.minecraft.world.level.Level level = blockEntity.getLevel();
        boolean beRemoved = level == null || blockEntity.isRemoved()
                || level.getBlockEntity(blockEntity.getBlockPos()) == null;
        boolean presetChanged = !Objects.equals(blockEntity.getPresetId(), getContextObject().getName());
        boolean notInGame = Minecraft.getInstance().level == null;
        boolean shouldInvalidate = notInGame || beRemoved || presetChanged;
        return shouldInvalidate;
    }

    @Override
    public int getSortScore() {
        return (int)(MinecraftClientWrapper.localPlayer().pos().distance(new ScriptVector3f(blockEntity.getBlockPos())) * 1000);
    }
}
