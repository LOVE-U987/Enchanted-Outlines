#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;
uniform float OutlineAlphaBoost;
uniform float OutlineCutout;
uniform float OutlineBlend;
// 世界描边写深度通道开关(1 = 世界描边 RenderType 写深度):透明像素必须丢弃,
// 否则整块 quad(扁平物品的矩形面片)都会写入深度,挡住后方几何/天空合成。
uniform float OutlineDepthWrite;
uniform float GameTime;

// 效果系统(2026-12-06,资源包 effect 声明 → uniform 参数化):
// EffectMode 0 = 关闭(下方原路径,行为与无效果时逐位一致);1 = 星空
// (palette 底色循环 + 程序化星符,参数见 OutlineEffect / EffectParams)。
// 光影兼容:同一 effect 声明由 CPU 端 Starfield 亮度图帧烘焙自动实现,
// 两路径参数同源(outline_meta.json),包作者零 GLSL。
uniform int EffectMode;
uniform vec4 EffectColor0;
uniform vec4 EffectColor1;
uniform vec4 EffectColor2;
uniform vec4 EffectColor3;
// x=星符命中率(0..1) y=星符尺寸倍率 z=闪烁周期(秒) w=palette 循环周期(tick)
uniform vec4 EffectParams;
// 极光虹灯 shader 参数(EffectMode=2):x=相位(0..1) y=空间展开圈数
uniform vec4 RainbowParams;

out vec4 fragColor;

in vec4 vertexColor;
in vec2 texCoord0;

// ==================== 效果系统:星空(effect mode=1) ====================
// 算法与 avaritia-cosmic-pack(无尽之剑复刻)一致:16 层平铺伪随机星符
// (tile 哈希/配色/深度权重取自 AvaritiaNeo cosmic.fsh),物品贴图空间映射,
// 漂移固定 4 倍基准(1/900 行/刻,哈希周期 P=16*scale,日循环无缝推导见包
// README / tools_sim)。palette 只提供底色与顶点色色调;星符配色为内置
// 粉白青系(与包 v2 一致)。

// 效果系统符号 SDF(尺寸倍率参数化)
float effectGlyphSDF(vec2 p, int symbol, float size) {
    vec2 c = p - 0.5;
    float ax = abs(c.x);
    float ay = abs(c.y);
    float r = length(c);
    float d;
    if (symbol == 0) {
        d = r - 0.28 * size;
    } else if (symbol == 1) {
        d = abs(r - 0.38 * size) - 0.08 * size;
    } else if (symbol == 2) {
        d = (ax + ay) * 0.7071 - 0.42 * size;
    } else if (symbol == 3) {
        d = pow(ax, 0.45) + pow(ay, 0.45) - pow(0.50 * size, 0.45);
    } else if (symbol == 4) {
        d = min(max(ax - 0.09 * size, ay - 0.40 * size), max(ay - 0.09 * size, ax - 0.40 * size));
    } else if (symbol == 5) {
        d = max(ax * 0.866 + c.y * 0.5, -c.y) - 0.30 * size;
    } else if (symbol == 6) {
        d = abs(max(ax, ay) - 0.34 * size) - 0.07 * size;
    } else if (symbol == 7) {
        d = max(length(c - vec2(0.08, -0.03)) - 0.34 * size,
                -(length(c - vec2(-0.13, 0.08)) - 0.32 * size));
    } else if (symbol == 8) {
        vec2 c45 = vec2(0.7071 * (c.x + c.y), 0.7071 * (c.y - c.x));
        d = min(pow(ax, 0.45) + pow(ay, 0.45) - pow(0.46 * size, 0.45),
                pow(abs(c45.x), 0.45) + pow(abs(c45.y), 0.45) - pow(0.38 * size, 0.45));
    } else {
        d = max(ax - 0.40 * size, ay - 0.08 * size);
    }
    return d;
}

// 星空颜色场(ticks = GameTime * 24000)
vec3 effectStarfield(float ticks) {
    float density = max(EffectParams.x, 0.05);
    float size = EffectParams.y;
    float rate = 1200.0 / max(EffectParams.z, 1.0);
    float period = max(EffectParams.w, 1.0);

    // 底色:palette 4 相色循环(smoothstep 插值)
    float phase = mod(ticks, period) / period;
    float p = phase * 4.0;
    float f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    int ci = int(floor(p));
    vec3 c1 = EffectColor0.rgb;
    vec3 c2 = EffectColor1.rgb;
    if (ci == 1) {
        c1 = EffectColor1.rgb;
        c2 = EffectColor2.rgb;
    } else if (ci == 2) {
        c1 = EffectColor2.rgb;
        c2 = EffectColor3.rgb;
    } else if (ci == 3) {
        c1 = EffectColor3.rgb;
        c2 = EffectColor0.rgb;
    }
    vec3 col = mix(c1, c2, f);

    for (int i = 0; i < 16; i++) {
        int mult = 16 - i;
        int j = i + 7;
        float rand1 = float(j * j * 4321 + j * 8) * 2.0;
        int k = j + 1;
        float rand2 = float(k * k * k * 239 + k * 37) * 3.6;
        float rand3 = rand1 * 347.4 + rand2 * 63.4;

        float scale = float(mult) * 0.5 + 2.75;
        float u = texCoord0.x * scale;
        float v = (texCoord0.y + ticks * (1.0 / 900.0)) * scale * 0.6;

        float tu = floor(u);
        float tv = floor(v);
        vec2 local = vec2(u - tu, v - tv);

        uint tvHash = uint(tv) % uint(8 * mult + 44);
        uint hit = (1777541u * uint(tu) + 7649689u * tvHash
                  + 361273u * uint(i + 31) + 1723609u) ^ 50943779u;
        uint symbol = hit % uint(max(3.0, floor(10.0 / density + 0.5)));

        if (symbol < 10u) {
            uint rot = (uint(tu) * 3u + tvHash * 7u + uint(i) * 5u
                      + uint(tu) * tvHash * 13u) % 8u;
            vec2 sp = local - 0.5;
            if (rot >= 4u) {
                sp.x = -sp.x;
                rot -= 4u;
            }
            if (rot == 1u) {
                sp = vec2(sp.y, -sp.x);
            } else if (rot == 2u) {
                sp = -sp;
            } else if (rot == 3u) {
                sp = vec2(-sp.y, sp.x);
            }

            float cov = 1.0 - smoothstep(-0.05, 0.05,
                                         effectGlyphSDF(sp + 0.5, int(symbol), size));

            // 星符配色(内置粉白青系,与 cosmic 包 v2 一致)
            float cr = (mod(rand1, 29.0) / 29.0) * 0.30 + 0.55;
            float cg = (mod(rand2, 35.0) / 35.0) * 0.35 + 0.68;
            float cb = (mod(rand1, 17.0) / 17.0) * 0.25 + 0.78;

            float depth = 0.5 + 1.0 / float(mult);
            float twinkle = 0.7 + 0.3 * sin(ticks * (6.2831853 / 24000.0) * rate
                                            + mod(rand3, 6.2831853));

            col += vec3(cr, cg, cb) * (cov * depth * twinkle);
        }
    }
    return clamp(col, 0.0, 1.0);
}

// ==================== 效果系统:极光虹灯(effect mode=2) ====================
// 关键点与 CPU 端 ColorResolver.RAINBOW_RING 逐值一致(GPU/CPU 同色):
// (u 位置, OKLCh 色相角度, OKLab L, 彩度 C)。品红→橙→金→黄绿(快掠)→薄荷→青
// →天蓝→靛蓝→紫→品红;L 拉平 0.685~0.72(整圈亮度均匀,不突然刺眼)。
const int RAINBOW_POINTS = 10;
const vec4 RAINBOW_RING[RAINBOW_POINTS] = vec4[RAINBOW_POINTS](
    vec4(0.00, -30.0, 0.700, 0.3140),
    vec4(0.10, 40.0, 0.715, 0.1751),
    vec4(0.16, 70.0, 0.720, 0.1482),
    vec4(0.20, 130.0, 0.700, 0.1696),
    vec4(0.28, 165.0, 0.700, 0.1399),
    vec4(0.42, 200.0, 0.700, 0.1131),
    vec4(0.56, 240.0, 0.690, 0.1581),
    vec4(0.70, 272.0, 0.685, 0.1656),
    vec4(0.85, 305.0, 0.690, 0.2053),
    vec4(1.00, 330.0, 0.700, 0.3140)
);

float rainbowLinToSrgb(float v) {
    v = max(v, 0.0);
    return v <= 0.0031308 ? v * 12.92 : 1.055 * pow(v, 1.0 / 2.4) - 0.055;
}

// OKLCh → sRGB;inGamut=false 表示超出 sRGB 色域(调用方降彩度重试)
vec3 rainbowOklchToRgb(float l, float c, float hueDeg, out bool inGamut) {
    float rad = radians(hueDeg);
    float a = c * cos(rad);
    float b = c * sin(rad);
    float ll = l + 0.3963377774 * a + 0.2158037573 * b;
    float mm = l - 0.1055613458 * a - 0.0638541728 * b;
    float ss = l - 0.0894841775 * a - 1.2914855480 * b;
    float lc = ll * ll * ll;
    float mc = mm * mm * mm;
    float sc = ss * ss * ss;
    float r = 4.0767416621 * lc - 3.3077115913 * mc + 0.2309699292 * sc;
    float g = -1.2684380046 * lc + 2.6097574011 * mc - 0.3413193965 * sc;
    float bl = -0.0041960863 * lc - 0.7034186147 * mc + 1.7076147010 * sc;
    inGamut = min(r, min(g, bl)) >= -0.0001 && max(r, max(g, bl)) <= 1.0001;
    return vec3(rainbowLinToSrgb(r), rainbowLinToSrgb(g), rainbowLinToSrgb(bl));
}

// 极光色环取色(u 自动回绕):关键点间线性插值 (hue, L, C),越色域降彩度重试
vec3 rainbowRing(float u) {
    u = fract(u);
    vec4 a = RAINBOW_RING[0];
    vec4 b = RAINBOW_RING[RAINBOW_POINTS - 1];
    for (int i = 0; i < RAINBOW_POINTS - 1; i++) {
        if (u <= RAINBOW_RING[i + 1].x) {
            a = RAINBOW_RING[i];
            b = RAINBOW_RING[i + 1];
            break;
        }
    }
    float t = (u - a.x) / (b.x - a.x);
    float hue = mix(a.y, b.y, t);
    float l = mix(a.z, b.z, t);
    float c = mix(a.w, b.w, t);
    bool ok = false;
    vec3 rgb = vec3(0.0);
    for (int i = 0; i < 6; i++) {
        rgb = rainbowOklchToRgb(l, c, hue, ok);
        if (ok) {
            return rgb;
        }
        c *= 0.90;
    }
    return rainbowOklchToRgb(l, 0.0, hue, ok);
}

void main() {
    vec4 texel = texture(Sampler0, texCoord0);
    // 描边核心:贴图 alpha 提供形状遮罩,alpha 经 vertexColor.a 与 boost 强化;
    // OutlineAlphaBoost > 1 时把边缘渐变 alpha 抬升为实心,让手持描边不透明
    float a = clamp(texel.a * vertexColor.a * OutlineAlphaBoost, 0.0, 1.0);
    // OutlineCutout > 0.5:硬切不透明模式(物品展示框等背景物体)。
    // 半透明混合下边缘渐变像素(alpha<1)即使 boost 后仍透出背景 → 硬切成实心。
    if (OutlineCutout > 0.5) {
        a = (a > 0.05) ? 1.0 : 0.0;
    }

    // 世界描边写深度时丢弃透明像素(GL 无 alpha test 状态,由 shader 完成):
    // OutlineDepthWrite 仅世界描边路径置 1,GUI 路径恒 0(行为与旧版逐位一致)。
    if (OutlineDepthWrite > 0.5 && a < 0.05) {
        discard;
    }

    // 效果系统:mode=2 → 极光虹灯(空间彩虹渐变 + 流动,颜色程序化,顶点色仅 alpha);
    // mode=1 → 星空(颜色程序化,顶点色仅提供 alpha);
    // mode=0 → 下方原路径(行为与无效果时逐位一致)。
    if (EffectMode == 2) {
        // 空间坐标 = uv 对角投影:扁平物品 u-v 即剑柄→剑尖方向(整件武器铺满一圈)。
        float spatial = (texCoord0.x + (1.0 - texCoord0.y)) * 0.5;
        vec3 col = rainbowRing(RainbowParams.x + spatial * RainbowParams.y);
        fragColor = vec4(col, a) * ColorModulator;
        return;
    }
    if (EffectMode == 1) {
        float ticks = GameTime * 24000.0;
        fragColor = vec4(effectStarfield(ticks), a) * ColorModulator;
        return;
    }

    // 颜色来源:vertexColor.rgb 携带描边纯色(3D 几何壳路径)。OutlineBlend>0 时
    // 把 texel.rgb 混入 mask:
    //   - 扁平"形状纹理"把描边色烘焙进贴图 RGB(顶点色为白)→ vertex×texel = 描边色;
    //   - 盔甲混色开(armorPixelColorGlint=true)→ 描边色 × 纹理色混合。
    vec3 mask = mix(vec3(1.0), texel.rgb, OutlineBlend);
    fragColor = vec4(vertexColor.rgb * mask, a) * ColorModulator;
}
