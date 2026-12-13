package com.enchantedoutlines.mod.outline;

import java.util.Map;

import com.enchantedoutlines.mod.config.Config;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * 附魔物品 → 描边颜色与厚度。
 * <p>
 * 解析优先级:
 * <ol>
 *   <li>物品被禁用 (程序化 {@code OutlineColorRegistry.disableItem} 或配置
 *       {@code disabledItems},支持通配符)→ 不描边 (-1)。<b>禁用在任何颜色之前</b>,
 *       即使开启 RPG 虹灯也生效 (程序化 disable 的 javadoc 承诺"即使带附魔也禁用")</li>
 *   <li>RPG 虹灯 (v0.3.1 起为内置轮廓包「RPG 虹灯效果」,判定见
 *       {@link Config#rainbowModeActive()})→ 动态彩虹色 (仅对附魔物品,
 *       优先级高于物品固定色/附魔色;白名单不限制彩虹)</li>
 *   <li>物品不在白名单 (配置 {@code enabledItems})→ 不描边 (-1)</li>
 *   <li>资源包轮廓定义 ({@link OutlineResources};静态色或时间循环动画)→ 使用该色;
 *       优先于程序化/配置固定色(资源包是玩家直接可见可控的载体)。
 *       免附魔语义不变:定义只在物品已带附魔、未被禁用且在白名单时被查询到</li>
 *   <li>物品固定颜色 (程序化 &gt; 配置)→ 使用该色</li>
 *   <li>附魔取色 (程序化 &gt; 配置;mergeMode 决定 highest/first)→ 使用该色</li>
 *   <li>默认色兜底</li>
 * </ol>
 * 厚度：程序化逐物品厚度 &gt; 资源包定义厚度 &gt; 全局配置 thickness。
 * <p>
 * 1.21.1 附魔读取走 {@code DataComponents.ENCHANTMENTS}(keySet 为
 * {@code Holder<Enchantment>}),颜色按附魔的 ResourceLocation 匹配 → 模组附魔天然可用。
 */
public final class ColorResolver {

    private ColorResolver() {
    }

    /**
     * @return 描边 ARGB 颜色;无附魔或物品被禁用时返回 -1(不描边)
     */
    public static int resolve(ItemStack stack) {
        // 检查是否有附魔 (RPG 虹灯仅对附魔物品生效)
        ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        if (enchantments.isEmpty()) {
            return -1;
        }

        ResourceLocation itemId = itemId(stack);
        if (itemId != null) {
            // ⚠️ 禁用检查必须在 RPG 虹灯之前:程序化 disableItem / 配置 disabledItems
            // 的语义是"该物品永不描边(即使带附魔)",开启彩虹时同样要生效 —— 曾因
            // 彩虹分支提前返回而穿透禁用(disable 被彩虹覆盖,违背 API 承诺)。
            if (OutlineColorRegistry.isItemDisabled(itemId) || Config.isItemDisabled(itemId)) {
                return -1;
            }
        }

        // 1. RPG 虹灯 (仅对附魔物品生效,优先级最高;v0.3.1 起为内置轮廓包)
        if (Config.rainbowModeActive()) {
            return resolveRainbowColor(stack);
        }

        if (itemId != null) {
            // 2. 白名单 (不在列表内 → 不描边;白名单不限制彩虹,故放在彩虹之后)
            if (!Config.isItemEnabled(itemId)) {
                return -1;
            }
            // 3. 资源包轮廓定义 (资源包 > 程序化/配置固定色;动画定义每帧求值)
            Integer packColor = resourcePackColor(itemId);
            if (packColor != null) {
                return packColor;
            }
            // 3.5 资源包级全局动画色 (shader 覆盖包的光影兼容近似,2026-12-06;
            //      无光影时自定义 shader 忽略顶点色 RGB,该色无视觉影响)
            Integer cycleColor = packEffectColor(itemId);
            if (cycleColor != null) {
                return cycleColor;
            }
            // 4. 物品固定颜色 (程序化 > 配置)
            Integer itemColor = fixedItemColor(itemId);
            if (itemColor != null) {
                return itemColor;
            }
        }

        // 5. 附魔取色 (mergeMode: highest / first)
        int fallback = Config.defaultColorArgb();
        if (Config.isHighestMerge()) {
            int bestLevel = -1;
            int bestColor = fallback;
            for (Holder<Enchantment> holder : enchantments.keySet()) {
                int level = enchantments.getLevel(holder);
                if (level > bestLevel) {
                    bestLevel = level;
                    bestColor = colorFor(holder, fallback);
                }
            }
            return bestColor;
        }

        // first 模式：取列表首个附魔的颜色
        for (Holder<Enchantment> holder : enchantments.keySet()) {
            return colorFor(holder, fallback);
        }
        return fallback;
    }

    /** 物品固定色 (程序化 > 配置);无固定色返回 null。调用方需先确认物品未被禁用/在白名单。 */
    private static Integer fixedItemColor(ResourceLocation itemId) {
        Integer itemColor = OutlineColorRegistry.itemColor(itemId);
        if (itemColor != null) {
            return itemColor;
        }
        return Config.itemColor(itemId);
    }

    /**
     * 资源包轮廓定义取色 (静态色或时间循环动画,动画按当前时间逐帧求值)。
     *
     * @param itemId 物品注册 id
     * @return 定义命中的描边色;未命中资源包定义返回 null
     */
    private static Integer resourcePackColor(ResourceLocation itemId) {
        OutlineDef packDef = OutlineResources.def(itemId);
        if (packDef == null) {
            return null;
        }
        return packDef.isAnimated() ? packDef.colorAt(System.currentTimeMillis()) : packDef.color();
    }

    /**
     * 资源包级全局描边动画色(资源包 outline_meta.json 的 effect 声明)。
     * <p>
     * 优先级:位于逐物品轮廓定义之后、物品固定色之前 —— 包的全局视觉主题应覆盖
     * 散落的固定色声明(与 shader 覆盖"全局生效"的语义一致),但逐物品定义更具体、
     * 优先;玩家强制纯色的物品({@link #isSolidOutline})不参与包级动画。
     * <p>
     * 无光影时自定义描边 shader 忽略顶点色 RGB(颜色程序化生成),本色无视觉影响;
     * 光影 fallback 的内置 emissive 通道按顶点色着色 → 呈现包声明的流动色。
     *
     * @param itemId 物品注册 id
     * @return 该时刻的动画色;未声明/物品被强制纯色返回 null
     */
    private static Integer packEffectColor(ResourceLocation itemId) {
        OutlineEffect effect = OutlinePackMeta.effect();
        if (effect == null || isSolidOutline(itemId)) {
            return null;
        }
        return effect.colorCycle().colorAt(System.currentTimeMillis());
    }

    /**
     * 资源包轮廓定义的逐物品厚度。
     *
     * @param itemId 物品注册 id
     * @return 定义中的厚度;未命中定义或定义未声明厚度返回 null
     */
    private static Float resourcePackThickness(ResourceLocation itemId) {
        OutlineDef packDef = OutlineResources.def(itemId);
        return packDef != null ? packDef.thickness() : null;
    }

    /**
     * 解析 RPG 虹灯颜色(内置算法入口)。
     * <p>
     * 颜色随时间<b>连续</b>变化(全色环周期 {@link #RAINBOW_PERIOD_MS});每件物品按
     * 自身 id 错开一个固定相位,使同屏多件物品同时呈现不同色相。
     * 取色实现在 {@link #rainbowColorAt(ResourceLocation)},预览屏与渲染共用同一份。
     */
    private static int resolveRainbowColor(ItemStack stack) {
        ResourceLocation itemId = itemId(stack);
        if (itemId == null) {
            return Config.defaultColorArgb();
        }
        return rainbowColorAt(itemId);
    }

    /** 虹灯色环周期(毫秒):整条色环走完一圈的时间。 */
    public static final long RAINBOW_PERIOD_MS = 5000L;

    /**
     * 当前时刻的虹灯色(供预览屏等外部调用,与渲染路径同源)。
     *
     * @param itemId 物品注册 id
     * @return 不透明 ARGB
     */
    public static int rainbowColorAt(ResourceLocation itemId) {
        return rainbowColorAt(itemId, System.currentTimeMillis());
    }

    /**
     * 指定时刻的虹灯色:相位 = 时间相位 + 物品相位。
     * <p>
     * 2026-12-13 优化(虹灯算法代码实现):
     * <ul>
     *   <li>去掉 {@code java.awt.Color.HSBtoRGB} —— 它会在渲染线程首次调用时触发
     *       AWT 类初始化(客户端卡顿),且只为本模组提供一个纯函数换算;</li>
     *   <li>物品相位改用 <b>hash 高 24 位</b>归一化,不再用 hashCode 直接比值:
     *       后者对大 hash 值精度丢失、多件物品易挤在相邻色段(同屏"好几把剑同色");</li>
     *   <li>负数 hash / 负时间全部正确回绕(旧实现靠 HSBtoRGB 内部 floor,语义隐式)。</li>
     * </ul>
     *
     * @param itemId 物品注册 id
     * @param timeMs 时间戳(毫秒)
     * @return 不透明 ARGB
     */
    public static int rainbowColorAt(ResourceLocation itemId, long timeMs) {
        long period = Math.max(1L, RAINBOW_PERIOD_MS);
        float timePhase = (float) ((double) Math.floorMod(timeMs, period) / period);
        float hue = timePhase + itemPhase(itemId);
        if (hue >= 1f) {
            hue -= 1f;
        }
        return 0xFF000000 | hsbToRgb(hue, 1.0f, 1.0f);
    }

    /**
     * 物品固定相位(0..1):hash 经 32 位 finalize 混合(avalanche)后取低 24 位归一化。
     * <p>
     * 为什么不能直接用 hashCode:同一命名空间下 {@code ResourceLocation.hashCode()}
     * 共享大段高位(31 × namespaceHash + pathHash),直接乘常数/取余会让多件物品挤在
     * 相邻色段 —— 实测多件原版物品相位落在一个 0.3 宽的小区间(同屏"好几把剑同色")。
     * 先做 avalanche 混合再取位,相位才均匀铺满整条色环。
     *
     * @param itemId 物品注册 id
     * @return [0,1) 相位
     */
    private static float itemPhase(ResourceLocation itemId) {
        int h = itemId.hashCode();
        h ^= h >>> 16;
        h *= 0x7FEB352D;
        h ^= h >>> 15;
        h *= 0x846CA68B;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / 16777216.0f;
    }

    /**
     * HSB → RGB(纯函数,替代 {@code java.awt.Color.HSBtoRGB};不引 AWT)。
     *
     * @param hue        色相(任意实数,自动回绕到 [0,1))
     * @param saturation 饱和度(钳制到 0..1)
     * @param brightness 亮度(钳制到 0..1)
     * @return 0xRRGGBB(无 alpha)
     */
    private static int hsbToRgb(float hue, float saturation, float brightness) {
        float s = Math.max(0f, Math.min(1f, saturation));
        float v = Math.max(0f, Math.min(1f, brightness));
        float h = hue - (float) Math.floor(hue);
        float h6 = h * 6f;
        int region = (int) h6 % 6;
        float f = h6 - (float) Math.floor(h6);
        int p = Math.round(v * (1f - s) * 255f);
        int q = Math.round(v * (1f - s * f) * 255f);
        int t = Math.round(v * (1f - s * (1f - f)) * 255f);
        int vv = Math.round(v * 255f);
        return switch (region) {
            case 0 -> (vv << 16) | (t << 8) | p;
            case 1 -> (q << 16) | (vv << 8) | p;
            case 2 -> (p << 16) | (vv << 8) | t;
            case 3 -> (p << 16) | (q << 8) | vv;
            case 4 -> (t << 16) | (p << 8) | vv;
            default -> (vv << 16) | (p << 8) | q;
        };
    }

    /**
     * 投掷物实体 (如飞行的 {@link net.minecraft.world.entity.projectile.ThrownTrident})
     * 的降级取色。
     * <p>
     * 客户端上 {@code ThrownTrident} 由 {@code (EntityType, Level)} 构造器创建，
     * {@code pickupItemStack} 字段固定为 {@code getDefaultPickupItem()}(无附魔三叉戟),
     * 且该字段<b>不随 SynchedEntityData 同步</b> → 客户端拿不到附魔列表，无法按附魔取色。
     * 唯一可靠线索是 {@code ThrownTrident.isFoil()}(ID_FOIL 布尔，spawn 时随
     * ClientboundSetEntityDataPacket 同步，原版渲染器也靠它画箔光)。
     * <p>
     * 解析退化为:物品禁用 → -1;资源包轮廓定义 → 该色/动画色;物品固定色
     * (程序化 &gt; 配置)→ 该色;否则默认色。
     * 有附魔与否的判断由调用方 (实体 mixin) 用 {@code isFoil()} 完成。
     */
    public static int resolveFoilOnly(ItemStack stack) {
        ResourceLocation itemId = itemId(stack);
        if (itemId != null) {
            if (OutlineColorRegistry.isItemDisabled(itemId) || Config.isItemDisabled(itemId)) {
                return -1;
            }
            if (!Config.isItemEnabled(itemId)) {
                return -1;
            }
            Integer packColor = resourcePackColor(itemId);
            if (packColor != null) {
                return packColor;
            }
            Integer cycleColor = packEffectColor(itemId);
            if (cycleColor != null) {
                return cycleColor;
            }
            Integer itemColor = fixedItemColor(itemId);
            if (itemColor != null) {
                return itemColor;
            }
        }
        return Config.defaultColorArgb();
    }

    /**
     * 物品描边厚度(相对物品宽度,支持小数;0 = 不画)。
     * <p>
     * 语义见 {@link Config#THICKNESS}:全部上下文共用同一相对比例,屏幕像素数由原版缩放
     * 与透视决定。取值优先级:程序化注册 &gt; 资源包定义 &gt; 配置映射 &gt; 全局配置。
     */
    public static float thickness(ItemStack stack) {
        // 预览热加载(round 2):预览窗口内优先用被预览包的厚度定义/全局滑条
        Float previewThickness = OutlineRenderer.previewThicknessOverride();
        if (previewThickness != null) {
            return previewThickness;
        }
        ResourceLocation itemId = itemId(stack);
        if (itemId != null) {
            Float t = OutlineColorRegistry.itemThickness(itemId);
            if (t != null) {
                return t;
            }
            Float packThickness = resourcePackThickness(itemId);
            if (packThickness != null) {
                return packThickness;
            }
            t = Config.itemThickness(itemId);
            if (t != null) {
                return t;
            }
        }
        return Config.THICKNESS.get().floatValue();
    }

    /** 盔甲描边厚度(模型空间系数,支持小数;0 = 不画),语义同 {@link Config#THICKNESS}。 */
    public static float armorThickness(ItemStack stack) {
        // 预览热加载(round 2):预览窗口内优先用被预览包的厚度定义/全局滑条
        Float previewThickness = OutlineRenderer.previewArmorThicknessOverride();
        if (previewThickness != null) {
            return previewThickness;
        }
        ResourceLocation itemId = itemId(stack);
        if (itemId != null) {
            Float t = OutlineColorRegistry.itemThickness(itemId);
            if (t != null) {
                return t;
            }
            Float packThickness = resourcePackThickness(itemId);
            if (packThickness != null) {
                return packThickness;
            }
            t = Config.itemThickness(itemId);
            if (t != null) {
                return t;
            }
        }
        return Config.ARMOR_THICKNESS.get().floatValue();
    }

    /**
     * 该物品的描边是否被强制为纯色 (逐物品覆盖)。
     * <p>
     * 程序化注册 ({@link OutlineColorRegistry#registerItemSolid}) > 配置
     * {@code solidColorItems}。不开光影时所有描边本就恒为纯色,本判断只在光影
     * 兼容模式的混色决策里被查询(逐物品覆盖:某物品即使全局开混色也恒纯色)。
     *
     * @param itemId 物品注册 ID(可为 null,无上下文时返回 false)
     * @return true = 该物品描边恒为纯色
     */
    public static boolean isSolidOutline(ResourceLocation itemId) {
        return itemId != null && (OutlineColorRegistry.isItemSolid(itemId) || Config.isItemSolid(itemId));
    }

    private static int colorFor(Holder<Enchantment> holder, int fallback) {
        var key = holder.unwrapKey();
        if (key.isEmpty()) {
            return fallback;
        }
        ResourceLocation id = key.get().location();
        Integer color = OutlineColorRegistry.enchantmentColor(id);
        if (color != null) {
            return color;
        }
        Map<ResourceLocation, Integer> map = Config.enchantColorMap();
        Integer c = map.get(id);
        if (c != null) {
            return c;
        }
        // 稀有度自动取色(2026-11-01):未在 enchantColors 配置的附魔按 weight 映射
        // 稀有度取 rarityColors;-1(该稀有度未配置/非法)回退默认色。
        if (Config.ENCHANT_RARITY_AUTO_COLOR.get()) {
            int rarity = Config.rarityColorArgb(rarityIndex(holder));
            if (rarity != -1) {
                return rarity;
            }
        }
        return fallback;
    }

    /**
     * 附魔稀有度索引(2026-11-01,weight 越小越稀有)。
     * <p>
     * 1.21.1 的 Enchantment 数据驱动化后无独立 Rarity 字段,
     * {@code definition().weight()} 即原版 JSON 的 {@code weight}(常见度权重,
     * 值越大越常见)。映射与附魔稀有度直觉对齐:锋利/保护(10)= common,
     * 时运/精准采集(2)= rare,无穷/引雷(1)= epic。
     *
     * @param holder 附魔 holder
     * @return 稀有度索引(0=common,1=uncommon,2=rare,3=epic)
     */
    private static int rarityIndex(Holder<Enchantment> holder) {
        int weight = holder.value().definition().weight();
        if (weight <= 1) {
            return 3; // EPIC
        }
        if (weight == 2) {
            return 2; // RARE
        }
        if (weight <= 4) {
            return 1; // UNCOMMON
        }
        return 0; // COMMON
    }

    private static ResourceLocation itemId(ItemStack stack) {
        return stack.getItemHolder().unwrapKey().map(key -> key.location()).orElse(null);
    }
}
