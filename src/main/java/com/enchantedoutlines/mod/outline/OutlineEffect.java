package com.enchantedoutlines.mod.outline;

import com.google.gson.JsonObject;

import net.minecraft.util.GsonHelper;

/**
 * 资源包声明式轮廓效果(2026-12-06,"完美支持着色器"框架一期)。
 * <p>
 * <b>动机(实机反馈)</b>:手写 GLSL + 无缝循环推导 + 双路径(自定义 shader /
 * 光影兼容)同步,制作一个效果包太慢太费神。效果系统把"效果"抽象为
 * JSON 声明 + 模组内置双实现 —— 包作者零 GLSL:
 * <ul>
 *   <li><b>无光影</b>:模组内置 outline.fsh 按 uniform 参数程序化渲染
 *       (palette 底色循环 + 星空),包声明即生效;</li>
 *   <li><b>光影(Iris)</b>:世界/手持描边走内置 emissive 兼容通道,模组按
 *       同参数烘焙星空亮度图帧(Starfield)+ 顶点色(palette 循环)流动染色
 *       —— 两路径自动同步,包作者不感知。</li>
 * </ul>
 * 高级包仍可覆盖 {@code outline.fsh}(自定义 GLSL,配合 Iris 强制应用 mixin)。
 * <p>
 * <b>schema</b>(outline_meta.json 全局 {@code "effect"} 对象;与
 * {@link OutlineDef} 的颜色字段同源):
 * <pre>{@code
 * "effect": {
 *   "mode": "cycle",                 // 颜色循环(同 OutlineDef)
 *   "colors": ["#6BCBFF", ...],      // 2~8 色 palette(顶点色流动 + GPU 底色)
 *   "period_ms": 20000,              // 循环周期
 *   "easing": "smooth",
 *   "star_density": 0.30,            // 星空 tile 命中率 0..1(默认 0.30)
 *   "star_size": 1.4,                // 星符尺寸倍率(默认 1.0 = v2 基准)
 *   "twinkle_s": 8.3                 // 闪烁周期秒(默认 8.33)
 * }
 * }</pre>
 *
 * @param colorCycle  palette 颜色循环(顶点色流动 + GPU 底色插值)
 * @param starDensity 星空 tile 命中率(0..1)
 * @param starSize    星符尺寸倍率
 * @param twinkleSec  闪烁周期(秒)
 */
public record OutlineEffect(OutlineDef colorCycle, float starDensity, float starSize, float twinkleSec) {

    /** 默认星空参数(与 avaritia-cosmic-pack v2 一致)。 */
    public static final float DEFAULT_DENSITY = 10f / 33f;
    public static final float DEFAULT_STAR_SIZE = 1.0f;
    public static final float DEFAULT_TWINKLE_SEC = 8.33f;

    /**
     * 从 JSON 解析效果声明。颜色部分复用 {@link OutlineDef#parse}(全套
     * 校验/插值/钳制语义);效果参数缺失回落默认值,越界钳制。
     *
     * @param json effect JSON 对象
     * @return 解析后的效果
     * @throws IllegalArgumentException 颜色部分不合法(调用方记录 warn 并跳过)
     */
    public static OutlineEffect parse(JsonObject json) {
        OutlineDef colorCycle = OutlineDef.parse(json);
        float density = clamp(json.has("star_density")
                ? GsonHelper.getAsFloat(json, "star_density") : DEFAULT_DENSITY, 0.05f, 0.5f);
        float size = clamp(json.has("star_size")
                ? GsonHelper.getAsFloat(json, "star_size") : DEFAULT_STAR_SIZE, 0.5f, 3.0f);
        float twinkle = clamp(json.has("twinkle_s")
                ? GsonHelper.getAsFloat(json, "twinkle_s") : DEFAULT_TWINKLE_SEC, 1.0f, 120.0f);
        return new OutlineEffect(colorCycle, density, size, twinkle);
    }

    /**
     * 标量钳制。
     *
     * @param v  原值
     * @param lo 下限
     * @param hi 上限
     * @return 钳制后的值
     */
    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
