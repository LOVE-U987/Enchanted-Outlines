package com.enchantedoutlines.mod.outline;

import com.mojang.blaze3d.shaders.Uniform;

import net.minecraft.resources.ResourceLocation;

/**
 * 轮廓效果双路径转换器(2026-12-06 二期):资源包<b>只声明一份效果</b>,模组自动在
 * 两条渲染路径上产出等价观感 —— 包作者零 GLSL、零路径分支。
 * <p>
 * <b>两条路径</b>:
 * <ul>
 *   <li><b>Path A(无光影)</b>:自定义 core shader {@code enchanted_outlines:outline}
 *       按 uniform 参数程序化渲染(palette 底色循环 + 星空);本类负责产出 uniform
 *       参数包 {@link #uploadGpu}。</li>
 *   <li><b>Path B(光影 / Iris 激活)</b>:世界描边走内置 {@code entity_translucent}
 *       通道(2026-12-18 从 emissive 换成它:emissive 在 Iris 映射到 gbuffers_spidereyes,
 *       写不完整 gbuffer → 闪烁),自定义 GLSL 被 Iris 跳过 → 模组把星空<b>烘成亮度图帧纹理</b>(CPU,
 *       {@link Starfield}),颜色由顶点色(palette 循环)流动染色;本类负责判定
 *       "这一帧该用哪张纹理" {@link #starfieldFrameFor}。</li>
 * </ul>
 * <p>
 * <b>覆盖的内容类</b>(Path B 收口点):扁平物品/世界 3D 物品走形状纹理路径
 * ({@code renderFlatOutlineShape} / {@code renderWorld3dShapeMasked});盔甲、鞘翅、
 * 三叉戟与其他投掷物实体、GeckoLib/AzureLib 装备、BEWLR 自绘武器、TACZ 枪械
 * <b>全部经 {@code armorOutlineRenderType}</b> —— 该函数统一询问本类,因此新增内容类
 * 天然获得双路径支持,无需逐个接线。
 * <p>
 * <b>与"动画色"的区别(关键)</b>:{@link OutlineRenderer#isAnimatedColor} 描述的是
 * <b>颜色是否逐帧变化</b>(逐物品 cycle 定义、RPG 虹灯、包级 effect)—— 它决定
 * "形状纹理必须烘白 + 顶点色传色"(缓存键恒定)。而<b>星空只属于 effect 声明</b>:
 * 仅虹灯/逐物品 cycle 的物品不应被烘星空纹理(否则光影下凭空长出星星)。
 * 本类的 {@link #starfieldActive} 严格以 {@code OutlinePackMeta.effect() != null}
 * 为准。
 */
final class OutlineEffectConverter {

    private OutlineEffectConverter() {
    }

    /**
     * 当前生效的效果声明(资源包 outline_meta.json 的 {@code effect})。
     *
     * @return 效果声明;未声明返回 null
     */
    static OutlineEffect current() {
        return OutlinePackMeta.effect();
    }

    /**
     * 该物品的描边是否应呈现星空效果(双路径共同判定)。
     * <p>
     * 条件:包声明了 effect,且物品未被玩家强制纯色({@code solidColorItems})。
     *
     * @param itemId 物品注册 id(可为 null)
     * @return true = Path B 烘星空亮度图帧 / Path A uniform mode=1
     */
    static boolean starfieldActive(ResourceLocation itemId) {
        return OutlinePackMeta.effect() != null && !ColorResolver.isSolidOutline(itemId);
    }

    /**
     * Path B(光影)当前应使用的星空帧号。
     *
     * @param itemId 物品注册 id(可为 null)
     * @return 帧号 [0, Starfield.FRAMES);非星空物品返回 -1(调用方走普通烘焙)
     */
    static int starfieldFrameFor(ResourceLocation itemId) {
        return starfieldActive(itemId) ? Starfield.frame(System.currentTimeMillis()) : -1;
    }

    /**
     * 把效果声明上传为 Path A(GPU)的 uniform 参数包。
     * <p>
     * 无效果声明时写 mode=0(fsh 走原路径,行为逐位不变);uniform 缺失(shader 未声明,
     * 如旧的自定义覆盖包)时静默跳过 —— 向后兼容。
     *
     * @param mode          EffectMode uniform(可为 null)
     * @param colors        EffectColor0..3 uniform 数组(元素可为 null)
     * @param params        EffectParams uniform(可为 null)
     * @param starDensity   星空命中率(来自效果声明;无声明时忽略)
     * @param starSize      星符尺寸倍率
     * @param twinkleSec    闪烁周期(秒)
     * @param periodTicks   palette 循环周期(刻)
     */
    static void uploadGpu(Uniform mode, Uniform[] colors, Uniform params,
                          float starDensity, float starSize, float twinkleSec, float periodTicks) {
        if (mode == null) {
            return; // shader 未声明 effect uniforms(旧覆盖包):静默跳过
        }
        OutlineEffect effect = current();
        if (effect == null) {
            mode.set(0);
            return;
        }
        mode.set(1);
        OutlineDef cycle = effect.colorCycle();
        for (int i = 0; i < colors.length; i++) {
            Uniform u = colors[i];
            if (u == null) {
                continue;
            }
            int argb = cycle.color(i);
            u.set(((argb >> 16) & 0xFF) / 255f, ((argb >> 8) & 0xFF) / 255f,
                    (argb & 0xFF) / 255f, 1f);
        }
        if (params != null) {
            params.set(starDensity, starSize, twinkleSec, periodTicks);
        }
    }
}
