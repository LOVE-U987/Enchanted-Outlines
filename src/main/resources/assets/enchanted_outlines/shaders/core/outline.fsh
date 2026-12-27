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

    // 效果系统:mode=1 → 星空(颜色程序化,顶点色仅提供 alpha);
    // mode=0 → 下方原路径(行为与无效果时逐位一致)。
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
