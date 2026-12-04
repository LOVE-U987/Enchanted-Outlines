package com.enchantedoutlines.mod.outline;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.texture.TextureAtlas;

/**
 * 1.20.1 渲染状态分片替身。
 * <p>
 * 1.20.1 的 {@code RenderStateShard} 常量是 {@code protected}（Forge 的
 * accesstransformer 只开放了嵌套类与 7 参 {@code RenderType.create}，没有开放常量字段），
 * 因此这里按原版语义逐项重建等价分片，供 {@code RenderType.CompositeState} 使用。
 * <p>
 * 语义必须与 1.21.1 引用原版常量时一致（铁律 3：描边形状/覆盖语义不得改变）：
 * 半透明混合、无剔除、LEQUAL 深度、只写颜色、光照/overlay 开关均按原版值复刻。
 */
final class ForgeRenderStates {

    /** 半透明混合：与 1.20.1 原版 {@code TRANSLUCENT_TRANSPARENCY} 完全一致。 */
    static final RenderStateShard.TransparencyStateShard TRANSLUCENT_TRANSPARENCY =
            new RenderStateShard.TransparencyStateShard("translucent_transparency", () -> {
                RenderSystem.enableBlend();
                RenderSystem.blendFuncSeparate(
                        GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                        GlStateManager.SourceFactor.ONE,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }, () -> {
                RenderSystem.disableBlend();
                RenderSystem.defaultBlendFunc();
            });

    /** 不剔除背面。 */
    static final RenderStateShard.CullStateShard NO_CULL = new RenderStateShard.CullStateShard(false);

    /** LEQUAL 深度测试（GL 常量 515）。 */
    static final RenderStateShard.DepthTestStateShard LEQUAL_DEPTH_TEST =
            new RenderStateShard.DepthTestStateShard("lequal", 515);

    /** 只写颜色，不写深度（描边壳先画、本体后覆盖）。 */
    static final RenderStateShard.WriteMaskStateShard COLOR_WRITE =
            new RenderStateShard.WriteMaskStateShard(true, false);

    /** 关闭光照贴图。 */
    static final RenderStateShard.LightmapStateShard NO_LIGHTMAP =
            new RenderStateShard.LightmapStateShard(false);

    /** 启用光照贴图。 */
    static final RenderStateShard.LightmapStateShard LIGHTMAP =
            new RenderStateShard.LightmapStateShard(true);

    /** 启用 overlay（受伤闪红等）。 */
    static final RenderStateShard.OverlayStateShard OVERLAY =
            new RenderStateShard.OverlayStateShard(true);

    /** 方块图集纹理（等价 1.20.1 的 BLOCK_SHEET）。 */
    static final RenderStateShard.TextureStateShard BLOCK_SHEET =
            new RenderStateShard.TextureStateShard(TextureAtlas.LOCATION_BLOCKS, false, false);

    /** 原版发光半透明实体 shader（光影兼容路径）。 */
    static final RenderStateShard.ShaderStateShard RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER =
            new RenderStateShard.ShaderStateShard(GameRenderer::getRendertypeEntityTranslucentEmissiveShader);

    private ForgeRenderStates() {
    }
}
