package io.swerr.structurecodex.client.preview;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.SectionBufferBuilder;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import io.swerr.structurecodex.StructureCodex;
import io.swerr.structurecodex.preview.StructurePreviewData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.util.LinkedHashMap;
import java.util.Map;

public final class PreviewMesh implements AutoCloseable {

    public record Batch(ChunkSectionLayer layer, SectionPos section) {
    }

    private final Map<Batch, MeshData> meshes;
    private final Map<Batch, ByteBufferBuilder> allocators;
    private final Vec3i size;

    private PreviewMesh(Map<Batch, MeshData> meshes,
                        Map<Batch, ByteBufferBuilder> allocators,
                        Vec3i size) {
        this.meshes = meshes;
        this.allocators = allocators;
        this.size = size;
    }

    public Map<Batch, MeshData> meshes() {
        return meshes;
    }

    public Vec3i size() {
        return size;
    }

    public boolean isEmpty() {
        return meshes.isEmpty();
    }

    public static PreviewMesh build(PreviewLevel level, StructurePreviewData data) {
        Minecraft minecraft = Minecraft.getInstance();
        ModelManager modelManager = minecraft.getModelManager();
        BlockStateModelSet models = modelManager.getBlockStateModelSet();
        ModelBlockRenderer blockRenderer = new ModelBlockRenderer(false, true, minecraft.getBlockColors());
        FluidRenderer fluidRenderer = new FluidRenderer(modelManager.getFluidStateModelSet());

        Map<Batch, ByteBufferBuilder> allocators = new LinkedHashMap<>();
        Map<Batch, SectionBufferBuilder> builders = new LinkedHashMap<>();

        // Terrain vertices use section-local coordinates, including those emitted by FluidRenderer.
        for (StructurePreviewData.PlacedBlock block : data.blocks()) {
            BlockPos pos = block.pos();
            BlockState state = block.state();
            SectionPos section = SectionPos.of(pos);

            FluidState fluid = state.getFluidState();
            if (!fluid.isEmpty()) {
                try {
                    FluidRenderer.Output fluidOutput = (layer, x, y, z, quad, color, brightness, light) ->
                            builderFor(new Batch(layer, section), allocators, builders)
                                    .addFluidQuad(x, y, z, quad, color, brightness, light);
                    fluidRenderer.tesselate(level, pos, fluidOutput, state, fluid);
                } catch (Exception exception) {
                    StructureCodex.LOGGER.debug("Skipped a fluid while meshing the preview", exception);
                }
            }

            if (state.getRenderShape() != RenderShape.MODEL) {
                continue;
            }
            BlockStateModel model = models.get(state);
            if (model == null) {
                continue;
            }
            try {
                BlockQuadOutput blockOutput = (x, y, z, quad, instance) ->
                        builderFor(new Batch(quad.materialInfo().layer(), section), allocators, builders)
                                .addQuad(x, y, z, quad, instance);
                blockRenderer.tesselateBlock(blockOutput, pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15,
                        level, pos, state, model, state.getSeed(pos));
            } catch (Exception exception) {
                StructureCodex.LOGGER.debug("Skipped a block while meshing the preview", exception);
            }
        }

        Map<Batch, MeshData> meshes = new LinkedHashMap<>();
        for (Map.Entry<Batch, SectionBufferBuilder> entry : builders.entrySet()) {
            try {
                MeshData mesh = entry.getValue().build();
                if (mesh != null) {
                    meshes.put(entry.getKey(), mesh);
                }
            } catch (Exception exception) {
                StructureCodex.LOGGER.warn("Could not build the preview mesh for {}", entry.getKey(), exception);
            }
        }

        return new PreviewMesh(meshes, allocators, data.size());
    }

    private static SectionBufferBuilder builderFor(Batch batch,
                                                   Map<Batch, ByteBufferBuilder> allocators,
                                                   Map<Batch, SectionBufferBuilder> builders) {
        return builders.computeIfAbsent(batch, key -> new SectionBufferBuilder(
                allocators.computeIfAbsent(key, k -> new ByteBufferBuilder(16384)),
                PrimitiveTopology.QUADS, key.layer()));
    }

    @Override
    public void close() {
        meshes.values().forEach(MeshData::close);
        meshes.clear();
        allocators.values().forEach(ByteBufferBuilder::close);
        allocators.clear();
    }
}
