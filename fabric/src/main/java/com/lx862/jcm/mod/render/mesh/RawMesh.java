package com.lx862.jcm.mod.render.mesh;

import com.lx862.jcm.mod.util.JCMLogger;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.model.NewOptimizedModelGroup;
import org.mtr.model.StoredVertexData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
/**
 * Script-facing mesh data (vertices + faces + material). Mutation methods
 * are carried over verbatim from the legacy 4.0-era pipeline so existing
 * JS/C++ scripts keep working; uploading now goes through the MTR 4.1
 * {@link NewOptimizedModelGroup} batched-model path instead of the removed
 * custom VertexArray pipeline.
 */
public final class RawMesh {

        public final MaterialProperties materialProperties;
        public final List<Vertex> vertices = new ArrayList<>();
        public final List<Face> faces = new ArrayList<>();

        public RawMesh(MaterialProperties materialProperties) {
                this.materialProperties = materialProperties;
        }

        public RawMesh(ShaderType shaderType, RawMesh rawMesh) {
                if (rawMesh.materialProperties.shaderType == ShaderType.CUTOUT) {
                        materialProperties = new MaterialProperties(shaderType, rawMesh.materialProperties.getTexture(), rawMesh.materialProperties.color);
                } else {
                        materialProperties = rawMesh.materialProperties;
                }
                rawMesh.vertices.forEach(vertex -> vertices.add(new Vertex(vertex)));
                rawMesh.faces.forEach(face -> faces.add(new Face(face)));
        }

        public void append(RawMesh nextMesh) {
                if (nextMesh == this) {
                        final IllegalStateException e = new IllegalStateException("Mesh self-appending");
                        JCMLogger.error("RawMesh error", e);
                        throw e;
                }
                final int vertOffset = vertices.size();
                vertices.addAll(nextMesh.vertices);
                nextMesh.faces.forEach(face -> {
                        final Face newFace = new Face(face);
                        for (int i = 0; i < newFace.vertices.length; i++) {
                                newFace.vertices[i] += vertOffset;
                        }
                        faces.add(newFace);
                });
        }

        public void clear() {
                vertices.clear();
                faces.clear();
        }

        public void addVertex(Vertex vertex) {
                vertices.add(vertex);
                if (vertices.size() % 4 == 0) {
                        faces.add(new Face(IntStream.range(vertices.size() - 4, vertices.size()).toArray()));
                }
        }

        public boolean hasFaces() {
                return !faces.isEmpty();
        }

        public void validateVertexIndex() {
                for (final Face face : faces) {
                        for (final int vertexIndex : face.vertices) {
                                if (vertexIndex < 0 || vertexIndex >= vertices.size()) {
                                        final IndexOutOfBoundsException e = new IndexOutOfBoundsException(String.format("RawMesh contains invalid vertex index %s (should be 0 to %s)", vertexIndex, vertices.size() - 1));
                                        JCMLogger.error("RawMesh error", e);
                                        throw e;
                                }
                        }
                }
        }

        public void triangulate() {
                final List<Face> newFaces = new ArrayList<>();
                faces.forEach(face -> newFaces.addAll(Face.triangulate(face.vertices)));
                faces.clear();
                faces.addAll(newFaces);
        }

        /**
         * Removes duplicate vertices and faces from the mesh.
         */
        public void distinct() {
                final List<Vertex> distinctVertices = new ArrayList<>(vertices.size());
                final Map<Vertex, Integer> verticesLookup = new HashMap<>(vertices.size());
                final List<Face> distinctFaces = new ArrayList<>(faces.size());

                faces.forEach(face -> {
                        for (int i = 0; i < face.vertices.length; i++) {
                                final Vertex vertex = vertices.get(face.vertices[i]);
                                final int newIndex;
                                if (verticesLookup.containsKey(vertex)) {
                                        newIndex = verticesLookup.get(vertex);
                                } else {
                                        distinctVertices.add(vertex);
                                        newIndex = distinctVertices.size() - 1;
                                        verticesLookup.put(vertex, newIndex);
                                }
                                face.vertices[i] = newIndex;
                        }
                        distinctFaces.add(face);
                });

                vertices.clear();
                vertices.addAll(distinctVertices);
                faces.clear();
                faces.addAll(distinctFaces);
        }

        /**
         * Generates normals for vertices without a normal vector. Produces duplicate vertices.
         */
        public void generateNormals() {
                final List<Vertex> newVertices = new ArrayList<>(vertices.size());
                faces.forEach(face -> {
                        if (face.vertices.length >= 3) {
                                final int i0 = face.vertices[0];
                                final int i1 = face.vertices[1];
                                final int i2 = face.vertices[2];
                                final double ax = vertices.get(i1).position.x - vertices.get(i0).position.x;
                                final double ay = vertices.get(i1).position.y - vertices.get(i0).position.y;
                                final double az = vertices.get(i1).position.z - vertices.get(i0).position.z;
                                final double bx = vertices.get(i2).position.x - vertices.get(i0).position.x;
                                final double by = vertices.get(i2).position.y - vertices.get(i0).position.y;
                                final double bz = vertices.get(i2).position.z - vertices.get(i0).position.z;
                                final double nx = ay * bz - az * by;
                                final double ny = az * bx - ax * bz;
                                final double nz = ax * by - ay * bx;
                                final double t1 = nx * nx + ny * ny + nz * nz;
                                if (t1 != 0) {
                                        double t2 = 1 / Math.sqrt(t1);
                                        final float mx = (float) (nx * t2);
                                        final float my = (float) (ny * t2);
                                        final float mz = (float) (nz * t2);
                                        for (int j = 0; j < face.vertices.length; j++) {
                                                final Vertex newVertex = new Vertex(vertices.get(face.vertices[j]));
                                                if (vectorIsZero(newVertex.normal)) {
                                                        newVertex.normal = new Vector3f(mx, my, mz);
                                                }
                                                newVertices.add(newVertex);
                                                face.vertices[j] = newVertices.size() - 1;
                                        }
                                } else {
                                        for (int i = 0; i < face.vertices.length; i++) {
                                                final Vertex newVertex = new Vertex(vertices.get(face.vertices[i]));
                                                if (vectorIsZero(vertices.get(face.vertices[i]).normal)) {
                                                        newVertex.normal = new Vector3f(0, 1, 0);
                                                }
                                                newVertices.add(newVertex);
                                                face.vertices[i] = newVertices.size() - 1;
                                        }
                                }
                        }
                });
                vertices.clear();
                vertices.addAll(newVertices);
        }

        /**
         * Double-sided script model emission (2026-11-22, the "scripts load,
         * replay, queue — but nothing displays on plain OpenGL" fix).
         *
         * <p>Script quad winding has never been validated against backface
         * culling: the MTR 4.0-era pipeline these scripts were authored
         * against rendered through its own VertexArray with no cull, and the
         * Vulkan-family backends that rendered this same geometry correctly
         * (native C++ mesh recorder, Beryl/Radiance captured pipelines) do
         * not cull these layers either. MTR 4.1's plain-GL drains, however,
         * draw through {@code RenderType.entityCutout}-family layers with
         * CULL enabled — a pack-defined quad wound the other way is culled
         * to invisibility on BOTH the raw-VAO path (pre-build.121) and the
         * buffered scheduleRender path (build.121): everything in the
         * pipeline logs green (uploads landed, textures registered, 200+
         * scheduled draws per session) yet not one script pixel appears.
         * Emitting every triangle twice (forward + reversed winding, normal
         * negated on the reversed copy) makes script models render from
         * both sides on every backend, at the cost of doubling a handful of
         * LCD-quad vertices. Escape hatch:
         * {@code -Djsblock.doubleSidedScriptModels=false}.</p>
         */
        private static final boolean DOUBLE_SIDED = !"false".equalsIgnoreCase(
                        System.getProperty("jsblock.doubleSidedScriptModels", "true"));

        /** Diag surface for the model-draw-path breadcrumb (see OptimizedModelWrapper). */
        static boolean isDoubleSidedEmission() {
                return DOUBLE_SIDED;
        }

        /**
         * Adds this mesh to a {@link NewOptimizedModelGroup} batch bucket, and
         * mirrors the same (stage, texture) bucket into {@code bufferedVertices}
         * so the uploading {@link RawModel} can retain the raw vertex lists for
         * the buffered draw path (see {@link OptimizedModelWrapper}).
         *
         * <p><b>Coordinates are stored AS-IS.</b> Every producer
         * of {@link Vertex} data already applies its own axis convention at
         * build time: {@link com.lx862.mtrscripting.core.util.model.RawMeshBuilderJS#vertex}
         * negates y/z for the legacy script-space → MTR-model-space conversion,
         * {@link ModelResourceLoader} stores raw OBJ coordinates exactly like
         * MTR's own {@code ObjModelLoader#writeVertex}, and
         * {@link StoredVertexData#write} negates for the ModelPart path. This
         * upload must NOT negate again: the y/z flip added by the 4.1 port
         * single-flipped pack OBJ models and double-flipped script-built
         * quads out of their legacy placement.</p>
         *
         * <p><b>Correction (2026-11-27):</b> the 2026-11-22 diagnosis named
         * this double flip "the root cause of scripts invisible on every
         * backend" — the user's follow-up log (build.124, with the flip fixed)
         * showed the same total invisibility, so that diagnosis was wrong or
         * at best partial. The actual root cause is the QUADS-mode mismatch
         * documented on {@link OptimizedModelWrapper}: these retained
         * TRIANGLES streams were replayed into QUADS-mode scheduled buffers
         * and regrouped into 4-vertex chunks. The AS-IS coordinate storage
         * itself remains correct (it matches every producer's convention and
         * MTR's own OBJ loader).</p>
         *
         * <p>Vertices are emitted through the {@link Face} index list, fan
         * triangulated (see {@link Face#triangulate}) — the group is built with
         * {@code VertexFormat.Mode.TRIANGLES}, so a raw vertex stream would draw
         * only the first triangle of every quad face. The builder
         * (RawMeshBuilderJS) already stores triangulated faces; the fan keeps
         * defensively-correct behaviour for meshes assembled through other
         * paths (e.g. quad faces from {@link #addVertex}).</p>
         */
        public void upload(NewOptimizedModelGroup newOptimizedModelGroup, org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap<org.mtr.resource.RenderStage, org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap<net.minecraft.resources.ResourceLocation, ObjectArrayList<StoredVertexData>>> bufferedVertices) {
                distinct();

                final int materialColor = materialProperties.color == null ? 0xFFFFFFFF : materialProperties.color;
                final ObjectArrayList<StoredVertexData> storedVertexDataList = new ObjectArrayList<>();
                for (final Face face : faces) {
                        for (final Face triangle : Face.triangulate(face.vertices)) {
                                appendTriangle(storedVertexDataList, triangle, materialColor, false);
                                if (DOUBLE_SIDED) {
                                        appendTriangle(storedVertexDataList, triangle, materialColor, true);
                                }
                        }
                }
                newOptimizedModelGroup.add(materialProperties.shaderType.toRenderStage(), materialProperties.getTexture(), list -> list.addAll(storedVertexDataList), null);
                if (!storedVertexDataList.isEmpty()) {
                        final org.mtr.resource.RenderStage renderStage = materialProperties.shaderType.toRenderStage();
                        bufferedVertices
                                        .computeIfAbsent(renderStage, key -> new org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap<>())
                                        .computeIfAbsent(materialProperties.getTexture(), key -> new ObjectArrayList<>())
                                        .addAll(storedVertexDataList);
                }
        }

        /**
         * Emits one triangle of a fan-triangulated face into the stored-vertex
         * list. {@code reversed} emits the same triangle with opposite winding
         * (0, 2, 1) and negated normals — the double-sided copy that survives
         * {@code RenderType} backface culling regardless of the pack's quad
         * winding convention (see {@link #DOUBLE_SIDED}).
         *
         * <p>Positions and normals are written AS the producer stored them —
         * see the {@link #upload} javadoc for why no axis conversion may happen
         * here.</p>
         */
        private void appendTriangle(ObjectArrayList<StoredVertexData> sink, Face triangle, int materialColor, boolean reversed) {
                final int count = triangle.vertices.length;
                for (int i = 0; i < count; i++) {
                        final int vertexIndex = triangle.vertices[reversed ? count - 1 - i : i];
                        final Vertex vertex = vertices.get(vertexIndex);
                        sink.add(new StoredVertexData(
                                        vertex.position.x,
                                        vertex.position.y,
                                        vertex.position.z,
                                        new java.awt.Color(vertex.color == 0 ? materialColor : vertex.color, true),
                                        vertex.u,
                                        vertex.v,
                                        (vertex.normal == null ? 0 : vertex.normal.x) * (reversed ? -1 : 1),
                                        (vertex.normal == null ? 0 : vertex.normal.y) * (reversed ? -1 : 1),
                                        (vertex.normal == null ? 0 : vertex.normal.z) * (reversed ? -1 : 1)
                        ));
                }
        }

        public void applyMatrix(Matrix4f matrix4f) {
                vertices.forEach(vertex -> {
                        vertex.position = transformPosition(matrix4f, vertex.position);
                        vertex.normal = transformDirection(matrix4f, vertex.normal);
                });
        }

        public void applyTranslation(float x, float y, float z) {
                vertices.forEach(vertex -> vertex.position.add(x, y, z));
        }

        public void applyRotation(Vector3f axis, float angle) {
                vertices.forEach(vertex -> {
                        vertex.position.rotateAxis((float) Math.toRadians(angle), axis.x, axis.y, axis.z);
                        if (vertex.normal != null) {
                                vertex.normal.rotateAxis((float) Math.toRadians(angle), axis.x, axis.y, axis.z);
                        }
                });
        }

        public void applyScale(float x, float y, float z) {
                /* A zero scale collapses the geometry; 1/0 = Infinity feeds
                   sqrt(...) below and turns every normal into NaN, which then
                   renders as garbage/too-dark faces. Skip the normal
                   re-normalisation for a degenerate axis but still apply the
                   position scale. */
                final boolean degenerate = x == 0f || y == 0f || z == 0f;
                final float rx = 1 / x;
                final float ry = 1 / y;
                final float rz = 1 / z;
                final float rx2 = rx * rx;
                final float ry2 = ry * ry;
                final float rz2 = rz * rz;
                final boolean reverse = x * y * z < 0;
                vertices.forEach(vertex -> {
                        vertex.position.mul(x, y, z);
                        if (vertex.normal == null || degenerate) {
                                return;
                        }
                        final float nx2 = vertex.normal.x * vertex.normal.x;
                        final float ny2 = vertex.normal.y * vertex.normal.y;
                        final float nz2 = vertex.normal.z * vertex.normal.z;
                        final float u1 = nx2 * rx2 + ny2 * ry2 + nz2 * rz2;
                        if (u1 != 0) {
                                float u2 = (float) Math.sqrt((nx2 + ny2 + nz2) / u1);
                                vertex.normal.mul(rx * u2, ry * u2, rz * u2);
                        }
                });

                if (reverse) {
                        faces.forEach(Face::flip);
                }
        }

        public void applyMirror(boolean vx, boolean vy, boolean vz, boolean nx, boolean ny, boolean nz) {
                vertices.forEach(vertex -> {
                        vertex.position.mul(vx ? -1 : 1, vy ? -1 : 1, vz ? -1 : 1);
                        if (vertex.normal != null) {
                                vertex.normal.mul(nx ? -1 : 1, ny ? -1 : 1, nz ? -1 : 1);
                        }
                });

                int numFlips = 0;
                if (vx) {
                        numFlips++;
                }
                if (vy) {
                        numFlips++;
                }
                if (vz) {
                        numFlips++;
                }

                if (numFlips % 2 != 0) {
                        faces.forEach(Face::flip);
                }
        }

        public void applyUVMirror(boolean u, boolean v) {
                vertices.forEach(vertex -> {
                        if (u) {
                                vertex.u = 1 - vertex.u;
                        }
                        if (v) {
                                vertex.v = 1 - vertex.v;
                        }
                });
        }

        public void applyShear(Vector3f dir, Vector3f shear, float ratio) {
                vertices.forEach(vertex -> {
                        final float n1 = ratio * (dir.x * vertex.position.x + dir.y * vertex.position.y + dir.z * vertex.position.z);
                        vertex.position.add(new Vector3f(shear).mul(n1));
                        if (!vectorIsZero(vertex.normal)) {
                                final float n2 = ratio * (shear.x * vertex.normal.x + shear.y * vertex.normal.y + shear.z * vertex.normal.z);
                                vertex.normal.add(new Vector3f(dir).mul(-n2));
                                vertex.normal.normalize();
                        }
                });
        }

        private static Vector3f transformPosition(Matrix4f matrix4f, Vector3f vector3f) {
                return new Vector3f(vector3f).mulPosition(matrix4f);
        }

        private static Vector3f transformDirection(Matrix4f matrix4f, Vector3f vector3f) {
                return vector3f == null ? null : new Vector3f(vector3f).mulDirection(matrix4f);
        }

        private static boolean vectorIsZero(Vector3f vector3f) {
                return vector3f == null || vector3f.x == 0 && vector3f.y == 0 && vector3f.z == 0;
        }
}
