package com.enchantedoutlines.mod.config;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import javax.imageio.ImageIO;

import com.enchantedoutlines.mod.EnchantedOutlines;
import com.enchantedoutlines.mod.outline.OutlinePackManager;
import com.enchantedoutlines.mod.platform.Platform;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;


/**
 * 轮廓包选择界面(v0.3.1 round 2,2026-12-06 图标优先改版):
 * <b>内置效果展柜</b>(固定顶部,三张单行卡 = 程序化轮廓 / 半透明轮廓 / RPG 虹灯,
 * 卡片紧凑竖排:包图标在上、名称与描述在下 —— 内置卡用 JAR 资源图标(可被资源包覆盖),
 * 右上角「预览」小按钮)+ <b>外部轮廓包列表</b>(紧凑行:图标 + 名称 + 描述一行,
 * 行尾「预览」小按钮,宽屏双列)。
 * <p>
 * 交互:卡片/行点击选择(单选,点击已选中项 = 回到内置程序化轮廓);卡/行上的
 * 「预览」小按钮打开 {@link OutlinePackPreviewScreen}(预览该卡对应的包,
 * <b>不改变 working 选择</b>,命中优先于选卡——评审 #2);外部区滚动带惯性
 * (帧驱动指数衰减,拖动滚动条绕过);拖放 zip/文件夹即复制添加;
 * 「应用」/「完成」写回 {@link Config#OUTLINE_PACKS} 并触发仓库同步。
 * 外部包显示真实 pack.png,不做伪造预览。按钮统一 ThemedButton。
 * 配色与 {@link EnchantedConfigScreen} 同源(深海暗色 + 琥珀金);图标经 ImageIO
 * 读取(铁律 1)注册为 DynamicTexture,界面关闭时释放。
 */
public class OutlinePackSelectScreen extends Screen {

    private static final String PREFIX = "enchanted_outlines.outlinepacks.";

    // ==================== 布局(双区展柜) ====================
    private static final int BUILTIN_TOP = 44;
    private static final int BUILTIN_CARD_HEIGHT = 94;
    private static final int BUILTIN_ICON = 40;
    /** 内置卡数量(程序化轮廓 / 半透明轮廓 / RPG 虹灯;卡列表前几张为内置)。 */
    private static final int BUILTIN_COUNT = 3;
    /** 窄窗守卫生效阈值:卡片宽 < 96 时 mini「预览」按钮会压住 40px 图标 → 不绘制按钮。 */
    private static final int BUILTIN_PREVIEW_MIN_CARD_W = 96;
    /** 卡/行 mini「预览」按钮尺寸。 */
    private static final int PREVIEW_BTN_W = 40;
    private static final int PREVIEW_BTN_H = 16;
    private static final int EXT_TOP_GAP = 18;
    private static final int EXT_ROW_HEIGHT = 44;
    private static final int EXT_ICON = 36;
    private static final int CARD_GAP = 10;
    /** 滚动惯性:帧衰减系数(评审 #5:单一驱动点 = render 帧驱动)。 */
    private static final double SCROLL_DECAY = 0.85;

    // ==================== 主题(与 EnchantedConfigScreen 同源) ====================
    private static final int BG = 0xFF0A0D12;
    private static final int PANEL = 0xFF10141A;
    private static final int PANEL_BORDER = 0xFF1C212B;
    private static final int ACCENT = 0xFFE0A54F;
    private static final int LABEL = 0xFFC8CDD4;
    private static final int HINT = 0xFF6E7682;
    private static final int SCROLLBAR_TRACK = 0x10FFFFFF;
    private static final int SCROLLBAR_THUMB = 0x55E0A54F;
    private static final int CARD_HOVER = 0xFF161B24;

    /** 内置程序化轮廓卡的特殊名(「内置 · 程序化轮廓」,不可能与文件夹重名;旧名 "PPR" 已弃用)。 */
    private static final String BUILTIN_NAME = Config.BUILTIN_PROCEDURAL;

    /** 内置 RPG 虹灯包的特殊名(不可能与文件夹重名)。 */
    private static final String BUILTIN_RAINBOW = Config.BUILTIN_RPG_RAINBOW;

    /** 内置半透明轮廓包的特殊名(不可能与文件夹重名)。 */
    private static final String BUILTIN_TRANSLUCENT = Config.BUILTIN_TRANSLUCENT;

    /** 卡片类型(评审 #4:kind 字段替代 name 字符串比较,供预览屏分流)。 */
    private enum Kind { BUILTIN, TRANSLUCENT, RAINBOW, EXTERNAL }

    /**
     * 卡片数据(不可变)。
     *
     * @param name        包名(builtin 卡为 {@link #BUILTIN_NAME})
     * @param description 描述纯文本(builtin 卡取翻译键,界面打开时定值)
     * @param iconPath    pack.png 路径(仅文件夹包;zip 包与内置卡为 null)
     * @param packRoot    包根路径(外部包 = 文件夹/zip,预览屏读包内定义与 zip 包图标用;内置卡 null)
     * @param kind        卡片类型(内置程序化 / 内置虹灯 / 外部包)
     */
    private record Card(String name, String description, Path iconPath, Path packRoot, Kind kind) {
    }

    private final Screen parent;
    private List<Card> cards = List.of();
    /** 工作副本:当前选中的包条目(内置程序化轮廓 / 内置 RPG 虹灯 / 外部包名);永不为 null。 */
    private String working;
    /** 外部包列表滚动偏移(仅外部区滚动,内置展柜固定)。 */
    private int scrollOffset;
    /** 滚动惯性速度(帧驱动衰减;拖动滚动条时置零)。 */
    private double scrollVel;
    private boolean draggingScrollbar;

    /** mini「预览」按钮命中矩形(render 时收集,click 时判定;评审 #2 命中优先)。 */
    private final List<PreviewRect> previewRects = new ArrayList<>();

    /** mini 预览按钮命中矩形(卡/行索引 + 屏幕矩形)。 */
    private record PreviewRect(int x, int y, int w, int h, int cardIndex) {
    }

    /** 已注册的图标纹理(界面关闭时释放)。 */
    private final List<ResourceLocation> iconTextures = new ArrayList<>();
    /** 图标原始尺寸(包名 → [宽,高]),blit 需要纹理真实尺寸。 */
    private final java.util.Map<String, int[]> iconSizes = new java.util.HashMap<>();
    /** 外部包名 → 已注册图标纹理 id(包名可含中文/大写/空格,不能直接拼进 ResourceLocation 路径)。 */
    private final java.util.Map<String, ResourceLocation> iconIds = new java.util.HashMap<>();
    /** 内置卡程序图标(主菜单等无法实时预览时的降级显示)。 */
    private ResourceLocation builtinIconId;
    private ResourceLocation rainbowIconId;
    private ResourceLocation translucentIconId;

    public OutlinePackSelectScreen(Screen parent) {
        super(Component.translatable(PREFIX + "title"));
        this.parent = parent;
    }

    // ==================== 生命周期 ====================

    @Override
    protected void init() {
        rebuildCards();
        this.working = Config.outlinePackEntry();
        this.scrollOffset = 0;

        int centerX = this.width / 2;
        this.addRenderableWidget(ThemedButton.themed(Component.translatable(PREFIX + "openFolder"), b -> {
                    OutlinePackManager.openFolder();
                    rebuildCards();
                })
                .bounds(centerX - 155, this.height - 66, 310, 20));
        this.addRenderableWidget(ThemedButton.themed(CommonComponents.GUI_CANCEL, b -> onClose())
                .bounds(centerX - 155, this.height - 42, 100, 20));
        this.addRenderableWidget(ThemedButton.themed(Component.translatable(PREFIX + "apply"), b -> {
                    applySelection();
                    onClose();
                })
                .bounds(centerX - 50, this.height - 42, 100, 20));
        this.addRenderableWidget(ThemedButton.primary(CommonComponents.GUI_DONE, b -> {
                    applySelection();
                    onClose();
                })
                .bounds(centerX + 55, this.height - 42, 100, 20));
    }

    /** 重扫包目录并加载图标纹理(旧纹理先释放)。 */
    private void rebuildCards() {
        releaseIcons();
        List<Card> list = new ArrayList<>();
        // 内置程序化轮廓卡(抽离为"内置资源包"的 UI 形态,2026-12-05):
        // 选中 = 停用全部覆盖,描边回到 mod 内置 outline shader;永远排在首位
        list.add(new Card(BUILTIN_NAME,
                Component.translatable(PREFIX + "builtin.desc").getString(),
                null, null, Kind.BUILTIN));
        // 内置半透明轮廓包(2027-01-02):半透明渐隐风格从全局配置升格为风格内置包
        list.add(new Card(BUILTIN_TRANSLUCENT,
                Component.translatable(PREFIX + "builtinTranslucent.desc").getString(),
                null, null, Kind.TRANSLUCENT));
        // 内置 RPG 虹灯包(v0.3.1):配置开关升格为可选内置包,预览屏逐帧变色
        list.add(new Card(BUILTIN_RAINBOW,
                Component.translatable(PREFIX + "builtinRainbow.desc").getString(),
                null, null, Kind.RAINBOW));
        for (OutlinePackManager.PackCandidate candidate : OutlinePackManager.scanPacks()) {
            Path root = candidate.path();
            Path icon = candidate.zip() ? null : root.resolve("pack.png");
            if (icon != null && !Files.isRegularFile(icon)) {
                icon = null; // 文件夹包未提供 pack.png:画占位块(zip 包图标在 registerIcon 内从压缩包读)
            }
            list.add(new Card(candidate.displayName(),
                    OutlinePackManager.readDescription(root, candidate.zip()),
                    icon, candidate.path(), Kind.EXTERNAL));
        }
        registerBuiltinIcon();
        registerTranslucentIcon();
        registerRainbowIcon();
        this.cards = List.copyOf(list);
        for (int i = BUILTIN_COUNT; i < this.cards.size(); i++) {
            // 外部包纹理 id 用序号而非包名:中文/大写/空格包名拼进 ResourceLocation 路径会抛异常
            registerIcon(this.cards.get(i),
                    Platform.id(EnchantedOutlines.MODID, "outlinepack_icon/external_" + (i - BUILTIN_COUNT)));
        }
        clampScroll();
    }

    /** 内置算法卡图标:优先打包资源 PNG,资源缺失才程序绘制兜底。 */
    private void registerBuiltinIcon() {
        if (registerBuiltinIconFromResource(BUILTIN_NAME, "builtin_procedural.png")) {
            return;
        }
        try {
            int s = 128;
            com.mojang.blaze3d.platform.NativeImage img =
                    new com.mojang.blaze3d.platform.NativeImage(
                            com.mojang.blaze3d.platform.NativeImage.Format.RGBA, s, s, false);
            for (int y = 0; y < s; y++) {
                for (int x = 0; x < s; x++) {
                    int dx = x - s / 2, dy = y - s / 2;
                    double dist = Math.sqrt(dx * dx + dy * dy);
                    int argb;
                    if (dist > 56 && dist < 62) {
                        // 金环 #FFE578:setPixelRGBA 收 ABGR 打包(A=FF B=78 G=E5 R=FF),
                        // 写成 RGB 序的 0xFFFFE578 会显示成浅蓝 #78E5FF(2026-12-06 修正)。
                        argb = 0xFF78E5FF;
                    } else if (((x + y) / 12) % 2 == 0) {
                        argb = 0xFF322828; // 暗底扫描线
                    } else {
                        argb = 0xFF201414;
                    }
                    img.setPixelRGBA(x, y, argb);
                }
            }
            ResourceLocation id = Platform.id(EnchantedOutlines.MODID, "outlinepack_icon/" + BUILTIN_NAME);
            this.minecraft.getTextureManager().register(id, new net.minecraft.client.renderer.texture.DynamicTexture(img));
            this.iconTextures.add(id);
            this.iconSizes.put(BUILTIN_NAME, new int[] {s, s});
            this.builtinIconId = id;
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 内置算法图标生成失败: {}", e.getMessage());
        }
    }

    /** 内置半透明轮廓包图标:优先打包资源 PNG,资源缺失才程序绘制兜底。 */
    private void registerTranslucentIcon() {
        if (registerBuiltinIconFromResource(BUILTIN_TRANSLUCENT, "builtin_translucent.png")) {
            return;
        }
        try {
            int s = 128;
            com.mojang.blaze3d.platform.NativeImage img =
                    new com.mojang.blaze3d.platform.NativeImage(
                            com.mojang.blaze3d.platform.NativeImage.Format.RGBA, s, s, false);
            int cx = s / 2, cy = s / 2;
            for (int y = 0; y < s; y++) {
                for (int x = 0; x < s; x++) {
                    double dx = x - cx, dy = y - cy;
                    img.setPixelRGBA(x, y, translucentIconPixel(Math.sqrt(dx * dx + dy * dy)));
                }
            }
            ResourceLocation id = Platform.id(EnchantedOutlines.MODID,
                    "outlinepack_icon/" + BUILTIN_TRANSLUCENT);
            this.minecraft.getTextureManager().register(id,
                    new net.minecraft.client.renderer.texture.DynamicTexture(img));
            this.iconTextures.add(id);
            this.iconSizes.put(BUILTIN_TRANSLUCENT, new int[] {s, s});
            this.translucentIconId = id;
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 内置半透明图标生成失败: {}", e.getMessage());
        }
    }

    /**
     * 半透明轮廓兜底图标单像素(ABGR 打包,与 export_builtin_pack_icons.py 的
     * build_translucent_icon 逐像素同公式):r∈(30,60) 金色 #E0A54F 渐隐环
     * (内 α=0.5 → 外 α=0.2);r≤30 暗内盘;其余暗底。
     *
     * @param dist 到图标中心的像素距离
     * @return ABGR 打包像素
     */
    private static int translucentIconPixel(double dist) {
        if (dist > 30.0 && dist < 60.0) {
            int alpha = (int) Math.round(255.0 * (0.5 - 0.3 * (dist - 30.0) / 30.0));
            return (alpha << 24) | (0x4F << 16) | (0xA5 << 8) | 0xE0;
        }
        if (dist <= 30.0) {
            return 0xFF1C212B;
        }
        return 0xFF0A0D12;
    }

    /** 内置 RPG 虹灯包图标:优先打包资源 PNG,资源缺失才程序绘制兜底。 */
    private void registerRainbowIcon() {
        if (registerBuiltinIconFromResource(BUILTIN_RAINBOW, "builtin_rpg_rainbow.png")) {
            return;
        }
        try {
            int s = 128;
            com.mojang.blaze3d.platform.NativeImage img =
                    new com.mojang.blaze3d.platform.NativeImage(
                            com.mojang.blaze3d.platform.NativeImage.Format.RGBA, s, s, false);
            int cx = s / 2, cy = s / 2;
            for (int y = 0; y < s; y++) {
                for (int x = 0; x < s; x++) {
                    double dx = x - cx, dy = y - cy;
                    double dist = Math.sqrt(dx * dx + dy * dy);
                    int argb;
                    if (dist > 44 && dist < 60) {
                        // 彩虹环:按角度取 HSB 颜色
                        float hue = (float) ((Math.atan2(dy, dx) / (2 * Math.PI) + 1.0) % 1.0);
                        int rgb = java.awt.Color.HSBtoRGB(hue, 1.0f, 1.0f);
                        argb = 0xFF000000 | rgb;
                    } else if (dist < 26) {
                        argb = 0xFF181C22; // 暗色内盘
                    } else {
                        argb = 0xFF241E2E; // 暗底
                    }
                    img.setPixelRGBA(x, y, argb);
                }
            }
            ResourceLocation id = Platform.id(EnchantedOutlines.MODID, "outlinepack_icon/" + BUILTIN_RAINBOW);
            this.minecraft.getTextureManager().register(id,
                    new net.minecraft.client.renderer.texture.DynamicTexture(img));
            this.iconTextures.add(id);
            this.iconSizes.put(BUILTIN_RAINBOW, new int[] {s, s});
            this.rainbowIconId = id;
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 内置虹灯图标生成失败: {}", e.getMessage());
        }
    }

    /**
     * 载入内置卡图标资源 PNG(打包在 {@code assets/enchanted_outlines/textures/outlinepack_icon/})。
     * <p>
     * 读法:ResourceManager → {@link ImageIO}(铁律 1:禁 NativeImage.read);资源缺失/损坏
     * 返回 false,调用方回退程序绘制图标(降级路径,不是主路径)。
     *
     * @param name     内置卡名(同时用作运行时纹理 id 尾段)
     * @param fileName 资源文件名(如 {@code builtin_procedural.png})
     * @return true = 已用资源图标注册;false = 资源缺失或读取失败
     */
    private boolean registerBuiltinIconFromResource(String name, String fileName) {
        try {
            ResourceLocation res = Platform.id(EnchantedOutlines.MODID,
                    "textures/outlinepack_icon/" + fileName);
            return this.minecraft.getResourceManager().getResource(res).map(resource -> {
                try (InputStream in = resource.open()) {
                    BufferedImage image = ImageIO.read(in);
                    if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                        return false;
                    }
                    registerBuiltinIconImage(name, image);
                    return true;
                } catch (IOException e) {
                    EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 内置卡图标资源读取失败: {}", res);
                    return false;
                }
            }).orElse(false);
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 内置卡图标资源加载异常: {}", e.getMessage());
            return false;
        }
    }

    /** BufferedImage → NativeImage → DynamicTexture,注册为内置卡图标纹理。 */
    private void registerBuiltinIconImage(String name, BufferedImage image) {
        com.mojang.blaze3d.platform.NativeImage nativeImage =
                new com.mojang.blaze3d.platform.NativeImage(
                        com.mojang.blaze3d.platform.NativeImage.Format.RGBA,
                        image.getWidth(), image.getHeight(), false);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                nativeImage.setPixelRGBA(x, y, argbToAbgr(image.getRGB(x, y)));
            }
        }
        ResourceLocation id = Platform.id(EnchantedOutlines.MODID, "outlinepack_icon/" + name);
        this.minecraft.getTextureManager().register(id, new DynamicTexture(nativeImage));
        this.iconTextures.add(id);
        this.iconSizes.put(name, new int[] {image.getWidth(), image.getHeight()});
        if (BUILTIN_NAME.equals(name)) {
            this.builtinIconId = id;
        } else if (BUILTIN_RAINBOW.equals(name)) {
            this.rainbowIconId = id;
        } else if (BUILTIN_TRANSLUCENT.equals(name)) {
            this.translucentIconId = id;
        }
    }

    /**
     * ARGB(ImageIO getRGB) → ABGR(NativeImage.setPixelRGBA 口径)通道转换。
     * 直接把 getRGB 传给 setPixelRGBA 会红蓝互换(与 AGENTS.md 3.5 事故 B 同源),2027-01-02 修复。
     *
     * @param argb ARGB 打包值(0xAARRGGBB)
     * @return ABGR 打包值(0xAABBGGRR)
     */
    private static int argbToAbgr(int argb) {
        return (argb & 0xFF000000) | ((argb & 0xFF) << 16) | (argb & 0xFF00) | ((argb >> 16) & 0xFF);
    }

    /**
     * 读取包图标并注册为 DynamicTexture(铁律 1:ImageIO,禁 NativeImage.read)。
     * 文件夹包读包根 pack.png,zip 包从压缩包内读 pack.png。
     *
     * @param card 外部包卡片
     * @param id   已分配的安全纹理 id(包名可含中文/大写/空格,不得拼进 ResourceLocation 路径)
     */
    private void registerIcon(Card card, ResourceLocation id) {
        try {
            BufferedImage image = null;
            if (card.iconPath() != null) {
                image = ImageIO.read(card.iconPath().toFile());
            } else if (card.packRoot() != null && Files.isRegularFile(card.packRoot())) {
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(card.packRoot().toFile())) {
                    java.util.zip.ZipEntry entry = zip.getEntry("pack.png");
                    if (entry != null) {
                        try (InputStream in = zip.getInputStream(entry)) {
                            image = ImageIO.read(in);
                        }
                    }
                }
            }
            if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                return; // 包未提供 pack.png 或无法解码:画占位块
            }
            com.mojang.blaze3d.platform.NativeImage nativeImage =
                    new com.mojang.blaze3d.platform.NativeImage(com.mojang.blaze3d.platform.NativeImage.Format.RGBA, image.getWidth(), image.getHeight(), false);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    nativeImage.setPixelRGBA(x, y, argbToAbgr(image.getRGB(x, y)));
                }
            }
            this.minecraft.getTextureManager().register(id, new DynamicTexture(nativeImage));
            this.iconTextures.add(id);
            this.iconIds.put(card.name(), id);
            this.iconSizes.put(card.name(), new int[] {image.getWidth(), image.getHeight()});
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 读取轮廓包图标失败: {}: {}",
                    card.name(), e.getMessage());
        }
    }

    private void releaseIcons() {
        if (this.minecraft != null) {
            for (ResourceLocation id : this.iconTextures) {
                this.minecraft.getTextureManager().release(id);
            }
        }
        this.iconTextures.clear();
        this.iconSizes.clear();
        this.iconIds.clear();
        this.builtinIconId = null;
        this.rainbowIconId = null;
        this.translucentIconId = null;
    }

    @Override
    public void removed() {
        releaseIcons();
        super.removed();
    }

    /** 把工作副本写回配置(单条目)并触发仓库同步(有变更才重载)。 */
    private void applySelection() {
        Config.setOutlinePackEntry(this.working);
        Config.save();
        OutlinePackManager.syncSelection();
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }

    // ==================== 几何(双区展柜) ====================

    private int gridWidth() {
        return Math.min(560, this.width - 80);
    }

    private int gridLeft() {
        return (this.width - gridWidth()) / 2;
    }

    /** 内置展柜卡宽(三张并排)。 */
    private int builtinCardWidth() {
        return (gridWidth() - (BUILTIN_COUNT - 1) * CARD_GAP) / BUILTIN_COUNT;
    }

    /** 第 i 张内置卡的屏幕 x。 */
    private int builtinCardX(int i) {
        return gridLeft() + i * (builtinCardWidth() + CARD_GAP);
    }

    /** 内置区命中判定:返回卡片下标;未命中返回 -1。 */
    private int builtinCardAt(double mx, double my) {
        if (my < BUILTIN_TOP || my >= builtinBottom()) {
            return -1;
        }
        int bw = builtinCardWidth();
        for (int i = 0; i < BUILTIN_COUNT && i < this.cards.size(); i++) {
            int x = builtinCardX(i);
            if (mx >= x && mx < x + bw) {
                return i;
            }
        }
        return -1;
    }

    private int builtinBottom() {
        return BUILTIN_TOP + BUILTIN_CARD_HEIGHT;
    }

    private int extTop() {
        return builtinBottom() + EXT_TOP_GAP;
    }

    /** 外部包列表区底(按钮区之上)。 */
    private int extBottom() {
        return this.height - 66;
    }

    /** 外部包列数:宽屏双列,窄屏单列。 */
    private int extCols() {
        return gridWidth() >= 480 ? 2 : 1;
    }

    private int extRowWidth() {
        return (gridWidth() - (extCols() - 1) * CARD_GAP) / extCols();
    }

    /** 外部包数量(卡列表前 {@link #BUILTIN_COUNT} 张为内置)。 */
    private int extCount() {
        return Math.max(0, this.cards.size() - BUILTIN_COUNT);
    }

    private int extRowCount() {
        return (extCount() + extCols() - 1) / extCols();
    }

    private int extContentHeight() {
        return extRowCount() * (EXT_ROW_HEIGHT + CARD_GAP);
    }

    private int extViewportHeight() {
        return Math.max(0, extBottom() - extTop());
    }

    private int maxScroll() {
        return Math.max(0, extContentHeight() - extViewportHeight());
    }

    private int scrollbarX() {
        return gridLeft() + gridWidth() + 6;
    }

    private int thumbHeight() {
        int viewport = extViewportHeight();
        int content = extContentHeight();
        if (content <= 0) {
            return viewport;
        }
        return Math.max(20, viewport * viewport / content);
    }

    private int thumbY() {
        int track = extViewportHeight() - thumbHeight();
        int max = maxScroll();
        return max == 0 ? extTop() : extTop() + this.scrollOffset * track / max;
    }

    private void clampScroll() {
        this.scrollOffset = Mth.clamp(this.scrollOffset, 0, maxScroll());
    }

    // ==================== 输入 ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // mini「预览」按钮命中优先于选卡(评审 #2:预览不改变 working)
        for (PreviewRect rect : this.previewRects) {
            if (mouseX >= rect.x() && mouseX < rect.x() + rect.w()
                    && mouseY >= rect.y() && mouseY < rect.y() + rect.h()) {
                Card card = this.cards.get(rect.cardIndex());
                this.minecraft.setScreen(new OutlinePackPreviewScreen(this, card.name(), toPreviewKind(card), card.packRoot()));
                return true;
            }
        }
        // 滚动条(外部区;拖动绕过惯性)
        int sx = scrollbarX();
        if (mouseX >= sx && mouseX < sx + 6 && mouseY >= extTop() && mouseY < extBottom()) {
            this.draggingScrollbar = true;
            this.scrollVel = 0;
            int thumb = thumbHeight();
            int track = extViewportHeight() - thumb;
            if (track > 0) {
                this.scrollOffset = (int) ((mouseY - extTop() - thumb / 2.0) / track * maxScroll());
                clampScroll();
            }
            return true;
        }
        // 内置展柜(三张单行卡,固定不滚动)
        int builtinIndex = builtinCardAt(mouseX, mouseY);
        if (builtinIndex >= 0) {
            selectCard(this.cards.get(builtinIndex));
            return true;
        }
        // 外部包列表(行主序:col + row*cols)
        int left = gridLeft();
        if (mouseX >= left && mouseX < left + gridWidth() && mouseY >= extTop() && mouseY < extBottom()) {
            int cols = extCols();
            int rowW = extRowWidth();
            int col = (int) (mouseX - left) / (rowW + CARD_GAP);
            int row = (int) (mouseY - extTop() + this.scrollOffset) / (EXT_ROW_HEIGHT + CARD_GAP);
            int index = BUILTIN_COUNT + row * cols + col;
            if (col < cols && index >= BUILTIN_COUNT && index < this.cards.size()) {
                selectCard(this.cards.get(index));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** Card.kind → 预览屏 Kind。 */
    private static OutlinePackPreviewScreen.Kind toPreviewKind(Card card) {
        return switch (card.kind()) {
            case BUILTIN -> OutlinePackPreviewScreen.Kind.BUILTIN;
            case TRANSLUCENT -> OutlinePackPreviewScreen.Kind.TRANSLUCENT;
            case RAINBOW -> OutlinePackPreviewScreen.Kind.RAINBOW;
            case EXTERNAL -> OutlinePackPreviewScreen.Kind.EXTERNAL;
        };
    }

    /** 单选语义:内置卡 = 切到对应内置算法;普通卡 = 切到该包(再点一次 = 回内置程序化轮廓)。 */
    private void selectCard(Card card) {
        if (card.name().equals(this.working)) {
            this.working = BUILTIN_NAME;
        } else {
            this.working = card.name();
        }
    }

    /** 帧驱动滚动惯性(评审 #5:render 每帧衰减;拖动滚动条时绕过)。 */
    private void applyScrollInertia() {
        if (this.draggingScrollbar || this.scrollVel == 0) {
            return;
        }
        this.scrollOffset = Mth.clamp(this.scrollOffset + (int) this.scrollVel, 0, maxScroll());
        this.scrollVel *= SCROLL_DECAY;
        if (Math.abs(this.scrollVel) < 0.5) {
            this.scrollVel = 0;
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (this.draggingScrollbar) {
            int thumb = thumbHeight();
            int track = extViewportHeight() - thumb;
            if (track > 0) {
                this.scrollOffset = (int) ((mouseY - extTop() - thumb / 2.0) / track * maxScroll());
                clampScroll();
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        this.draggingScrollbar = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        // 惯性:滚轮改为给速度增量(衰减在 render 帧驱动,评审 #5)
        this.scrollVel = Mth.clamp(this.scrollVel - scrollY * 18, -80, 80);
        return true;
    }

    // ==================== 拖放添加 ====================

    @Override
    public void onFilesDrop(List<Path> files) {
        try {
            java.io.File dir = OutlinePackManager.packsDir().toFile();
            if (!dir.exists() && !dir.mkdirs()) {
                EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 无法创建轮廓包目录 {}, 拖放被忽略", dir);
                return;
            }
            int added = 0;
            for (Path file : files) {
                String name = file.getFileName().toString();
                boolean zip = name.toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
                if (!zip && !Files.isDirectory(file)) {
                    continue; // 只收 zip 与文件夹
                }
                Path target = dir.toPath().resolve(name);
                if (Files.isDirectory(file)) {
                    copyDirectory(file, target);
                } else {
                    Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
                }
                added++;
            }
            if (added > 0) {
                rebuildCards();
                EnchantedOutlines.LOGGER.info("[OutlinePackSelect] 拖放添加了 {} 个轮廓包", added);
            }
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackSelect] 拖放轮廓包失败: {}", e.getMessage());
        }
    }

    /** 递归复制文件夹(拖放文件夹包用)。 */
    private static void copyDirectory(Path from, Path to) throws java.io.IOException {
        try (var walk = Files.walk(from)) {
            for (Path source : walk.toList()) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ==================== 渲染 ====================

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        gui.fill(0, 0, this.width, this.height, BG);
        gui.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);
        gui.drawCenteredString(this.font, currentEntryText()
                        .withStyle(ChatFormatting.GRAY).withStyle(ChatFormatting.ITALIC),
                this.width / 2, 26, 0xFFFFFF);

        int left = gridLeft();

        // 滚动惯性(评审 #5:render 帧驱动)+ mini 预览按钮命中矩形重建
        applyScrollInertia();
        this.previewRects.clear();

        // 内置展柜(固定):三张单行卡 = 程序化轮廓 / 半透明轮廓 / RPG 虹灯
        renderBuiltinGallery(gui, mouseX, mouseY);
        // 极小窗口(外区高度 <= 0)跳过外部区绘制与 scissor,防反向裁剪/重叠按钮
        if (extBottom() > extTop()) {
            renderExternalArea(gui, mouseX, mouseY);
        }
    }

    /** 内置展柜三张卡(单行,固定不滚动)。 */
    private void renderBuiltinGallery(GuiGraphics gui, int mouseX, int mouseY) {
        int bw = builtinCardWidth();
        for (int i = 0; i < BUILTIN_COUNT && i < this.cards.size(); i++) {
            renderBuiltinCard(gui, this.cards.get(i), builtinCardX(i), BUILTIN_TOP, bw,
                    BUILTIN_CARD_HEIGHT, mouseX, mouseY, i);
        }
    }

    /** 外部轮廓包区:标签 + 滚动列表(scissor) + 列表尾提示 + 滚动条。 */
    private void renderExternalArea(GuiGraphics gui, int mouseX, int mouseY) {
        int left = gridLeft();
        gui.drawString(this.font, Component.translatable(PREFIX + "external.label", extCount()),
                left, builtinBottom() + 5, HINT);
        gui.enableScissor(left, extTop(), left + gridWidth(), extBottom());
        int cols = extCols();
        int rowW = extRowWidth();
        int firstRow = this.scrollOffset / (EXT_ROW_HEIGHT + CARD_GAP);
        int visibleRows = extViewportHeight() / (EXT_ROW_HEIGHT + CARD_GAP) + 1;
        for (int row = firstRow; row < Math.min(extRowCount(), firstRow + visibleRows); row++) {
            for (int col = 0; col < cols; col++) {
                int index = BUILTIN_COUNT + row * cols + col;
                if (index >= this.cards.size()) {
                    break;
                }
                int x = left + col * (rowW + CARD_GAP);
                int y = extTop() + row * (EXT_ROW_HEIGHT + CARD_GAP) - this.scrollOffset;
                if (y + EXT_ROW_HEIGHT < extTop() || y > extBottom()) {
                    continue;
                }
                renderExternalRow(gui, this.cards.get(index), x, y, rowW, EXT_ROW_HEIGHT, mouseX, mouseY, index);
            }
        }
        int hintY = extTop() + extContentHeight() - this.scrollOffset;
        if (hintY < extBottom()) {
            gui.drawCenteredString(this.font,
                    Component.translatable(PREFIX + "drop").withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC),
                    this.width / 2, hintY + 4, 0xFFFFFF);
        }
        gui.disableScissor();
        if (maxScroll() > 0) {
            int sx = scrollbarX();
            gui.fill(sx, extTop(), sx + 6, extBottom(), SCROLLBAR_TRACK);
            gui.fill(sx, thumbY(), sx + 6, thumbY() + thumbHeight(), SCROLLBAR_THUMB);
        }
    }

    /** 头部「当前:N」文本(内置卡显示翻译名,外部包显示文件夹名)。 */
    private MutableComponent currentEntryText() {
        if (BUILTIN_NAME.equals(this.working)) {
            return Component.translatable(PREFIX + "builtin.name");
        }
        if (BUILTIN_TRANSLUCENT.equals(this.working)) {
            return Component.translatable(PREFIX + "builtinTranslucent.name");
        }
        if (BUILTIN_RAINBOW.equals(this.working)) {
            return Component.translatable(PREFIX + "builtinRainbow.name");
        }
        return Component.literal(this.working);
    }

    /**
     * 内置卡(单行三列紧凑竖排,2027-01-02):图标 40×40 左上、名称与描述在下方通栏
     * (描述最多 2 行,超出省略号),右上 mini「预览」按钮(窄窗 cardW<96 时不绘制,防压住图标);
     * 选中 = 琥珀金描边 + 金字。
     */
    private void renderBuiltinCard(GuiGraphics gui, Card card, int x, int y, int cardW, int cardH,
                                   int mouseX, int mouseY, int cardIndex) {
        boolean selected = card.name().equals(this.working);
        boolean hovered = mouseX >= x && mouseX < x + cardW && mouseY >= y && mouseY < y + cardH;
        gui.fill(x, y, x + cardW, y + cardH, hovered || selected ? CARD_HOVER : PANEL);
        gui.renderOutline(x, y, cardW, cardH, selected ? ACCENT : PANEL_BORDER);
        drawBuiltinIcon(gui, card, x + 8, y + 8);
        int textW = cardW - 16;
        Component name = Component.translatable(builtinNameKey(card.kind()));
        gui.drawString(this.font, this.font.plainSubstrByWidth(name.getString(), textW),
                x + 8, y + 52, selected ? ACCENT : LABEL);
        drawBuiltinDesc(gui, card.description(), x + 8, y + 66, textW);
        if (cardW >= BUILTIN_PREVIEW_MIN_CARD_W) {
            drawPreviewButton(gui, x + cardW - PREVIEW_BTN_W - 8, y + 6, cardIndex, mouseX, mouseY);
        }
    }

    /** 内置卡图标(按 kind 分流:虹灯 / 半透明 / 程序化;缺纹理画占位块)。 */
    private void drawBuiltinIcon(GuiGraphics gui, Card card, int iconX, int iconY) {
        ResourceLocation icon = switch (card.kind()) {
            case RAINBOW -> this.rainbowIconId;
            case TRANSLUCENT -> this.translucentIconId;
            default -> this.builtinIconId;
        };
        if (icon != null) {
            int[] size = this.iconSizes.getOrDefault(card.name(), new int[] {128, 128});
            blitFullIcon(gui, icon, iconX, iconY, BUILTIN_ICON, size);
        } else {
            gui.fill(iconX, iconY, iconX + BUILTIN_ICON, iconY + BUILTIN_ICON, PANEL_BORDER);
            gui.drawCenteredString(this.font, "?", iconX + BUILTIN_ICON / 2, iconY + BUILTIN_ICON / 2 - 4, HINT);
        }
    }

    /** 内置卡名称翻译键。 */
    private static String builtinNameKey(Kind kind) {
        return switch (kind) {
            case TRANSLUCENT -> PREFIX + "builtinTranslucent.name";
            case RAINBOW -> PREFIX + "builtinRainbow.name";
            default -> PREFIX + "builtin.name";
        };
    }

    /** 内置卡描述:通栏最多 2 行,超出画省略号。 */
    private void drawBuiltinDesc(GuiGraphics gui, String description, int x, int y, int width) {
        List<FormattedCharSequence> lines = this.font.split(FormattedText.of(description), width);
        for (int i = 0; i < Math.min(2, lines.size()); i++) {
            gui.drawString(this.font, lines.get(i), x, y + i * 10, HINT);
        }
        if (lines.size() > 2) {
            gui.drawString(this.font, "…", x + width - 6, y + 20, HINT);
        }
    }

    /** mini「预览」按钮:绘制并登记命中矩形(评审 #2:click 时命中优先于选卡)。 */
    private void drawPreviewButton(GuiGraphics gui, int x, int y, int cardIndex, int mouseX, int mouseY) {
        boolean hovered = mouseX >= x && mouseX < x + PREVIEW_BTN_W && mouseY >= y && mouseY < y + PREVIEW_BTN_H;
        gui.fill(x, y, x + PREVIEW_BTN_W, y + PREVIEW_BTN_H, hovered ? CARD_HOVER : PANEL);
        gui.renderOutline(x, y, PREVIEW_BTN_W, PREVIEW_BTN_H, hovered ? ACCENT : PANEL_BORDER);
        gui.drawCenteredString(this.font, Component.translatable(PREFIX + "preview"),
                x + PREVIEW_BTN_W / 2, y + (PREVIEW_BTN_H - 8) / 2, hovered ? ACCENT : LABEL);
        this.previewRects.add(new PreviewRect(x, y, PREVIEW_BTN_W, PREVIEW_BTN_H, cardIndex));
    }

    /** 外部包紧凑行:图标(36px)+ 名称 + 描述一行截断 + 行尾 mini 预览按钮;悬停 = 完整描述 tooltip。 */
    private void renderExternalRow(GuiGraphics gui, Card card, int x, int y, int rowW, int rowH,
                                   int mouseX, int mouseY, int cardIndex) {
        boolean selected = card.name().equals(this.working);
        boolean hovered = mouseX >= x && mouseX < x + rowW && mouseY >= y && mouseY < y + rowH;
        gui.fill(x, y, x + rowW, y + rowH, hovered ? CARD_HOVER : PANEL);
        gui.renderOutline(x, y, rowW, rowH, selected ? ACCENT : PANEL_BORDER);
        // 图标(36x36):有纹理画纹理,无则画占位块
        ResourceLocation icon = iconTextureFor(card);
        if (icon != null) {
            int[] size = this.iconSizes.getOrDefault(card.name(), new int[] {EXT_ICON, EXT_ICON});
            blitFullIcon(gui, icon, x + 4, y + (rowH - EXT_ICON) / 2, EXT_ICON, size);
        } else {
            gui.fill(x + 4, y + (rowH - EXT_ICON) / 2, x + 4 + EXT_ICON, y + (rowH + EXT_ICON) / 2, PANEL_BORDER);
            gui.drawCenteredString(this.font, "?", x + 4 + EXT_ICON / 2, y + rowH / 2 - 4, HINT);
        }
        int textX = x + 4 + EXT_ICON + 8;
        int textW = rowW - (textX - x) - PREVIEW_BTN_W - 14;
        gui.drawString(this.font, this.font.plainSubstrByWidth(card.name(), textW),
                textX, y + 8, selected ? ACCENT : LABEL);
        gui.drawString(this.font, this.font.plainSubstrByWidth(card.description(), textW),
                textX, y + 24, HINT);
        drawPreviewButton(gui, x + rowW - PREVIEW_BTN_W - 6, y + (rowH - PREVIEW_BTN_H) / 2, cardIndex, mouseX, mouseY);
        if (hovered && !card.description().isEmpty()) {
            this.setTooltipForNextRenderPass(this.font.split(
                    Component.literal(card.description()).withStyle(ChatFormatting.GRAY), 200));
        }
    }

    /**
     * 把整张图标纹理缩放到 size×size 的方框内绘制(完整显示,不裁剪)。
     * <p>
     * 必须使用 11 参 blit(屏幕宽高与纹理取样区域分开传):9 参重载
     * {@code blit(icon, x, y, u, v, uWidth, vHeight, texW, texH)} 会把 uWidth/vHeight
     * 同时当作屏幕尺寸与纹理取样区域 —— 传入显示尺寸(36/64)而贴图为 64/1080 时,
     * 只会画出贴图左上角一小块(2027-01-01 图标只显示一部分事故)。
     *
     * @param gui     GuiGraphics 绘制上下文
     * @param icon    已注册的图标纹理
     * @param x       屏幕 x
     * @param y       屏幕 y
     * @param size    目标方框边长(屏幕像素)
     * @param texSize 纹理原始尺寸 [宽, 高]
     */
    private static void blitFullIcon(GuiGraphics gui, ResourceLocation icon, int x, int y, int size, int[] texSize) {
        gui.blit(icon, x, y, size, size, 0.0F, 0.0F, texSize[0], texSize[1], texSize[0], texSize[1]);
    }

    /** 卡片对应的已注册图标纹理;未注册返回 null。 */
    private ResourceLocation iconTextureFor(Card card) {
        ResourceLocation id = this.iconIds.get(card.name());
        return id != null && this.iconTextures.contains(id) ? id : null;
    }
}
