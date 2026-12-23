package appeng.client.render;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.EntityRenderPipelineVariant;
import net.minecraft.resources.Identifier;

import appeng.core.AppEng;

/**
 * Pipelines that support improved transparency (OIT) are exposed as functions from the {@link OitStage} (or null when
 * OIT is not active) to the pipeline, which is what {@link net.minecraft.client.renderer.rendertype.RenderSetup}
 * expects.
 */
public final class AERenderPipelines {

    private AERenderPipelines() {
    }

    private static final DepthStencilState BEHIND_DEPTH_TEST = new DepthStencilState(CompareOp.LESS_THAN, false);

    /**
     * Similar to translucent lines, but with inverted depth test. With OIT, only the parts of the lines hidden behind
     * other geometry are rendered as well.
     */
    public static final Function<@Nullable OitStage, RenderPipeline> LINES_BEHIND_BLOCK = oitAware(
            AppEng.makeId("lines_behind_block"),
            AERenderPipelines::linesBuilder,
            nonOit -> nonOit.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(BEHIND_DEPTH_TEST),
            null,
            AERenderPipelines::invertDepthTest);

    public static final RenderPipeline SPATIAL_SKYBOX = RenderPipeline
            .builder(RenderPipelines.GLOBALS_SNIPPET)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withLocation(AppEng.makeId("pipeline/spatial_skybox"))
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withColorTargetState(ColorTargetState.DEFAULT)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build();

    public static final RenderPipeline SPATIAL_SKYBOX_SPARKLES = RenderPipeline
            .builder(RenderPipelines.GLOBALS_SNIPPET)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withLocation(AppEng.makeId("pipeline/spatial_skybox_sparkles"))
            .withVertexShader("core/position_color")
            .withFragmentShader("core/position_color")
            .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE))
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build();

    public static final Function<@Nullable OitStage, RenderPipeline> AREA_OVERLAY_FACE = oitAware(
            AppEng.makeId("area_overlay_face"),
            () -> RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                    .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                    .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                    .withVertexShader("core/position_color")
                    .withFragmentShader("core/position_color")
                    .withCull(false)
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_NORMAL)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS),
            nonOit -> nonOit.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false)),
            null,
            null);

    /**
     * With OIT, the lines are blended additively, so they do not contribute to the transmittance.
     */
    public static final Function<@Nullable OitStage, RenderPipeline> AREA_OVERLAY_LINE = oitAware(
            AppEng.makeId("area_overlay_line"),
            AERenderPipelines::linesBuilder,
            nonOit -> nonOit.withDepthStencilState(DepthStencilState.DEFAULT)
                    .withColorTargetState(new ColorTargetState(BlendFunction.ADDITIVE)),
            oit -> oit.withShaderDefine("OIT_ADDITIVE"),
            null);

    /**
     * Like the non-OIT pipeline, the OIT pipelines only render the parts of the lines that are hidden behind other
     * geometry.
     */
    public static final Function<@Nullable OitStage, RenderPipeline> AREA_OVERLAY_LINE_OCCLUDED = oitAware(
            AppEng.makeId("area_overlay_line_occluded"),
            AERenderPipelines::linesBuilder,
            nonOit -> nonOit.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(BEHIND_DEPTH_TEST),
            null,
            AERenderPipelines::invertDepthTest);

    /**
     * Same as the entity "eyes" pipeline, which shader packs treat as emissive, but without blending since the LEDs are
     * opaque, and with a depth bias to stop the LEDs from z-fighting with the cell model right behind them.
     */
    // Fabric uses the vanilla entity pipeline factory; construct an emissive eyes variant with the
    // same shaders and vertex format, opaque color output, and the upstream LED depth bias.
    public static final RenderPipeline STORAGE_CELL_LEDS = makeLedPipeline();

    private static RenderPipeline makeLedPipeline() {
        var eyes = EntityRenderPipelineVariant.EYES;
        var ledVariant = new EntityRenderPipelineVariant("ae2_storage_cell_leds", ColorTargetState.DEFAULT,
                new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false, 1.0F, 10.0F),
                eyes.lighting(), false, eyes.hasOverlay(), eyes.hasAlphaCutout(), eyes.hasBackFaceCulling(),
                eyes.hasGlint(), eyes.isEmissive(), eyes.applyTextureMatrix(), eyes.dissolve(), eyes.additive());
        return RenderPipelines.entity(new RenderPipelines.EntityParameters(ledVariant, null));
    }

    public static final Function<@Nullable OitStage, RenderPipeline> LIGHTNING_FX = oitAware(
            AppEng.makeId("lightning_fx"),
            () -> RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                    .withVertexShader("core/particle")
                    .withFragmentShader("core/particle")
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
                    .withVertexBinding(0, DefaultVertexFormat.PARTICLE)
                    .withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withCull(false),
            nonOit -> nonOit.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                    .withDepthStencilState(DepthStencilState.DEFAULT)
                    .withBindGroupLayout(BindGroupLayouts.SAMPLER2),
            null,
            null,
            oitAccumulate -> oitAccumulate.withBindGroupLayout(BindGroupLayouts.SAMPLER2));

    /**
     * All pipelines that support OIT, for precompilation.
     */
    public static final java.util.List<Function<@Nullable OitStage, RenderPipeline>> OIT_AWARE_PIPELINES = java.util.List
            .of(LINES_BEHIND_BLOCK, AREA_OVERLAY_FACE, AREA_OVERLAY_LINE, AREA_OVERLAY_LINE_OCCLUDED, LIGHTNING_FX);

    /**
     * Mirrors the base of {@link RenderPipelines#lines}.
     */
    private static RenderPipeline.Builder linesBuilder() {
        return RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                .withVertexShader("core/rendertype_lines")
                .withFragmentShader("core/rendertype_lines")
                .withCull(false)
                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH)
                .withPrimitiveTopology(PrimitiveTopology.LINES);
    }

    private static void invertDepthTest(RenderPipeline.Builder builder) {
        builder.withDepthStencilState(BEHIND_DEPTH_TEST);
    }

    private static Function<@Nullable OitStage, RenderPipeline> oitAware(Identifier id,
            Supplier<RenderPipeline.Builder> base,
            Consumer<RenderPipeline.Builder> nonOitSetup,
            @Nullable Consumer<RenderPipeline.Builder> oitSetup,
            @Nullable Consumer<RenderPipeline.Builder> oitPostSetup) {
        return oitAware(id, base, nonOitSetup, oitSetup, oitPostSetup, null);
    }

    /**
     * @param oitSetup     Applied to all OIT pipelines before the stage-specific settings.
     * @param oitPostSetup Applied to all OIT pipelines after the stage-specific settings, i.e. to override the depth
     *                     test.
     */
    private static Function<@Nullable OitStage, RenderPipeline> oitAware(Identifier id,
            Supplier<RenderPipeline.Builder> base,
            Consumer<RenderPipeline.Builder> nonOitSetup,
            @Nullable Consumer<RenderPipeline.Builder> oitSetup,
            @Nullable Consumer<RenderPipeline.Builder> oitPostSetup,
            @Nullable Consumer<RenderPipeline.Builder> oitAccumulateSetup) {
        // Vanilla accepts a string cache key rather than a NeoForge identifier. Apply
        // the public OIT snippets directly to retain post-stage depth overrides.
        return stage -> RenderPipelines.dynamicPipeline(stage, id.toString(), pass -> {
            var builder = base.get();
            if (pass == null) {
                nonOitSetup.accept(builder);
            } else {
                if (oitSetup != null) oitSetup.accept(builder);
                switch (pass) {
                    case DEPTH_BOUNDS -> builder.withSnippet(RenderPipelines.OIT_DEPTH_BOUNDS_SNIPPET);
                    case TRANSMITTANCE -> builder.withSnippet(RenderPipelines.OIT_TRANSMITTANCE_SNIPPET);
                    case ACCUMULATE -> {
                        builder.withSnippet(RenderPipelines.OIT_ACCUMULATE_SNIPPET);
                        if (oitAccumulateSetup != null) oitAccumulateSetup.accept(builder);
                    }
                }
                if (oitPostSetup != null) oitPostSetup.accept(builder);
            }
            return builder.withLocation(AppEng.makeId("pipeline/" + id.getPath()
                    + (pass == null ? "" : "_" + pass.name().toLowerCase(java.util.Locale.ROOT)))).build();
        });
    }
}
