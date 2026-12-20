package com.lx862.jcm.entrypoint;

import com.lx862.jcm.mod.Constants;
import com.lx862.jcm.mod.JCMClient;
import com.lx862.jcm.mod.registry.Events;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

public class MainClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        JCMClient.initialize();
        /* Fabric-only: publishes the render-pass frustum used to cull native
           vehicle scripts (see FabricVehicleCulling / NativeCullFrustum). */
        com.lx862.jcm.mod.registry.SafeRegistration.run("Fabric vehicle culling", FabricVehicleCulling::init);
        /* Loader-neutral trigger for the deferred script pipeline. The MTR
           CustomResourceLoader TAIL mixin is not dependable under Sinytra
           Connector (MTR classes may be resolved before the mixin applies), so
           the client resource reload itself is the authoritative signal. */
        com.lx862.jcm.mod.registry.SafeRegistration.run("script pipeline reload listener", () ->
                ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new SimpleSynchronousResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return Constants.id("script_pipeline");
                    }

                    @Override
                    public void onResourceManagerReload(ResourceManager resourceManager) {
                        Events.onClientReloadResource();
                    }
                }));
    }
}
