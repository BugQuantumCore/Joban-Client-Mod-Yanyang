package com.lx862.mtrscripting.core.util.model;

import com.lx862.jcm.mixin.mtrscripting.RawMeshAccessor;
import com.lx862.mtrscripting.core.annotation.ApiInternal;
import com.lx862.mtrscripting.core.util.ScriptVector3f;
import com.lx862.mtrscripting.mod.util.JSUtil;
import net.minecraft.resources.ResourceLocation;
import com.lx862.jcm.mod.render.mesh.MaterialProperties;
import com.lx862.jcm.mod.render.mesh.ShaderType;
import com.lx862.jcm.mod.render.mesh.RawMesh;
import com.lx862.jcm.mod.render.mesh.RawModel;
import org.mtr.resource.RenderStage;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class RawModelJS {
    public final RawModel rawModel;
    public String renderType;
    /**
     * Source location tag for scripts (jsblock API compatibility).
     *
     * <p>Packs commonly tag a loaded/copy-modified model with the resource
     * location it was loaded from (e.g.
     * {@code model.sourceLocation = "mtr:k9ka/models/body.obj"}) — on a
     * build without this member Rhino's {@code NativeJavaObject.put} fails
     * with
     * {@code EvaluatorException: RawModelJS has no public instance field or
     * method named "sourceLocation"}, which aborts the whole vehicle
     * script's parse and takes every scripted element of that pack with it
     * (real-world report: K9KA pack, body.js line 13). The value is purely
     * script-side bookkeeping as far as this engine is concerned — it is
     * stored, echoed back to scripts and carried through copies, and never
     * interpreted.</p>
     */
    public String sourceLocation;

    public RawModelJS() {
        this.rawModel = new RawModel();
        this.renderType = "EXTERIOR";
    }

    @ApiInternal
    public RawModelJS(RawModel model) {
        this.rawModel = model;
    }

    public void append(RawModelJS other) {
        this.rawModel.append(other.rawModel);
    }

    public void append(RawMesh mesh) {
        this.rawModel.append(mesh);
    }

    public void applyTranslation(float x, float y, float z) {
        this.rawModel.applyTranslation(x, -y, -z);
    }

    public void applyRotation(ScriptVector3f vector3f, float angle) {
        this.rawModel.applyRotation(vector3f.rawVector3f(), angle);
    }

    public void applyScale(float x, float y, float z) {
        this.rawModel.applyScale(x, y, z);
    }

    public void applyMirror(boolean x, boolean y, boolean z) {
        this.rawModel.applyMirror(x, y, z, x, y, z);
    }

    public void applyMirror(boolean x, boolean y, boolean z, boolean nx, boolean ny, boolean nz) {
        this.rawModel.applyMirror(x, y, z, nx, ny, nz);
    }

    public void applyUVMirror(boolean u, boolean v) {
        this.rawModel.applyUVMirror(u, v);
    }

    public RawModelJS copy() {
        RawModel newModel = new RawModel();

        rawModel.iterateRawMeshList(f -> {
            RawMesh newMesh = new RawMesh(f.materialProperties.shaderType, f);
            newModel.append(newMesh);
        });

        final RawModelJS copy = new RawModelJS(newModel);
        copy.renderType = this.renderType;
        copy.sourceLocation = this.sourceLocation;
        return copy;
    }

    public RawModelJS copyForMaterialChanges() {
        RawModel newModel = new RawModel();
        List<RawMesh> meshes = new ArrayList<>();
        rawModel.iterateRawMeshList(f -> {
            MaterialProperties newProp = new MaterialProperties(f.materialProperties.shaderType, f.materialProperties.getTexture(), f.materialProperties.color);
            RawMesh newMesh = new RawMesh(newProp);
            /* Change the list reference */
            ((RawMeshAccessor)(Object)newMesh).setVertices(f.vertices);
            ((RawMeshAccessor)(Object)newMesh).setFaces(f.faces);

            newModel.append(newMesh);
        });

        final RawModelJS copy = new RawModelJS(newModel);
        copy.renderType = this.renderType;
        copy.sourceLocation = this.sourceLocation;
        return copy;
    }

    public void replaceTexture(String oldTexture, String newTexture) {
        replaceTexture(oldTexture, JSUtil.parseId(newTexture));
    }

    public void replaceTexture(String oldTexture, ResourceLocation newTexture) {
        rawModel.iterateRawMeshList(f -> {
            ResourceLocation id = f.materialProperties.getTexture();
            String oldPath = id.getPath();
            if (oldPath.substring(oldPath.lastIndexOf("/") + 1).equals(oldTexture)) {
                f.materialProperties.setTexture(newTexture);
            }
        });
    }

    public void triangulate() {
        this.rawModel.triangulate();
    }

    public void distinct() {
        this.rawModel.distinct();
    }

    public void generateNormals() {
        this.rawModel.generateNormals();
    }

    public void replaceAllTexture(String id) {
        replaceAllTexture(JSUtil.parseId(id));
    }

    public void replaceAllTexture(ResourceLocation id) {
        rawModel.iterateRawMeshList(f -> {
            f.materialProperties.setTexture(id);
        });
    }

    public void setAllRenderType(String renderType) {
        rawModel.iterateRawMeshList(rawMesh -> {
            MaterialProperties originalProp = rawMesh.materialProperties;
            ((RawMeshAccessor)(Object)rawMesh).setMaterialProperties(new MaterialProperties(ShaderType.fromRenderStage(stringToRenderStage(renderType)), originalProp.getTexture(), originalProp.color));
        });

        this.renderType = renderType;
    }

    @ApiInternal
    public static RenderStage stringToRenderStage(String s) {
        s = s
                .replace("exteriortranslucent", "interior_translucent")
                .replace("interiortranslucent", "interior_translucent")
                .replace("lighttranslucent", "always_on_light")
                .toUpperCase(Locale.ROOT);
        return RenderStage.valueOf(s);
    }
}