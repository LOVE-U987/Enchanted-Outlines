package com.enchantedoutlines.mod.outline;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.enchantedoutlines.mod.config.Config;
import com.google.gson.Gson;
import com.google.gson.JsonElement;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.PackSource;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.AddPackFindersEvent;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

/**
 * 轮廓包管理器(v0.3.1,对齐光影包选择体验):扫描游戏目录下的
 * {@code outlinepacks/} 子目录,经 {@link AddPackFindersEvent} 注入为
 * <b>隐藏</b> vanilla 资源包(不出现在原版资源包界面),选中状态存
 * {@link Config#OUTLINE_PACKS},由配置界面「轮廓包」分类勾选。
 * <p>
 * 因为选中包走<b>完整 vanilla 资源栈</b>(PackRepository → ReloadableResourceManager),
 * 本模组的三个资源包消费点全部自动生效、零额外接线:
 * <ul>
 *   <li>轮廓定义 JSON({@code OutlineResources},顶包胜出);</li>
 *   <li>算法开关 {@code outline_meta.json}({@code OutlinePackMeta},顶层包胜出);</li>
 *   <li>核心 shader 覆盖({@code shaders/core/outline.fsh},RegisterShadersEvent
 *       的 ResourceProvider 走资源栈)。</li>
 * </ul>
 * <p>
 * <b>优先级语义(源码查证,2026-12-05)</b>:{@code FallbackResourceManager.getResource}
 * 从列表<b>末尾</b>向前查找 → 仓库 selected 列表<b>越靠后优先级越高</b>(原版资源包
 * 界面展示时反转)。因此 {@link #syncSelection} 把配置列表(越前越高)<b>倒序追加</b>
 * 到 selected 尾部:配置第一名 = 列表最后 = 最高优先级。
 * <p>
 * 生命周期:AddPackFindersEvent 每次资源重载时重扫文件夹(新增/删除目录即时反映);
 * {@link #syncSelection} 在配置界面勾选与客户端首帧各调一次,有变化才
 * {@code reloadResourcePacks}(防重载风暴)。outlinepacks 缺失/为空 = 全部回退,
 * 与未装包行为一致。
 */
public final class OutlinePackManager {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 注入仓库的包 id 前缀(与原版 file/、mod/ 同风格;配置解析时按此剥前缀)。 */
    public static final String ID_PREFIX = "outlinepack/";

    /** 轮廓包根目录:游戏目录/outlinepacks(同 shaderpacks 惯例)。 */
    private static final String DIR_NAME = "outlinepacks";

    private OutlinePackManager() {
    }

    /**
     * 轮廓包根目录路径。
     *
     * @return 游戏目录下的 outlinepacks 目录(可能不存在)
     */
    public static Path packsDir() {
        return FMLPaths.GAMEDIR.get().resolve(DIR_NAME);
    }

    /**
     * 轮廓包候选:文件夹(含 pack.mcmeta)或 zip 文件。
     *
     * @param displayName 显示名与配置名(文件夹名 / 含 .zip 的文件名)
     * @param path        绝对路径
     * @param zip         true = zip 文件包,false = 文件夹包
     */
    public record PackCandidate(String displayName, Path path, boolean zip) {
    }

    /**
     * 扫描全部候选轮廓包(文件夹含 pack.mcmeta + 根目录 zip,字典序混合排序)。
     *
     * @return 候选列表;目录不存在返回空列表
     */
    public static List<PackCandidate> scanPacks() {
        File root = packsDir().toFile();
        File[] entries = root.listFiles();
        if (entries == null) {
            return List.of();
        }
        List<PackCandidate> packs = new ArrayList<>();
        for (File entry : entries) {
            if (entry.isDirectory() && new File(entry, "pack.mcmeta").isFile()) {
                packs.add(new PackCandidate(entry.getName(), entry.toPath(), false));
            } else if (entry.isFile() && entry.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
                packs.add(new PackCandidate(entry.getName(), entry.toPath(), true));
            }
        }
        packs.sort((a, b) -> a.displayName().compareToIgnoreCase(b.displayName()));
        return packs;
    }

    /**
     * 扫描可用的轮廓包文件夹名(含 pack.mcmeta 的子目录,字典序)。
     * <p>
     * 供配置界面列清单;不含优先级信息(优先级由 {@link Config#OUTLINE_PACKS} 顺序决定)。
     *
     * @return 文件夹名列表(排序);目录不存在返回空列表
     */
    public static List<String> scanPackNames() {
        List<String> names = new ArrayList<>();
        for (PackCandidate candidate : scanPacks()) {
            names.add(candidate.displayName());
        }
        return names;
    }

    /**
     * AddPackFindersEvent 注入:每个含 pack.mcmeta 的子目录注册一个隐藏 Pack
     * (hidden = 不出现在原版资源包界面,由本模组配置界面管理)。
     * <p>
     * pack.mcmeta 缺失/损坏的目录跳过并 warn(留痕,不静默)。required=false、
     * fixedPosition=false:未选中时不加载,选中顺序完全由 syncSelection 控制。
     *
     * @param event NeoForge 资源包发现事件
     */
    public static void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.CLIENT_RESOURCES) {
            return;
        }
        event.addRepositorySource(consumer -> registerPacks(consumer));
    }

    /**
     * 注册所有可用轮廓包为隐藏 Pack(由 {@link #onAddPackFinders} 的 finder 调用)。
     *
     * @param consumer 仓库的 Pack 接收器
     */
    private static void registerPacks(Consumer<Pack> consumer) {
        for (PackCandidate candidate : scanPacks()) {
            String name = candidate.displayName();
            try {
                Pack.ResourcesSupplier supplier = candidate.zip()
                        ? new net.minecraft.server.packs.FilePackResources.FileResourcesSupplier(candidate.path())
                        : new PathPackResources.PathResourcesSupplier(candidate.path());
                Pack pack = Pack.readMetaAndCreate(
                        new PackLocationInfo(ID_PREFIX + name, Component.literal(name),
                                PackSource.BUILT_IN, Optional.empty()),
                        supplier,
                        PackType.CLIENT_RESOURCES,
                        new PackSelectionConfig(false, Pack.Position.BOTTOM, false))
                        .hidden();
                consumer.accept(pack);
            } catch (Exception e) {
                LOGGER.warn("[OutlinePackManager] 轮廓包 {} 加载失败, 已跳过: {}", name, e.getMessage());
            }
        }
    }

    /**
     * 读取包描述(pack.mcmeta → pack.description;组件形式取 text,失败返回空串)。
     *
     * @param mcmetaPath pack.mcmeta 路径
     * @return 纯文本描述;缺失/解析失败返回 ""
     */
    public static String readDescription(Path mcmetaPath) {
        if (!Files.isRegularFile(mcmetaPath)) {
            return "";
        }
        try (Reader reader = Files.newBufferedReader(mcmetaPath)) {
            return parseDescription(reader);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 读取包描述(文件夹包读包根 pack.mcmeta,zip 包从压缩包内读 pack.mcmeta)。
     *
     * @param packRoot 包根路径(文件夹目录或 zip 文件)
     * @param zip      true = zip 文件包,false = 文件夹包
     * @return 纯文本描述;缺失/解析失败返回 ""
     */
    public static String readDescription(Path packRoot, boolean zip) {
        if (!zip) {
            return readDescription(packRoot.resolve("pack.mcmeta"));
        }
        try (java.util.zip.ZipFile zipFile = new java.util.zip.ZipFile(packRoot.toFile())) {
            java.util.zip.ZipEntry entry = zipFile.getEntry("pack.mcmeta");
            if (entry == null) {
                return "";
            }
            try (Reader reader = new java.io.InputStreamReader(
                    zipFile.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8)) {
                return parseDescription(reader);
            }
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * pack.mcmeta JSON  → 描述纯文本(组件形式取 text;结构不符/解析失败返回 "")。
     *
     * @param reader pack.mcmeta 的 JSON reader(由调用方关闭)
     * @return 纯文本描述;解析失败返回 ""
     */
    private static String parseDescription(Reader reader) {
        try {
            JsonElement root = GsonHelper.fromJson(new Gson(), reader, JsonElement.class);
            if (root == null || !root.isJsonObject()) {
                return "";
            }
            JsonElement desc = root.getAsJsonObject().get("pack").getAsJsonObject().get("description");
            if (desc == null || desc.isJsonNull()) {
                return "";
            }
            if (desc.isJsonPrimitive()) {
                return desc.getAsString();
            }
            if (desc.isJsonObject() && desc.getAsJsonObject().has("text")) {
                return desc.getAsJsonObject().get("text").getAsString();
            }
            return desc.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 读取<b>未加载</b>轮廓包对指定物品的轮廓定义(预览屏用,以包内容为准而非当前
     * 加载资源栈 —— 2026-12-06 round 2 修复:预览未选中的包时显示的是已加载包的颜色)。
     * <p>
     * 路径约定与加载态一致:{@code <包根>/assets/enchanted_outlines/outlines/<ns>/<path>.json};
     * 文件夹包直接读文件,zip 包从压缩包内读。这是配置界面的低频 UI 读取(每次打开
     * 预览屏一次,非渲染热路径),允许 IO;解析复用 {@link OutlineDef#parse}。
     *
     * @param packRoot 包根路径(文件夹目录或 zip 文件)
     * @param itemId   物品注册 id
     * @return 定义;包未定义该物品/读取失败返回 null(调用方回退默认色)
     */
    public static OutlineDef readPackOutlineDef(Path packRoot, ResourceLocation itemId) {
        String path = "assets/enchanted_outlines/outlines/" + itemId.getNamespace()
                + "/" + itemId.getPath() + ".json";
        try {
            if (Files.isRegularFile(packRoot)) {
                // zip 包:从压缩包内读定义
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(packRoot.toFile())) {
                    java.util.zip.ZipEntry entry = zip.getEntry(path);
                    if (entry == null) {
                        return null;
                    }
                    try (Reader reader = new java.io.InputStreamReader(
                            zip.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8)) {
                        return parseOutlineJson(reader);
                    }
                }
            }
            Path json = packRoot.resolve(path);
            if (!Files.isRegularFile(json)) {
                return null;
            }
            try (Reader reader = Files.newBufferedReader(json, java.nio.charset.StandardCharsets.UTF_8)) {
                return parseOutlineJson(reader);
            }
        } catch (Exception e) {
            LOGGER.warn("[OutlinePackManager] 读取轮廓包定义失败 {} @ {}: {}", itemId, packRoot, e.getMessage());
            return null;
        }
    }

    /** JSON → OutlineDef(空文档返回 null)。 */
    private static OutlineDef parseOutlineJson(Reader reader) {
        JsonElement root = GsonHelper.fromJson(new Gson(), reader, JsonElement.class);
        return root == null ? null : OutlineDef.parse(root);
    }

    /**
     * 在系统文件管理器中打开 outlinepacks 目录(不存在则先创建)。
     *
     * @return true = 已发起打开;false = 打开失败(留痕日志)
     */
    public static void openFolder() {
        try {
            File dir = packsDir().toFile();
            if (!dir.exists() && !dir.mkdirs()) {
                LOGGER.warn("[OutlinePackManager] 无法创建轮廓包目录 {}", dir);
                return;
            }
            net.minecraft.Util.getPlatform().openFile(dir);
        } catch (Exception e) {
            LOGGER.warn("[OutlinePackManager] 打开轮廓包目录失败: {}", e.getMessage());
        }
    }

    /**
     * 同步配置选中状态到 vanilla 资源包仓库;有变化才触发资源重载。
     * <p>
     * 规则:仓库 selected 列表越靠后优先级越高(见类注释)→ 配置列表(越前越高)
     * <b>倒序追加</b>到非轮廓包之后;目录已删除/损坏的选中名自然失活
     * ({@code rebuildSelected} 过滤 unavailable)。本方法幂等:desired == 当前时不动作。
     * <p>
     * 必须在渲染线程调用(配置界面回调天然满足;启动首帧经 ClientTick 满足)。
     */
    public static void syncSelection() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        PackRepository repo = mc.getResourcePackRepository();
        if (repo == null) {
            return;
        }
        // 当前 selected 按仓库顺序(getSelectedPacks 保留列表序;getSelectedIds 是 Set 不可靠)
        List<String> current = new ArrayList<>();
        for (Pack pack : repo.getSelectedPacks()) {
            current.add(pack.getId());
        }
        List<String> others = new ArrayList<>();
        for (String id : current) {
            if (!id.startsWith(ID_PREFIX)) {
                others.add(id);
            }
        }
        // 配置顺序(越前越高)倒序追加:配置第一名 → 列表最后 → 最高优先级
        List<String> merged = new ArrayList<>(others);
        List<String> names = Config.outlinePackNames();
        for (int i = names.size() - 1; i >= 0; i--) {
            String id = ID_PREFIX + names.get(i);
            if (repo.isAvailable(id)) {
                merged.add(id);
            }
        }
        if (merged.equals(current)) {
            return;
        }
        repo.setSelected(merged);
        LOGGER.info("[OutlinePackManager] 轮廓包选择变更: {}", merged);
        // 渲染线程安全提交重载(reloadResourcePacks 内部会重新发现本管理器的包)
        mc.execute(mc::reloadResourcePacks);
    }
}
