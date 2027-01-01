package com.enchantedoutlines.mod.config;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.enchantedoutlines.mod.EnchantedOutlines;
import com.enchantedoutlines.mod.outline.ColorResolver;
import com.enchantedoutlines.mod.outline.OutlineDef;
import com.enchantedoutlines.mod.outline.OutlinePackManager;
import com.enchantedoutlines.mod.outline.OutlinePackMeta;
import com.enchantedoutlines.mod.outline.OutlineRenderer;
import com.enchantedoutlines.mod.platform.Platform;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;

/**
 * 轮廓包预览屏(2026-12-06 round 2,方案 B):左侧大预览台(LIVE)+ 右侧物品选择。
 * <ul>
 *   <li>平面物品(钻石剑/弓/附魔书/经验瓶):放大物品图标,经 {@code gui.renderItem}
 *       走本模组 GUI 描边管线;</li>
 *   <li>盔甲(头盔/胸甲/护腿/靴子):<b>盔甲架 3D 实体</b> —— 客户端假 ArmorStand
 *       (不入世界、不 tick),穿附魔钻石甲件,经
 *       {@link InventoryScreen#renderEntityInInventoryFollowsMouse} 渲染,旋转跟随
 *       鼠标;盔甲描边走真实 HumanoidArmorLayer 链路(评审实证 ArmorStandRenderer
 *       注册该层),与游戏内穿戴 100% 同源。</li>
 * </ul>
 * 预览 = 构造传入的包条目,不改变选择界面的 working;取色按 kind 分流:
 * BUILTIN → 当前默认色;RAINBOW → 逐帧彩虹(白色烘焙 + 顶点色,缓存稳定);
 * EXTERNAL → 不覆盖(自然取色——已选中的包用其颜色定义,未选中的包回默认色,
 * 界面注明)。所有预览物品带真实附魔数据组件(渲染层不校验可附魔性)。
 * <b>in-game 守卫(评审 #3)</b>:盔甲架与描边仅在进入世界后可用;主菜单
 * (player/level 为 null)降级为无描边平面图标 + 提示,不构造任何需 Level 的对象。
 */
public class OutlinePackPreviewScreen extends Screen {

    private static final String PREFIX = "enchanted_outlines.outlinepacks.preview.";

    private static final int BG = 0xFF0A0D12;
    private static final int PANEL = 0xFF10141A;
    private static final int PANEL_BORDER = 0xFF1C212B;
    private static final int ACCENT = 0xFFE0A54F;
    private static final int LABEL = 0xFFC8CDD4;
    private static final int HINT = 0xFF6E7682;
    private static final int LIVE = 0xFF72C9C4;
    private static final int CHIP = 0xFF10161D;
    private static final int CHIP_BORDER = 0xFF202A34;
    private static final int CHIP_HOVER = 0xFF161B24;
    private static final int STAGE_BG_A = 0xFF121A22;
    private static final int STAGE_BG_B = 0xFF0E151C;

    private static final int STAGE_SIZE = 200;
    private static final int CHIP_HEIGHT = 22;
    /** chip 宽度(双列网格,8 个物品全部一屏可见,无需滚动)。 */
    private static final int CHIP_WIDTH = 108;
    private static final int CHIP_GAP = 6;
    /** 布局总宽 = 预览台 + 间距 + chips 双列(用于水平居中)。 */
    private static final int LAYOUT_WIDTH = STAGE_SIZE + 14 + CHIP_WIDTH * 2 + CHIP_GAP;

    /** 平面预览物品(均为手持/生成模型,非 BEWLR,评审实证可走 GUI 平面描边)。 */
    private static final Item[] FLAT_ITEMS = {
            net.minecraft.world.item.Items.DIAMOND_SWORD,
            net.minecraft.world.item.Items.BOW,
            net.minecraft.world.item.Items.ENCHANTED_BOOK,
            net.minecraft.world.item.Items.EXPERIENCE_BOTTLE,
    };

    /** 盔甲预览件(下标与 {@link #ARMOR_SLOTS} 一一对应)。 */
    private static final Item[] ARMOR_ITEMS = {
            net.minecraft.world.item.Items.DIAMOND_HELMET,
            net.minecraft.world.item.Items.DIAMOND_CHESTPLATE,
            net.minecraft.world.item.Items.DIAMOND_LEGGINGS,
            net.minecraft.world.item.Items.DIAMOND_BOOTS,
    };

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
    };

    /** 预览的包类型(取色分流)。 */
    public enum Kind { BUILTIN, TRANSLUCENT, RAINBOW, EXTERNAL }

    /** 预览着色器程序名(与 OutlineRenderer.PREVIEW_SHADER_NAME 同值)。 */
    private static final String PREVIEW_SHADER_NAME = "outline_preview";

    private final Screen parent;
    private final String packName;
    private final Kind kind;
    /** 外部包包根路径(文件夹/zip;内置卡为 null)。 */
    private final Path packRoot;
    /** 该包的物品颜色定义(以包内容为准而非当前加载栈,round 2 修复;init 一次性读入)。 */
    private final Map<ResourceLocation, OutlineDef> packDefs = new HashMap<>();

    /** 当前选中的物品(0..3;armorMode 决定平面/盔甲数组)。 */
    private int selectedFlat;
    private int selectedArmor;
    private boolean armorMode;

    /** 盔甲架假实体(仅 in-game 懒创建;不入世界)。 */
    private ArmorStand armorStand;
    /** 外部包热加载打开的 PackResources(removed 时关闭,zip 句柄由 close 释放)。 */
    private PackResources previewPack;

    /**
     * @param parent   返回目标(轮廓包选择界面)
     * @param packName 预览的包条目名(标题显示)
     * @param kind     包类型(取色分流)
     * @param packRoot 外部包包根路径(内置卡传 null)
     */
    public OutlinePackPreviewScreen(Screen parent, String packName, Kind kind, Path packRoot) {
        super(Component.translatable(PREFIX + "title", displayName(packName, kind)));
        this.parent = parent;
        this.packName = packName;
        this.kind = kind;
        this.packRoot = packRoot;
    }

    /** 标题里的包显示名(内置卡翻译名,外部包原名)。 */
    private static String displayName(String packName, Kind kind) {
        return switch (kind) {
            case BUILTIN -> Component.translatable("enchanted_outlines.outlinepacks.builtin.name").getString();
            case TRANSLUCENT -> Component.translatable(
                    "enchanted_outlines.outlinepacks.builtinTranslucent.name").getString();
            case RAINBOW -> Component.translatable("enchanted_outlines.outlinepacks.builtinRainbow.name").getString();
            case EXTERNAL -> packName;
        };
    }

    // ==================== 生命周期 ====================

    @Override
    protected void init() {
        this.addRenderableWidget(ThemedButton.primary(CommonComponents.GUI_BACK, b -> onClose())
                .bounds(this.width / 2 - 60, this.height - 32, 120, 20));
        // 以轮廓包为准(round 2 修复):外部包预览直接读包内定义(含未选中的包),
        // 一次性读入缓存(8 个小 JSON,非渲染热路径);动画定义在渲染时逐帧求值。
        if (this.kind == Kind.EXTERNAL && this.packRoot != null) {
            for (Item item : FLAT_ITEMS) {
                cachePackDef(item);
            }
            for (Item item : ARMOR_ITEMS) {
                cachePackDef(item);
            }
        }
        // 预览热加载(v3.2):被预览包的 shader/meta 热装进预览管线,零全量重载。
        OutlineRenderer.INSTANCE.compilePreviewShader(buildPreviewProvider());
        if (this.kind == Kind.EXTERNAL && this.packRoot != null) {
            OutlinePackMeta.setPreviewOverride(readPackPreviewMeta());
        } else {
            OutlinePackMeta.clearPreviewOverride();
        }
    }

    /** 组装预览资源源:被预览资源优先(包/模组 classpath),当前栈兜底(minecraft: 导入等)。 */
    private ResourceProvider buildPreviewProvider() {
        PackResources primary;
        if (this.kind == Kind.EXTERNAL && this.packRoot != null) {
            PackLocationInfo location = new PackLocationInfo("enchanted_outlines_preview",
                    Component.literal("outline pack preview"), PackSource.BUILT_IN, Optional.empty());
            boolean zip = this.packRoot.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip");
            primary = zip ? new FilePackResources.FileResourcesSupplier(this.packRoot).openPrimary(location)
                    : new PathPackResources.PathResourcesSupplier(this.packRoot).openPrimary(location);
            this.previewPack = primary;
        } else {
            primary = new BuiltinPreviewPack(new PackLocationInfo("enchanted_outlines_builtin_preview",
                    Component.literal("builtin preview"), PackSource.BUILT_IN, Optional.empty()));
        }
        ResourceProvider fallback = Minecraft.getInstance().getResourceManager();
        return previewShaderProvider(primary, fallback);
    }

    /**
     * 预览着色器 provider(评审 #1):拦截 outline_preview.json —— 读原始 outline.json
     * (优先级:被预览资源 → 当前栈),Gson 字段级把 vertex/fragment 改写为
     * outline_preview(绕开 Program 静态同名缓存),vsh/fsh 映射回原始文件字节。
     * 其余资源走"被预览资源优先、当前栈兜底"。
     */
    private static ResourceProvider previewShaderProvider(PackResources primary, ResourceProvider fallback) {
        return rl -> {
            String path = rl.getPath();
            if (path.equals("shaders/core/" + PREVIEW_SHADER_NAME + ".json")) {
                try {
                    ResourceLocation original = Platform.id(rl.getNamespace(), "shaders/core/outline.json");
                    JsonObject json;
                    try (var reader = new java.io.InputStreamReader(
                            openVia(primary, fallback, original).orElseThrow().open(), StandardCharsets.UTF_8)) {
                        json = GsonHelper.fromJson(new Gson(), reader, JsonObject.class);
                    }
                    json.addProperty("vertex", Platform.id(rl.getNamespace(), PREVIEW_SHADER_NAME).toString());
                    json.addProperty("fragment", Platform.id(rl.getNamespace(), PREVIEW_SHADER_NAME).toString());
                    byte[] bytes = new Gson().toJson(json).getBytes(StandardCharsets.UTF_8);
                    return Optional.of(new Resource(primary, () -> new ByteArrayInputStream(bytes)));
                } catch (Exception e) {
                    EnchantedOutlines.LOGGER.warn("[OutlinePackPreview] 预览 json 改写失败: {}", e.getMessage());
                    return Optional.empty();
                }
            }
            if (path.equals("shaders/core/" + PREVIEW_SHADER_NAME + ".vsh")
                    || path.equals("shaders/core/" + PREVIEW_SHADER_NAME + ".fsh")) {
                ResourceLocation original = Platform.id(rl.getNamespace(),
                        path.replace(PREVIEW_SHADER_NAME, "outline"));
                return openVia(primary, fallback, original)
                        .map(resource -> new Resource(primary, resource::open));
            }
            return openVia(primary, fallback, rl)
                    .map(resource -> new Resource(primary, resource::open));
        };
    }

    /** 链式读取:被预览资源优先,当前栈兜底(空 = 两边都没有)。 */
    private static Optional<Resource> openVia(PackResources primary, ResourceProvider fallback,
                                              ResourceLocation rl) {
        IoSupplier<InputStream> supplier = primary.getResource(PackType.CLIENT_RESOURCES, rl);
        if (supplier != null) {
            return Optional.of(new Resource(primary, supplier));
        }
        return fallback.getResource(rl);
    }

    /** 读外部包根的 outline_meta.json → 预览覆盖(缺失/解析失败 = 空覆盖)。 */
    private OutlinePackMeta.PreviewMeta readPackPreviewMeta() {
        try {
            Path metaPath = this.packRoot.resolve("assets/enchanted_outlines/outline_meta.json");
            if (java.nio.file.Files.isRegularFile(metaPath)) {
                JsonObject json = GsonHelper.fromJson(new Gson(),
                        java.nio.file.Files.newBufferedReader(metaPath), JsonObject.class);
                if (json != null) {
                    return OutlinePackMeta.PreviewMeta.from(json);
                }
            }
            if (java.nio.file.Files.isRegularFile(this.packRoot)) {
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(this.packRoot.toFile())) {
                    java.util.zip.ZipEntry entry = zip.getEntry("assets/enchanted_outlines/outline_meta.json");
                    if (entry != null) {
                        JsonObject json = GsonHelper.fromJson(new Gson(),
                                new java.io.InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8),
                                JsonObject.class);
                        if (json != null) {
                            return OutlinePackMeta.PreviewMeta.from(json);
                        }
                    }
                }
            }
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlinePackPreview] 读取包 meta 失败, 预览跟随加载栈: {}", e.getMessage());
        }
        return new OutlinePackMeta.PreviewMeta(null, null, null);
    }

    /** 读入单个物品的包内轮廓定义(未定义不缓存)。 */
    private void cachePackDef(Item item) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        OutlineDef def = OutlinePackManager.readPackOutlineDef(this.packRoot, itemId);
        if (def != null) {
            this.packDefs.put(itemId, def);
        }
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }

    @Override
    public void removed() {
        // 预览热加载清理(shader GL 程序/meta 覆盖/zip 句柄)
        OutlineRenderer.INSTANCE.closePreviewShader();
        OutlinePackMeta.clearPreviewOverride();
        if (this.previewPack != null) {
            try {
                this.previewPack.close();
            } catch (Throwable ignored) {
                // close 失败不影响界面关闭
            }
            this.previewPack = null;
        }
        super.removed();
    }

    /** 是否在游戏中(描边与盔甲架的前提;评审 #3 守卫)。 */
    private boolean inGame() {
        Minecraft mc = this.minecraft;
        return mc != null && mc.player != null && mc.level != null;
    }

    // ==================== 预览取色分流 ====================

    /**
     * 虹灯预览色:直接复用渲染路径的 {@link ColorResolver#rainbowColorAt(ResourceLocation)}
     * (2026-12-13 统一:预览曾自行用 {@code itemId.toString().hashCode()} 算相位,
     * 与渲染的 {@code itemId.hashCode()} 不同 → 预览与实机颜色不一致)。
     */
    private static int rainbowColor(ItemStack stack) {
        return ColorResolver.rainbowColorAt(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /**
     * 预览物品统一携带真实附魔数据组件(渲染层不校验可附魔性,取色/闪波自然工作)。
     * 附魔注册表是动态注册表(1.21+),须经当前世界的 registryAccess 解析 ——
     * 主菜单无 Level,跳过附魔(预览已降级为无描边图标,不影响)。
     */
    private ItemStack enchanted(Item item) {
        ItemStack stack = new ItemStack(item);
        if (inGame()) {
            Holder<Enchantment> holder = this.minecraft.level.registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT)
                    .getOrThrow(Enchantments.PROTECTION);
            stack.enchant(holder, 1);
        }
        return stack;
    }

    // ==================== 渲染 ====================

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        gui.fill(0, 0, this.width, this.height, BG);
        gui.drawCenteredString(this.font, this.title, this.width / 2, 12, LABEL);

        int left = this.width / 2 - LAYOUT_WIDTH / 2;
        int stageY = 40;
        renderStage(gui, left, stageY, left + STAGE_SIZE, stageY + STAGE_SIZE, mouseX, mouseY);
        renderChips(gui, left + STAGE_SIZE + 14, stageY, mouseX, mouseY);

        // 底部说明(外部包颜色来源/主菜单降级)
        Component hint = inGame()
                ? Component.translatable(PREFIX + "hint")
                : Component.translatable(PREFIX + "hintMenu");
        gui.drawCenteredString(this.font, hint, this.width / 2, this.height - 52, HINT);
    }

    /** 预览台:棋盘暗底 + 当前物品(平面放大图标 / 盔甲架 3D)+ LIVE 标。 */
    private void renderStage(GuiGraphics gui, int x1, int y1, int x2, int y2, int mouseX, int mouseY) {
        for (int cy = y1; cy < y2; cy += 16) {
            for (int cx = x1; cx < x2; cx += 16) {
                boolean alt = ((cx - x1) / 16 + (cy - y1) / 16) % 2 == 0;
                gui.fill(cx, cy, Math.min(cx + 16, x2), Math.min(cy + 16, y2), alt ? STAGE_BG_A : STAGE_BG_B);
            }
        }
        gui.renderOutline(x1 - 1, y1 - 1, x2 - x1 + 2, y2 - y1 + 2, PANEL_BORDER);
        if (this.armorMode) {
            renderArmorPreview(gui, x1, y1, x2, y2, mouseX, mouseY);
            gui.drawString(this.font, Component.translatable(PREFIX + "liveArmor"), x1 + 6, y2 - 14, LIVE);
        } else {
            renderItemPreview(gui, enchanted(FLAT_ITEMS[this.selectedFlat]), x1, y1, x2, y2, 4.0f);
            gui.drawString(this.font, Component.translatable(PREFIX + "liveFlat"), x1 + 6, y2 - 14, LIVE);
        }
    }

    /** 平面预览:放大物品图标,经 markPreview 覆盖走 GUI 描边管线(finally 清除)。 */
    private void renderItemPreview(GuiGraphics gui, ItemStack stack, int x1, int y1, int x2, int y2, float scale) {
        int cx = (x1 + x2) / 2;
        int cy = (y1 + y2) / 2;
        OutlineRenderer.markPreview(previewColorOrNull(stack), animatedPreview(stack));
        OutlineRenderer.markPreviewTranslucent(this.kind == Kind.TRANSLUCENT);
        OutlineRenderer.markPreviewThickness(previewThickness(stack, false));
        try {
            PoseStack pose = gui.pose();
            pose.pushPose();
            pose.translate(cx, cy, 0);
            pose.scale(scale, scale, scale);
            gui.renderItem(stack, -8, -8);
            pose.popPose();
        } finally {
            OutlineRenderer.clearPreview();
        }
    }

    /**
     * markPreview 覆盖色(以轮廓包为准,round 2 修复):
     * BUILTIN = 当前默认色;RAINBOW = 逐帧虹灯色;
     * EXTERNAL = <b>被预览包自己的物品颜色定义</b>(未定义 → 默认色,不再取当前加载栈)。
     */
    private Integer previewColorOrNull(ItemStack stack) {
        return switch (this.kind) {
            case BUILTIN, TRANSLUCENT -> Config.defaultColorArgb();
            case RAINBOW -> rainbowColor(stack);
            case EXTERNAL -> externalColor(stack);
        };
    }

    /** 预览厚度:外部包 = 包定义 thickness(未定义 → 全局);内置 = 全局滑条。 */
    private float previewThickness(ItemStack stack, boolean armor) {
        float global = armor ? Config.ARMOR_THICKNESS.get().floatValue() : Config.THICKNESS.get().floatValue();
        if (this.kind != Kind.EXTERNAL) {
            return global;
        }
        OutlineDef def = this.packDefs.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        return def != null && def.thickness() != null ? def.thickness() : global;
    }

    /** 外部包预览色:包内定义(动画定义逐帧求值)→ 默认色兑底。 */
    private Integer externalColor(ItemStack stack) {
        OutlineDef def = this.packDefs.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        if (def == null) {
            return Config.defaultColorArgb();
        }
        return def.isAnimated() ? def.colorAt(System.currentTimeMillis()) : def.color();
    }

    /** 预览是否为逐帧动画取色(虹灯恒真;外部包 = 动画定义)→ 白色烘培 + 顶点色,缓存稳定。 */
    private boolean animatedPreview(ItemStack stack) {
        if (this.kind == Kind.RAINBOW) {
            return true;
        }
        if (this.kind != Kind.EXTERNAL) {
            return false;
        }
        OutlineDef def = this.packDefs.get(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        return def != null && def.isAnimated();
    }

    /**
     * 盔甲预览(方案 B):客户端假 ArmorStand 穿当前选中件,经
     * renderEntityInInventoryFollowsMouse 渲染(旋转跟随鼠标);盔甲描边走真实
     * HumanoidArmorLayer 链路(HumanoidArmorLayerMixin 已接 previewColorOrResolve)。
     * 仅 in-game(评审 #3);主菜单降级为无描边平面图标。
     */
    private void renderArmorPreview(GuiGraphics gui, int x1, int y1, int x2, int y2, int mouseX, int mouseY) {
        if (!inGame()) {
            renderItemPreview(gui, enchanted(ARMOR_ITEMS[this.selectedArmor]), x1, y1, x2, y2, 4.0f);
            return;
        }
        if (this.armorStand == null) {
            this.armorStand = new ArmorStand(this.minecraft.level, 0.0, 0.0, 0.0);
            this.armorStand.setNoBasePlate(true);
            this.armorStand.setShowArms(true);
        }
        for (int i = 0; i < ARMOR_SLOTS.length; i++) {
            this.armorStand.setItemSlot(ARMOR_SLOTS[i],
                    i == this.selectedArmor ? enchanted(ARMOR_ITEMS[i]) : ItemStack.EMPTY);
        }
        ItemStack worn = this.armorStand.getItemBySlot(ARMOR_SLOTS[this.selectedArmor]);
        OutlineRenderer.markPreview(previewColorOrNull(worn), animatedPreview(worn));
        OutlineRenderer.markPreviewTranslucent(this.kind == Kind.TRANSLUCENT);
        OutlineRenderer.markPreviewArmorThickness(previewThickness(worn, true));
        // 盔甲架实体渲染不经 GuiGraphics.renderItem(mixin 的 IN_GUI_RENDER 标记不会置位),
        // 手动置位强制走自定义描边着色器路径(否则开 Iris 时回退世界 emissive 通道)。
        OutlineRenderer.markGuiRender(true);
        try {
            InventoryScreen.renderEntityInInventoryFollowsMouse(gui,
                    x1, y1, x2, y2, (int) ((y2 - y1) * 0.62f), 0.0625F, mouseX, mouseY, this.armorStand);
        } finally {
            OutlineRenderer.markGuiRender(false);
            OutlineRenderer.clearPreview();
        }
    }

    /** 右侧物品选择 chips(平面 4 + 盔甲 4,双列网格一屏可见;选中金边金字)。 */
    private void renderChips(GuiGraphics gui, int x, int y, int mouseX, int mouseY) {
        renderChipSection(gui, x, y, PREFIX + "flat", FLAT_ITEMS, false, mouseX, mouseY);
        renderChipSection(gui, x, y + (CHIP_HEIGHT + CHIP_GAP) * 2 + 18, PREFIX + "armor",
                ARMOR_ITEMS, true, mouseX, mouseY);
    }

    /** 单组 chips:标题 + 双列网格(2×2)。 */
    private void renderChipSection(GuiGraphics gui, int x, int y, String labelKey,
                                   Item[] items, boolean armor, int mouseX, int mouseY) {
        gui.drawString(this.font, Component.translatable(labelKey), x, y, HINT);
        int cy = y + 12;
        for (int i = 0; i < items.length; i++) {
            int cx = x + (i % 2) * (CHIP_WIDTH + CHIP_GAP);
            boolean selected = armor ? (this.armorMode && this.selectedArmor == i)
                    : (!this.armorMode && this.selectedFlat == i);
            boolean hovered = mouseX >= cx && mouseX < cx + CHIP_WIDTH && mouseY >= cy && mouseY < cy + CHIP_HEIGHT;
            gui.fill(cx, cy, cx + CHIP_WIDTH, cy + CHIP_HEIGHT, selected || hovered ? CHIP_HOVER : CHIP);
            gui.renderOutline(cx, cy, CHIP_WIDTH, CHIP_HEIGHT, selected ? ACCENT : CHIP_BORDER);
            Component label = Component.translatable(labelKey + ".item." + itemId(items[i]));
            gui.drawString(this.font, this.font.plainSubstrByWidth(label.getString(), CHIP_WIDTH - 10),
                    cx + 5, cy + (CHIP_HEIGHT - 8) / 2, selected ? ACCENT : LABEL);
            if (i % 2 == 1 || i == items.length - 1) {
                cy += CHIP_HEIGHT + CHIP_GAP;
            }
        }
    }

    private static String itemId(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).getPath();
    }

    // ==================== 输入 ====================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int x = this.width / 2 - LAYOUT_WIDTH / 2 + STAGE_SIZE + 14;
        int stageY = 40;
        if (chipHit(mouseX, mouseY, x, stageY, FLAT_ITEMS.length, false)) {
            return true;
        }
        int armorY = stageY + (CHIP_HEIGHT + CHIP_GAP) * 2 + 18;
        if (chipHit(mouseX, mouseY, x, armorY, ARMOR_ITEMS.length, true)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** chips 命中判定(双列网格,与 renderChipSection 同几何):平面组切 armorMode=false,盔甲组切 true。 */
    private boolean chipHit(double mouseX, double mouseY, int x, int y, int count, boolean armor) {
        int cy = y + 12;
        for (int i = 0; i < count; i++) {
            int cx = x + (i % 2) * (CHIP_WIDTH + CHIP_GAP);
            if (mouseX >= cx && mouseX < cx + CHIP_WIDTH && mouseY >= cy && mouseY < cy + CHIP_HEIGHT) {
                if (armor) {
                    this.armorMode = true;
                    this.selectedArmor = i;
                } else {
                    this.armorMode = false;
                    this.selectedFlat = i;
                }
                return true;
            }
            if (i % 2 == 1 || i == count - 1) {
                cy += CHIP_HEIGHT + CHIP_GAP;
            }
        }
        return false;
    }

    /**
     * 模组自身 classpath 假包(内置预览的资源源;绕过资源包覆盖,评审 v3.1):
     * 仅 Resource.source() 元数据用途,内容经类路径供应商提供,每次 open 重开流。
     */
    private static final class BuiltinPreviewPack implements PackResources {

        private final PackLocationInfo location;

        private BuiltinPreviewPack(PackLocationInfo location) {
            this.location = location;
        }

        @Override
        public PackLocationInfo location() {
            return this.location;
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... names) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            InputStream in = OutlinePackPreviewScreen.class
                    .getResourceAsStream("/assets/" + location.getNamespace() + "/" + location.getPath());
            return in == null ? null : () -> in;
        }

        @Override
        public java.util.Set<String> getNamespaces(PackType type) {
            return java.util.Set.of(EnchantedOutlines.MODID);
        }

        @Override
        public <T> T getMetadataSection(net.minecraft.server.packs.metadata.MetadataSectionSerializer<T> serializer) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path,
                                  PackResources.ResourceOutput output) {
            // 预览专用假包:无列表枚举需求,不输出
        }

        @Override
        public void close() {
            // 无持有资源
        }
    }
}
