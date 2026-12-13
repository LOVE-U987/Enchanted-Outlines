package com.enchantedoutlines.mod.outline;

/**
 * cosmic 星空亮度图的 CPU 端移植(2026-12-06,与 avaritia-cosmic-pack 的
 * {@code outline.fsh} 同算法同参数)。
 * <p>
 * <b>用途</b>:光影(Iris)激活时,世界/手持描边走内置 emissive 兼容通道
 * (自定义 core shader 被 Iris 跳过,包内 GLSL 无法运行)—— 星空改为按帧
 * 预烘焙进形状纹理的 RGB 亮度图,顶点色(资源包 fallbackCycle 动画色)流动
 * 染色:输出 = 灰度亮度 × 顶点色 → 底色 = 暗版流动色、星符 = 亮版流动色。
 * 无光影时描边 shader 程序化生成彩色星空(忽略顶点色 RGB),本类不参与。
 * <p>
 * <b>帧语义(原版 mcmeta 帧跳变风格)</b>:原版 cosmic_0..4.png 的动画就是
 * 每帧整幅跳变(frametime 1~9 tick),非连续位移。本移植同样按帧跳变:
 * 帧数 {@link #FRAMES}=4,帧 f 的 v 偏移恰为 f×(2×mult+11) <b>整数行</b>
 * = 每层哈希周期 P=4×(2×mult+11) 行的 1/4 → 4 帧覆盖完整哈希周期,循环
 * 无缝;每帧星星布局整幅重排(观感 = 星星闪烁跳动,与原版一致)。
 * <p>
 * <b>线程与缓存</b>:仅在渲染线程烘焙时调用(经 shapeTexture 管线),纯函数
 * 无状态;算法参数与资源包 fsh 顶部的 #define 一一对应,两边同步改。
 */
final class Starfield {

    /** 帧数:4 帧覆盖每层哈希周期 P=4×(2×mult+11) 的整周期(P/4 = 2×mult+11 为整数)。 */
    static final int FRAMES = 4;

    /** 帧时长(毫秒):1.6s 完整循环,原版 mcmeta 风格的跳变节奏。 */
    static final long FRAME_MS = 400;

    /** 星尘层数(与 fsh STAR_LAYERS 一致)。 */
    private static final int LAYERS = 16;

    /**
     * 底色亮度(灰度):×顶点色 = 底色观感;星核为 1.0(对比 = 1/BASE)。
     * <p>
     * 2026-12-06 实机修复:原实现 {@code BASE + 0.28f * sum} 把 16 层累加直接
     * 钳到 1.0 —— 实测 16×16 烘焙纹理 <b>90% 像素 = 最亮</b>(avg 0.88),乘顶点色
     * 后等于<b>纯色描边</b>(光影下"没有粒子、纯色"的根因)。改为阈值化星核:
     * 只有 16 层叠加最厚的区域才到 1.0,其余保持底色 → 稀疏星点。
     */
    private static final float BASE = 0.70f;

    /** 星核阈值(累加强度,0..~5):超过才成星(实测调参,见 tools 沙盒统计)。 */
    private static final float THRESHOLD = 1.15f;

    /** 星核过渡宽度:越大星点边缘越软。 */
    private static final float WIDTH = 0.38f;

    /**
     * 逐帧底色呼吸系数(4 帧 = 1.6s 一次循环)。
     * <p>
     * Path B(光影)无法像 GPU 那样做逐像素连续动画,顶点色也只负责调色板循环;
     * 实测反馈"光影下没有脉动" → 让<b>底色亮度逐帧起伏</b>:帧切换时整体明暗随之
     * 呼吸,与星点跳变叠加出"活着"的观感(仍是 4 张预烘纹理,零额外开销)。
     */
    private static final float[] BREATHE = {1.00f, 0.93f, 0.86f, 0.93f};

    private Starfield() {
    }

    /**
     * 当前应使用的帧号(按墙钟,循环)。
     *
     * @param nowMs System.currentTimeMillis()
     * @return 帧号 [0, FRAMES)
     */
    static int frame(long nowMs) {
        return (int) ((nowMs / FRAME_MS) % FRAMES);
    }

    /**
     * 求物品贴图空间一点(u,v ∈ [0,1])的星空亮度(灰度 0..1)。
     * 与 fsh 主循环逐条对应:16 层 → 平铺坐标 → tile 哈希选符号/旋转 →
     * SDF 覆盖 → 配色亮度 × 深度权重累加。
     *
     * @param texU  物品贴图 U(0..1)
     * @param texV  物品贴图 V(0..1)
     * @param frame 帧号([0, FRAMES),调用方经 {@link #frame} 求得)
     * @return 灰度亮度 [BASE, 1.0]
     */
    static float brightness(float texU, float texV, int frame, float density, float starSize) {
        float sum = 0f;
        for (int i = 0; i < LAYERS; i++) {
            sum += layerContribution(i, texU, texV, frame, density, starSize);
        }
        float base = BASE * BREATHE[Math.floorMod(frame, BREATHE.length)];
        float star = Math.clamp((sum - THRESHOLD) / WIDTH, 0f, 1f);
        return base + (1f - base) * star;
    }

    /**
     * 单层贡献:层缩放/哈希/符号/旋转/翻转/配色亮度 × 深度权重 × 覆盖。
     *
     * @return 该层对本像素亮度的贡献(0 = 无星)
     */
    private static float layerContribution(int i, float texU, float texV, int frame, float density, float starSize) {
        int mult = LAYERS - i;
        int j = i + 7;
        float rand1 = (j * j * 4321 + j * 8) * 2.0f;
        int k = j + 1;
        float rand2 = (k * k * k * 239 + k * 37) * 3.6f;

        float scale = mult * 0.5f + 2.75f;
        // 帧 f 的 v 偏移 = f×(2×mult+11) 整数行(哈希周期 P=4×(2×mult+11) 的 1/4)
        float v = texV * scale * 0.6f + frame * (2 * mult + 11);
        float u = texU * scale;

        int tu = (int) Math.floor(u);
        int tv = (int) Math.floor(v);
        float lu = u - tu;
        float lv = v - tv;

        long tvHash = Integer.toUnsignedLong(tv) % (8L * mult + 44);
        long hit = ((1777541L * tu + 7649689L * tvHash
                + 361273L * (i + 31) + 1723609L) ^ 50943779L) & 0xFFFFFFFFL;
        // 命中率参数化:模数 = round(10/density)(density=0.30 → 33,与 fsh 一致)
        long modBase = Math.max(3L, Math.round(10.0 / density));
        int symbol = (int) (hit % modBase);
        if (symbol >= 10) {
            return 0f;
        }

        // tile 内 90° 步进旋转 + 翻转(与 fsh 逐字对应)
        long rot = (tu * 3L + tvHash * 7L + i * 5L + tu * tvHash * 13L) % 8;
        float[] np = rotateFlip(lu - 0.5f, lv - 0.5f, rot);

        float cov = coverage(np[0] + 0.5f, np[1] + 0.5f, symbol, starSize);
        if (cov <= 0f) {
            return 0f;
        }

        // 原版配色公式(v2 提亮版,与 fsh 一致)→ 亮度(等权近似)
        float cr = (mod(rand1, 29f) / 29f) * 0.30f + 0.55f;
        float cg = (mod(rand2, 35f) / 35f) * 0.35f + 0.68f;
        float cb = (mod(rand1, 17f) / 17f) * 0.25f + 0.78f;
        float luma = (cr + cg + cb) / 3f;

        float depth = 0.5f + 1.0f / mult;
        return cov * depth * luma;
    }

    /**
     * tile 内 90° 步进旋转 + 翻转(fsh rot/flip 语义,防 pow(0,0) UB 的安全整式)。
     *
     * @return {x, y},tile 中心系坐标
     */
    private static float[] rotateFlip(float px, float py, long rot) {
        if (rot >= 4) {
            px = -px;
            rot -= 4;
        }
        return switch ((int) rot) {
            case 1 -> new float[] {py, -px};
            case 2 -> new float[] {-px, -py};
            case 3 -> new float[] {-py, px};
            default -> new float[] {px, py};
        };
    }

    /**
     * 符号覆盖系数:有符号距离 → smoothstep 抗锯齿边缘(与 fsh 同款,sharp=0.05)。
     *
     * @return 0..1
     */
    private static float coverage(float px, float py, int symbol, float starSize) {
        float d = glyphSDF(px, py, symbol, starSize);
        float t = Math.clamp((d + 0.05f) / 0.1f, 0f, 1f);
        return 1f - t;
    }

    /**
     * 程序化符号 SDF(v2 尺寸,与 fsh glyphSDF 逐字对应)。
     *
     * @return 有符号距离(<0 在形内)
     */
    private static float glyphSDF(float px, float py, int symbol, float size) {
        // v2 基准半径全部乘 starSize(size=1.0 与 fsh v2 常数一致)
        float cx = px - 0.5f;
        float cy = py - 0.5f;
        float ax = Math.abs(cx);
        float ay = Math.abs(cy);
        float r = (float) Math.sqrt(cx * cx + cy * cy);
        return switch (symbol) {
            case 0 -> r - 0.28f * size;
            case 1 -> Math.abs(r - 0.38f * size) - 0.08f * size;
            case 2 -> (ax + ay) * 0.7071f - 0.42f * size;
            case 3 -> pow(ax) + pow(ay) - pow(0.50f * size);
            case 4 -> Math.min(Math.max(ax - 0.09f * size, ay - 0.40f * size),
                    Math.max(ay - 0.09f * size, ax - 0.40f * size));
            case 5 -> Math.max(ax * 0.866f + cy * 0.5f, -cy) - 0.30f * size;
            case 6 -> Math.abs(Math.max(ax, ay) - 0.34f * size) - 0.07f * size;
            case 7 -> Math.max((float) Math.hypot(cx - 0.08, cy + 0.03) - 0.34f * size,
                    -((float) Math.hypot(cx + 0.13, cy - 0.08) - 0.32f * size));
            case 8 -> {
                float dx = 0.7071f * (cx + cy);
                float dy = 0.7071f * (cy - cx);
                yield Math.min(pow(ax) + pow(ay) - pow(0.46f * size),
                        pow(Math.abs(dx)) + pow(Math.abs(dy)) - pow(0.38f * size));
            }
            default -> Math.max(ax - 0.40f * size, ay - 0.08f * size);
        };
    }

    /** 四角星核函数:|x|^0.45(fsh pow(ax,0.45) 的 Java 版)。 */
    private static float pow(float v) {
        return (float) Math.pow(v, 0.45);
    }

    /** GLSL mod 语义(x - y*floor(x/y),结果非负)。 */
    private static float mod(float x, float y) {
        return x - y * (float) Math.floor(x / y);
    }
}
