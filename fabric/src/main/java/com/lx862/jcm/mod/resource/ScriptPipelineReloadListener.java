package com.lx862.jcm.mod.resource;

import com.lx862.jcm.mod.registry.Events;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

/**
 * Fires the deferred JS/C++ script pipeline on every CLIENT resource reload.
 *
 * <p>Historically the trigger was only {@code CustomResourceLoaderMixin}'s TAIL
 * hook on MTR's own {@code CustomResourceLoader.reload()}. On Sinytra Connector
 * that hook is not reliable: Connector transforms/resolves Fabric mod classes
 * during its early scan, so {@code org.mtr.client.CustomResourceLoader} can be
 * loaded before JCM's mixin config is attached to it. The mixin then never
 * applies, {@code Events.onClientReloadResource()} is never called, and the
 * pipeline never runs — which looks exactly like "every script stopped
 * drawing" while nothing is logged as an error.
 *
 * <p>Minecraft's own reload listeners are loader-neutral and always run after
 * a client resource reload completes, so registering this listener is the
 * dependable trigger. {@link Events#onClientReloadResource()} only sets an
 * idempotent flag, so keeping the MTR hook as well is harmless (double
 * triggers collapse into one).
 */
public final class ScriptPipelineReloadListener extends SimplePreparableReloadListener<Void> {
    public static final ScriptPipelineReloadListener INSTANCE = new ScriptPipelineReloadListener();

    private ScriptPipelineReloadListener() {
    }

    @Override
    protected Void prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        return null;
    }

    @Override
    protected void apply(Void unused, ResourceManager resourceManager, ProfilerFiller profiler) {
        Events.onClientReloadResource();
    }
}
