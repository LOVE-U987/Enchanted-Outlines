package com.enchantedoutlines.mod.outline;

import java.io.Reader;
import java.util.Optional;

import com.enchantedoutlines.mod.EnchantedOutlines;
import com.enchantedoutlines.mod.config.Config;
import com.enchantedoutlines.mod.platform.Platform;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;

/**
 * 资源包算法开关(v0.3.1):允许轮廓资源包用
 * {@code assets/enchanted_outlines/outline_meta.json} 覆盖本模组的三类混色/曝光
 * 算法开关 —— 有的资源包在开混色时观感不佳(如贴图本身高饱和,再乘描边色发脏),
 * 由包作者按包声明开关,玩家无需改配置。
 * <p>
 * 优先级:<b>资源包声明 &gt; 全局配置</b>(未声明的字段回落 {@link Config} 对应项)。
 * 语义与配置项一一对应,仅光影兼容模式的混色决策生效(不开光影时代码级强制纯色,
 * 2026-10-02 用户决策,本类不改变该门禁)。
 * <p>
 * 另支持可选的 {@code effect} 效果声明(2026-12-06 效果系统一期,替代
 * 未发布的 fallbackCycle;旧键名兼容):包作者用 JSON 声明效果(palette 循环 +
 * 星空参数),模组双路径自动实现 —— 无光影走内置 shader uniform 参数化,光影走
 * CPU 星空亮度图帧烘焙 + 顶点色流动(见 {@link OutlineEffect} javadoc)。
 * 顶点色(palette 循环)由 {@link ColorResolver} 按帧求值,无条件输出、
 * 零分流成本(无光影时自定义 shader 忽略顶点色 RGB)。
 * <p>
 * 生命周期:由 {@link OutlineResources#apply} 在每次资源重载(F3+T、进世界资源包
 * 切换)时调用 {@link #reload};读取失败(文件不存在/解析失败)回落全 null
 * (全部跟随配置),并记录日志。查询线程与重载线程均为渲染线程,volatile 保证可见性。
 */
public final class OutlinePackMeta {

    /** meta 文件路径:enchanted_outlines:outline_meta.json(顶层资源包胜出)。 */
    private static final String META_PATH = "outline_meta.json";

    /** 当前生效的覆盖(null = 该项未声明,跟随配置)。 */
    private static volatile Meta META = Meta.DEFAULT;

    /**
     * 不可变覆盖集(旧物品混色字段已废弃:混色语义由配置 mixStrength 接管,v0.3.1)。
     *
     * @param armorPixelColorGlint 盔甲混色开关覆盖(null = 跟随配置)
     * @param exposureReduce       曝光压暗开关覆盖(null = 跟随配置)
     * @param fallbackCycle        全局描边动画色声明(null = 未声明,不走包级动画色)
     */
    private record Meta(Boolean armorPixelColorGlint, Boolean exposureReduce, OutlineEffect effect) {
        static final Meta DEFAULT = new Meta(null, null, null);
    }

    private OutlinePackMeta() {
    }

    /**
     * 预览屏热加载覆盖(2026-12-06 round 2 修复"内置预览被已加载包污染"):
     * 预览屏按被预览包内容组装此覆盖,三 getter 先查预览再落加载栈;
     * 预览屏 removed() 时清除,生命周期与预览屏一致。
     *
     * @param armorPixelColorGlint 盔甲混色开关覆盖(null = 跟随加载栈)
     * @param exposureReduce       曝光压暗开关覆盖(null = 跟随加载栈)
     * @param effect               效果声明覆盖(null = 跟随加载栈)
     */
    public record PreviewMeta(Boolean armorPixelColorGlint, Boolean exposureReduce, OutlineEffect effect) {

        /** 从包根 outline_meta.json 的 JSON 对象构建(字段缺失 = null)。 */
        public static PreviewMeta from(JsonObject json) {
            return new PreviewMeta(optionalBool(json, "armorPixelColorGlint"),
                    optionalBool(json, "outlineExposureReduce"), parseEffect(json));
        }
    }

    /** 预览覆盖(ThreadLocal;预览屏 init 设置、removed 清除)。 */
    private static final ThreadLocal<PreviewMeta> PREVIEW_OVERRIDE = new ThreadLocal<>();

    /** 设置预览覆盖(预览屏打开时;被预览包的 meta 热装进三 getter)。 */
    public static void setPreviewOverride(PreviewMeta meta) {
        PREVIEW_OVERRIDE.set(meta);
    }

    /** 清除预览覆盖(预览屏关闭时)。 */
    public static void clearPreviewOverride() {
        PREVIEW_OVERRIDE.remove();
    }

    /**
     * 资源重载时重新读取 meta 文件(由 {@link OutlineResources#apply} 调用)。
     *
     * @param resourceManager 资源管理器
     */
    public static void reload(ResourceManager resourceManager) {
        Optional<net.minecraft.server.packs.resources.Resource> resource =
                resourceManager.getResource(Platform.id(EnchantedOutlines.MODID, META_PATH));
        if (resource.isEmpty()) {
            META = Meta.DEFAULT;
            return;
        }
        try (Reader reader = resource.get().openAsReader()) {
            JsonElement root = GsonHelper.fromJson(new com.google.gson.Gson(), reader, JsonElement.class);
            if (root == null || !root.isJsonObject()) {
                throw new IllegalArgumentException("outline_meta.json 顶层必须是 JSON 对象");
            }
            JsonObject json = root.getAsJsonObject();
            Meta meta = new Meta(
                    optionalBool(json, "armorPixelColorGlint"),
                    optionalBool(json, "outlineExposureReduce"),
                    parseEffect(json));
            META = meta;
            EnchantedOutlines.LOGGER.info(
                    "[OutlinePackMeta] 已加载资源包声明: armorPixelColorGlint={}, outlineExposureReduce={}, effect={} (null = 未声明)",
                    meta.armorPixelColorGlint(), meta.exposureReduce(),
                    meta.effect() != null ? "已声明(density=" + meta.effect().starDensity() + ")" : "null");
        } catch (Exception e) {
            META = Meta.DEFAULT;
            EnchantedOutlines.LOGGER.warn("[OutlinePackMeta] outline_meta.json 解析失败, 算法开关全部跟随配置: {}", e.getMessage());
        }
    }

    /**
     * 解析可选布尔字段(未知字段一律忽略,向后兼容)。
     *
     * @param json meta JSON 对象
     * @param key  字段名
     * @return 声明值;未声明返回 null
     */
    private static Boolean optionalBool(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonPrimitive() && json.get(key).getAsJsonPrimitive().isBoolean()
                ? json.get(key).getAsBoolean()
                : null;
    }

    /**
     * 解析可选的 {@code effect} 效果声明({@link OutlineEffect} 一期:starfield)。
     * 兼容旧键名 {@code fallbackCycle}(等价 effect 且星空参数取默认)。
     *
     * @param json meta JSON 对象
     * @return 解析后的效果;未声明返回 null;结构不合法记录 warn 并返回 null
     */
    private static OutlineEffect parseEffect(JsonObject json) {
        try {
            if (json.has("effect")) {
                return OutlineEffect.parse(json.getAsJsonObject("effect"));
            }
            if (json.has("fallbackCycle")) {
                // 未发布期间的旧键名(仅本仓库测试包用过):按纯 palette 循环迁移
                return OutlineEffect.parse(json.getAsJsonObject("fallbackCycle"));
            }
            return null;
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackMeta] effect 解析失败, 忽略该声明: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 包级全局效果声明(资源包 &gt; 固定色,优先级见 {@link ColorResolver})。
     *
     * @return 声明的效果;未声明/解析失败返回 null
     */
    public static OutlineEffect effect() {
        PreviewMeta preview = PREVIEW_OVERRIDE.get();
        if (preview != null && preview.effect() != null) {
            return preview.effect();
        }
        return META.effect();
    }

    /**
     * 盔甲/鞘翅/投掷物描边混色开关(资源包声明 &gt; 配置)。
     *
     * @return true = 光影兼容模式下描边与盔甲纹理混色
     */
    public static boolean armorPixelColorGlint() {
        PreviewMeta preview = PREVIEW_OVERRIDE.get();
        if (preview != null && preview.armorPixelColorGlint() != null) {
            return preview.armorPixelColorGlint();
        }
        Boolean v = META.armorPixelColorGlint();
        return v != null ? v : Config.ARMOR_PIXEL_COLOR_GLINT.get();
    }

    /**
     * 纯色描边曝光压暗开关(资源包声明 &gt; 配置)。
     *
     * @return true = 纯色描边按物体亮度压暗
     */
    public static boolean exposureReduce() {
        PreviewMeta preview = PREVIEW_OVERRIDE.get();
        if (preview != null && preview.exposureReduce() != null) {
            return preview.exposureReduce();
        }
        Boolean v = META.exposureReduce();
        return v != null ? v : Config.OUTLINE_EXPOSURE_REDUCE.get();
    }
}
