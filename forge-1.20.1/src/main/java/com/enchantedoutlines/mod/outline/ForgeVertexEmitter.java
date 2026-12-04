package com.enchantedoutlines.mod.outline;

import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.texture.OverlayTexture;

/**
 * 1.20.1 顶点发射适配器。
 * <p>
 * 1.21.1 的 {@code addVertex(x,y,z,argb,u,v,overlay,light,nx,ny,nz)} 在 1.20.1 不存在；
 * 等价的 14 参默认方法为 {@code vertex(x,y,z,r,g,b,a,u,v,overlay,light,nx,ny,nz)}。
 * 描边各路径的 8 个发射点参数形状完全一致（固定 NO_OVERLAY / FULL_BRIGHT），
 * 因此统一收敛到本方法，避免逐点手写颜色拆分。
 */
final class ForgeVertexEmitter {

    private ForgeVertexEmitter() {
    }

    /**
     * 发射单个描边顶点。
     *
     * @param consumer 目标顶点缓冲
     * @param x X 坐标（已含 pose 变换）
     * @param y Y 坐标
     * @param z Z 坐标
     * @param argb 描边颜色（AARRGGBB）
     * @param u 纹理 U
     * @param v 纹理 V
     * @param overlay overlay 坐标
     * @param light 光照坐标
     * @param nx 法线 X
     * @param ny 法线 Y
     * @param nz 法线 Z
     */
    static void vertex(VertexConsumer consumer, float x, float y, float z, int argb,
                       float u, float v, int overlay, int light, float nx, float ny, float nz) {
        float a = ((argb >>> 24) & 0xFF) / 255.0f;
        float r = ((argb >> 16) & 0xFF) / 255.0f;
        float g = ((argb >> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        consumer.vertex(x, y, z, r, g, b, a, u, v, overlay, light, nx, ny, nz);
    }

    /**
     * 发射单个顶点（POSITION_COLOR_TEX 格式：仅位置/颜色/UV，无法线/光照）。
     * <p>
     * 供"纯色扁平描边"路径使用：原版 {@code position_color_tex} 程序是
     * 采样直出（无法线方向光调制、无光照贴图、无雾），颜色完全由
     * 烘焙进形状纹理的描边色决定，不会被明暗调制。
     *
     * @param consumer 目标顶点缓冲
     * @param x X 坐标（已含 pose 变换）
     * @param y Y 坐标
     * @param z Z 坐标
     * @param argb 描边颜色（AARRGGBB）
     * @param u 纹理 U
     * @param v 纹理 V
     */
    static void flat(VertexConsumer consumer, float x, float y, float z, int argb, float u, float v) {
        float a = ((argb >>> 24) & 0xFF) / 255.0f;
        float r = ((argb >> 16) & 0xFF) / 255.0f;
        float g = ((argb >> 8) & 0xFF) / 255.0f;
        float b = (argb & 0xFF) / 255.0f;
        consumer.vertex(x, y, z);
        consumer.color(r, g, b, a);
        consumer.uv(u, v);
        consumer.endVertex();
    }
}
