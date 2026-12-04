package com.enchantedoutlines.mod.outline;

import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;

import com.enchantedoutlines.mod.EnchantedOutlines;
import com.enchantedoutlines.mod.platform.Platform;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;

/**
 * 资源包轮廓定义加载器:从资源包读取逐物品描边定义,供 {@link ColorResolver} 查询。
 * <p>
 * 扫描本模组命名空间下的
 * {@code assets/enchanted_outlines/outlines/<物品命名空间>/<物品路径>.json},
 * 文件路径即物品 id。跨资源包覆盖语义由原版资源系统保证:两个包提供同一路径文件时,
 * 资源包列表中排前的包胜出({@code listResources} 每路径只保留最顶包),本类无需
 * 任何自定义优先级逻辑。
 * <p>
 * 扫描实现(2026-10-31 修复):不能用 {@code SimpleJsonResourceReloadListener}
 * 的目录扫描 —— 其目录参数相对<b>任意命名空间</b>
 * ({@code assets/<ns>/<directory>/**}),传 "enchanted_outlines/outlines" 会去
 * {@code assets/<ns>/enchanted_outlines/outlines/**}(多一层嵌套)找文件,扫不到
 * 本模组命名空间下的定义,且静默零命中。故继承
 * {@link SimplePreparableReloadListener} 自实现 prepare:全命名空间列出
 * {@code outlines/} 目录后按命名空间过滤。
 * <p>
 * 生命周期:挂 {@code RegisterClientReloadListenersEvent},资源包加载/切换(F3+T、
 * 服务器推送资源包)时自动重扫并整体替换定义表;表为不可变 Map,查询线程与重载线程
 * 均为渲染线程。解析失败/指向不存在物品的定义记录 warn 后跳过,不影响其余定义。
 * 本类不新建渲染缓存(定义表本身即状态,随资源重载刷新),无需登记
 * {@code OutlineRenderer.invalidateCaches()}。
 */
public final class OutlineResources extends SimplePreparableReloadListener<Map<ResourceLocation, JsonElement>> {

    /** JSON 解析器(定义文件自行做字段级校验)。 */
    private static final Gson GSON = new Gson();

    /** 定义文件所在目录(相对 assets/&lt;命名空间&gt;/)。 */
    private static final String OUTLINES_DIR = "outlines";

    /** 定义文件扩展名。 */
    private static final String JSON_SUFFIX = ".json";

    /** 物品 id → 轮廓定义;不可变,资源重载时整体替换(volatile 保证跨方法可见性)。 */
    private static volatile Map<ResourceLocation, OutlineDef> DEFS = Map.of();

    private OutlineResources() {
    }

    /**
     * 创建挂接到客户端资源管理器的加载器实例。
     *
     * @return 新的加载器(每次资源注册调用一次)
     */
    public static OutlineResources create() {
        return new OutlineResources();
    }

    /**
     * 资源重载扫描:解析本模组命名空间下的全部定义文件。
     *
     * @param resourceManager 资源管理器
     * @param profiler        性能分析器(本类未用到,签名要求)
     * @return 扫描 key → JSON 根元素(key path 形如
     *         {@code <物品命名空间>/<物品路径>},已剥去目录前缀与 {@code .json})
     */
    @Override
    protected Map<ResourceLocation, JsonElement> prepare(ResourceManager resourceManager, ProfilerFiller profiler) {
        Map<ResourceLocation, JsonElement> files = new HashMap<>();
        // ⚠️ 1.20.1 不用 FileToIdConverter(2026-11-29):该类在 1.20.1 的 **official
        // 映射**下有 1.21 风格方法名(json/fileToId/idToFile),但 **SRG(生产)**
        // 只有 m_246568_/m_245273_/m_245698_ —— reobfJar 无法重映射 → 生产运行时
        // NoSuchMethodError 崩在初始化期。改用 1.20.1 两边同名的原生 API:
        // listResources(dir, predicate) + 手工剥前缀/后缀。
        for (Map.Entry<ResourceLocation, Resource> entry
                : resourceManager.listResources(OUTLINES_DIR, id -> id.getNamespace().equals(EnchantedOutlines.MODID))
                        .entrySet()) {
            ResourceLocation fileKey = entry.getKey();
            ResourceLocation itemId = stripOutlinesDir(fileKey);
            if (itemId == null) {
                EnchantedOutlines.LOGGER.warn("[OutlineResources] 跳过路径不合法的轮廓定义文件: {}", fileKey);
                continue;
            }
            try (Reader reader = entry.getValue().openAsReader()) {
                files.put(itemId, GsonHelper.fromJson(GSON, reader, JsonElement.class));
            } catch (IllegalArgumentException | IOException | JsonParseException e) {
                EnchantedOutlines.LOGGER.error("[OutlineResources] 无法解析轮廓定义文件 {}", fileKey, e);
            }
        }
        return files;
    }

    /**
     * 从资源文件 key 反解物品 id(1.20.1 原生实现,替代 {@code FileToIdConverter.fileToId})。
     * <p>
     * {@code listResources("outlines", …)} 返回的 key 形如
     * {@code enchanted_outlines:outlines/<物品命名空间>/<物品路径>.json};
     * 需剥去 {@code outlines/} 目录前缀与 {@code .json} 后缀,得到
     * {@code <物品命名空间>:<物品路径>}。
     *
     * @param fileKey 资源文件 key
     * @return 物品 id;结构不合法返回 null
     */
    private static ResourceLocation stripOutlinesDir(ResourceLocation fileKey) {
        String path = fileKey.getPath();
        if (!path.startsWith(OUTLINES_DIR + "/") || !path.endsWith(JSON_SUFFIX)) {
            return null;
        }
        String relative = path.substring(OUTLINES_DIR.length() + 1, path.length() - JSON_SUFFIX.length());
        int slash = relative.indexOf('/');
        if (slash <= 0 || slash == relative.length() - 1 || relative.indexOf('/', slash + 1) >= 0) {
            return null;
        }
        return Platform.id(relative.substring(0, slash), relative.substring(slash + 1));
    }

    /**
     * 资源重载回调:解析全部定义并整体替换定义表。
     *
     * @param files           {@link #prepare} 扫描到的定义文件
     * @param resourceManager 资源管理器(本类未用到,签名要求)
     * @param profiler        性能分析器(本类未用到,签名要求)
     */
    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager resourceManager,
                         ProfilerFiller profiler) {
        Map<ResourceLocation, OutlineDef> parsed = new HashMap<>();
        for (Map.Entry<ResourceLocation, JsonElement> entry : files.entrySet()) {
            ResourceLocation itemId = entry.getKey();
            if (!BuiltInRegistries.ITEM.containsKey(itemId)) {
                EnchantedOutlines.LOGGER.warn("[OutlineResources] 轮廓定义指向不存在的物品 {}, 已跳过", itemId);
                continue;
            }
            try {
                parsed.put(itemId, OutlineDef.parse(entry.getValue()));
            } catch (IllegalArgumentException e) {
                EnchantedOutlines.LOGGER.warn("[OutlineResources] 物品 {} 的轮廓定义解析失败, 已跳过: {}",
                        itemId, e.getMessage());
            }
        }
        DEFS = Map.copyOf(parsed);
        if (!parsed.isEmpty()) {
            EnchantedOutlines.LOGGER.info("[OutlineResources] 已加载 {} 个资源包轮廓定义", parsed.size());
        }
    }

    /**
     * 查询物品的资源包轮廓定义。
     *
     * @param itemId 物品注册 id(可为 null)
     * @return 命中的定义;未命中或 itemId 为 null 返回 null
     */
    public static OutlineDef def(ResourceLocation itemId) {
        return itemId == null ? null : DEFS.get(itemId);
    }

    /**
     * 物品是否命中颜色循环动画定义(扁平路径据此切换"白色烘焙 + 顶点色"模式)。
     *
     * @param itemId 物品注册 id(可为 null)
     * @return true = 命中且为动画定义
     */
    public static boolean isAnimated(ResourceLocation itemId) {
        OutlineDef def = def(itemId);
        return def != null && def.isAnimated();
    }
}
