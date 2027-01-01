package com.enchantedoutlines.mod.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

import net.neoforged.neoforge.common.ModConfigSpec;

import org.lwjgl.glfw.GLFW;

import com.enchantedoutlines.mod.outline.OutlinePackManager;

/**
 * Enchanted Outlines 配置界面（原生 Screen）。
 * <p>
 * 深色、低饱和、单强调色（琥珀金）的「去 AI 化」主题：无紫色渐变、无过度光晕。
 * 左侧分类导航 + 右侧滚动内容区 + 底部操作栏，入场动画克制（淡入 + 轻微上移）。
 * 每次修改立即写盘（{@link Config#save()}）。
 */
public class EnchantedConfigScreen extends Screen {

    private static final String PREFIX = "enchanted_outlines.config";

    // ==================== 布局 ====================
    private static final int HEADER_HEIGHT = 46;
    private static final int FOOTER_HEIGHT = 50;
    private static final int PADDING = 18;
    private static final int SIDEBAR_WIDTH = 96;
    private static final int CONTENT_LEFT = SIDEBAR_WIDTH + PADDING + 10;
    private static final int ROW_HEIGHT = 36;
    /** 分组小标题行高(标签 + 全宽分隔线,比普通行矮)。 */
    private static final int SECTION_HEIGHT = 26;
    private static final int WIDGET_WIDTH = 150;

    // ==================== 主题：深海暗色 + 琥珀金 ====================
    private static final int BG = 0xFF0A0D12;
    private static final int PANEL = 0xFF10141A;
    private static final int PANEL_TOP_LINE = 0xFF1C212B;
    private static final int DIVIDER = 0xFF1F252D;
    private static final int TITLE = 0xFFE8ECEF;
    private static final int LABEL = 0xFFC8CDD4;
    private static final int HINT = 0xFF6E7682;
    private static final int VALUE = 0xFF95A0AC;
    private static final int ACCENT = 0xFFE0A54F;
    private static final int ACCENT_DARK = 0xFFB07F2E;
    private static final int CATEGORY_SELECTED_BG = 0xFF1A1E26;
    private static final int CATEGORY_HOVER_BG = 0xFF141922;
    private static final int SUCCESS = 0xFF5ECF9A;
    private static final int SCROLLBAR_TRACK = 0x10FFFFFF;
    private static final int SCROLLBAR_THUMB = 0x55E0A54F;

    private final Screen parent;
    private final List<Row> rows = new ArrayList<>();
    private final List<CategoryButton> categoryButtons = new ArrayList<>();

    private int selectedCategory = 0;
    private int scrollOffset = 0;
    /** 滚动惯性速度(render 帧驱动衰减,与轮廓包界面同款,评审 #5 语义)。 */
    private double scrollVel;
    /** 侧边栏分类滚动偏移(小 GUI 高度下按钮越界时滚动)。 */
    private int sidebarScroll;
    private Button doneButton;
    private float savedFlash = 0f;
    private long openTime;
    /** defaultColor 行的 hex 输入框(色块入口画在其左侧;null = 当前分类无该行)。 */
    private EditBox colorRowBox;
    /** defaultColor 行绑定的配置值(色块点击弹出色板时回写)。 */
    private ModConfigSpec.ConfigValue<String> colorRowValue;

    // 分类键:general → colors → items → shaders → compat → advanced
    // (2026-11-01 重排:实验性分类删除,RPG 虹灯转正入「颜色与取色」)
    private static final String[] CATEGORIES = {"general", "packs", "colors", "items", "shaders", "compat", "advanced"};

    public EnchantedConfigScreen(Screen parent) {
        super(Component.translatable(PREFIX + ".title"));
        this.parent = parent;
        this.openTime = System.currentTimeMillis();
    }

    /** 内容行:section=true 为分组小标题(widget 为 null,仅绘制标签与分隔线,加高更矮)。 */
    private record Row(Component label, AbstractWidget widget, boolean section) {

        /** 行高:分组标题 26,普通行 36。 */
        int height() {
            return this.section ? SECTION_HEIGHT : ROW_HEIGHT;
        }
    }

    // ==================== 初始化 ====================

    @Override
    protected void init() {
        super.init();
        this.clearWidgets();
        rows.clear();
        categoryButtons.clear();
        colorRowBox = null;
        colorRowValue = null;
        scrollOffset = 0;

        int panelTop = HEADER_HEIGHT;
        int widgetX = this.width - PADDING - WIDGET_WIDTH;

        // 分类导航（侧边栏）- 按功能分组
        addCategoryButton(0, "general");
        addCategoryButton(1, "packs");
        addCategoryButton(2, "colors");
        addCategoryButton(3, "items");
        addCategoryButton(4, "shaders");
        addCategoryButton(5, "compat");
        addCategoryButton(6, "advanced");

        // 内容行(2026-12-06 滑条化 + 分组小标题:数值行全部换 OutlineSlider;
        // 旧物品混色死配置删除,混色强度/描边不透明度滑条入「颜色与取色」)
        addCategoryRows(panelTop + 12, widgetX);

        // 底部完成按钮(统一主题,round 2)
        doneButton = ThemedButton.primary(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(this.width / 2 - 50, this.height - 32, 100, 20);
        this.addRenderableWidget(doneButton);
    }

    /**
     * 各分类的内容行构建(2026-12-06 拆分自 init —— 行滑条化 + 分组后方法超长,
     * 方法长度门禁;仅移动位置,行内容不变)。
     *
     * @param y       内容区起始 y
     * @param widgetX 控件列 x
     */
    private void addCategoryRows(int y, int widgetX) {
        switch (selectedCategory) {
            case 0 -> addGeneralRows(y, widgetX);
            case 1 -> { // packs 轮廓包(独立选择界面,对齐 Iris 光影包体验)
                // 入口按钮:打开 OutlinePackSelectScreen(内置展柜实时预览 + 拖放 + 打开文件夹)
                y = addButtonRow(y, "outlinePackSelect", widgetX,
                        b -> this.minecraft.setScreen(new OutlinePackSelectScreen(this)));
                // 手动排序入口:逗号分隔文件夹名,顺序 = 优先级(越靠前越高)
                y = addLongTextRow(y, "outlinePacks", Config.OUTLINE_PACKS, widgetX,
                        OutlinePackManager::syncSelection);
            }
            case 2 -> addColorRows(y, widgetX);
            case 3 -> { // items 逐物品规则
                y = addLongTextRow(y, "enabledItems", Config.ENABLED_ITEMS, widgetX);
                y = addLongTextRow(y, "disabledItems", Config.DISABLED_ITEMS, widgetX);
                y = addLongTextRow(y, "itemThicknesses", Config.ITEM_THICKNESSES, widgetX);
                y = addLongTextRow(y, "solidColorItems", Config.SOLID_COLOR_ITEMS, widgetX);
            }
            case 4 -> { // shaders 光影兼容(混色强度滑条已移至「颜色与取色」,2026-12-06)
                y = addBooleanRow(y, "armorPixelColorGlint", Config.ARMOR_PIXEL_COLOR_GLINT, widgetX);
                y = addBooleanRow(y, "outlineExposureReduce", Config.OUTLINE_EXPOSURE_REDUCE, widgetX);
                y = addBooleanRow(y, "irisEmissiveFallback", Config.IRIS_EMISSIVE_FALLBACK, widgetX);
            }
            case 5 -> { // compat 模组兼容
                y = addBooleanRow(y, "taczCompat", Config.ENABLE_TACZ_COMPAT, widgetX);
                y = addSliderRow(y, "taczFirstPersonThicknessScale", Config.TACZ_FIRST_PERSON_THICKNESS_SCALE, 0.5, 4.0, 0.1, widgetX);
                y = addBooleanRow(y, "hazenCompat", Config.ENABLE_HAZEN_COMPAT, widgetX);
                y = addLongTextRow(y, "bewlrNamespaceAdapters", Config.BEWLR_NAMESPACE_ADAPTERS, widgetX);
                y = addBooleanRow(y, "sodiumAnimatedTextureCompat", Config.SODIUM_TEXTURE_COMPAT, widgetX);
            }
            default -> { // advanced 高级(BEWLR 算法与性能)
                y = addSliderRow(y, "bewlr3dScale", Config.BEWLR_3D_SCALE, 0.05, 1.0, 0.05, widgetX);
                y = addBooleanRow(y, "bewlr3dPerCube", Config.BEWLR_3D_PER_CUBE, widgetX);
                y = addBooleanRow(y, "bewlrCaptureV2", Config.BEWLR_CAPTURE_V2, widgetX);
                y = addBooleanRow(y, "bewlrGlobalBufferSwap", Config.BEWLR_GLOBAL_BUFFER_SWAP, widgetX);
                y = addSliderRow(y, "shapeTextureCacheLimit", Config.SHAPE_TEXTURE_CACHE_LIMIT, 32, 2048, 32, widgetX);
            }
        }
    }

    /** general 通用行(拆分自 addCategoryRows,方法长度门禁)。 */
    private void addGeneralRows(int y, int widgetX) {
        y = addBooleanRow(y, "enable", Config.ENABLE, widgetX);
        y = addSectionRow(y, "general.thickness");
        y = addSliderRow(y, "thickness", Config.THICKNESS, 0.0, 8.0, 0.1, widgetX);
        y = addSliderRow(y, "armorThickness", Config.ARMOR_THICKNESS, 0.0, 20.0, 0.5, widgetX);
        y = addFollowableSliderRow(y, "itemFrameThickness", Config.ITEM_FRAME_THICKNESS, 8.0, 0.5, widgetX);
        addFollowableSliderRow(y, "groundThickness", Config.GROUND_THICKNESS, 8.0, 0.5, widgetX);
    }

    /** colors 颜色与取色行(2026-12-06:混色强度/不透明度滑条入本页;拆分自 addCategoryRows)。 */
    private void addColorRows(int y, int widgetX) {
        y = addSectionRow(y, "colors.base");
        y = addColorRow(y, "defaultColor", Config.DEFAULT_COLOR, widgetX);
        y = addMergeModeRow(y, widgetX);
        y = addSectionRow(y, "colors.mapping");
        y = addLongTextRow(y, "enchantColors", Config.ENCHANT_COLORS, widgetX);
        y = addLongTextRow(y, "itemColors", Config.ITEM_COLORS, widgetX);
        y = addBooleanRow(y, "enchantRarityAutoColor", Config.ENCHANT_RARITY_AUTO_COLOR, widgetX);
        y = addLongTextRow(y, "rarityColors", Config.RARITY_COLORS, widgetX);
        y = addSectionRow(y, "colors.dynamic");
        y = addSliderRow(y, "mixStrength", Config.MIX_STRENGTH, 0.0, 100.0, 10.0, widgetX, true);
        y = addSliderRow(y, "outlineOpacity", Config.OUTLINE_OPACITY, 10.0, 100.0, 10.0, widgetX, true);
        y = addBooleanRow(y, "enableRPGRainbow", Config.ENABLE_RPG_RAINBOW, widgetX);
        y = addBooleanRow(y, "disableVanillaGlint", Config.DISABLE_VANILLA_GLINT, widgetX);
        y = addBooleanRow(y, "pulseEffect", Config.PULSE_EFFECT, widgetX);
        addSliderRow(y, "pulseSpeed", Config.PULSE_SPEED, 0.2, 3.0, 0.1, widgetX);
    }

    /** 侧边栏分类按钮步距(动态压缩,下限 18;剩余越界部分由侧边栏滚动搞定)。 */
    private int sidebarStep() {
        int top = HEADER_HEIGHT + 10;
        int bottom = this.height - FOOTER_HEIGHT - 10;
        return Math.max(18, Math.min(30, (bottom - top - 22) / (CATEGORIES.length - 1)));
    }

    /** 侧边栏最大滚动量(内容高 - 可视高)。 */
    private int maxSidebarScroll() {
        int top = HEADER_HEIGHT + 10;
        int bottom = this.height - FOOTER_HEIGHT - 10;
        int contentHeight = (CATEGORIES.length - 1) * sidebarStep() + 22;
        return Math.max(0, contentHeight - (bottom - top));
    }

    private void addCategoryButton(int index, String key) {
        int x = PADDING + 6;
        // 动态步距(round 2:下限 18 + 侧边栏裁剪滚动 —— 修复小 GUI 高度下按钮越界不可滚)
        int top = HEADER_HEIGHT + 10;
        int step = sidebarStep();
        int y = top + index * step - this.sidebarScroll;
        int w = SIDEBAR_WIDTH - 12;
        CategoryButton button = new CategoryButton(selectedCategory == index, x, y, w, 22,
                Component.translatable(PREFIX + ".category." + key), b -> {
                    if (index != selectedCategory) {
                        selectedCategory = index;
                        openTime = System.currentTimeMillis();
                        init();
                    }
                });
        categoryButtons.add(button);
        this.addRenderableWidget(button);
    }

    private int addBooleanRow(int y, String key, ModConfigSpec.BooleanValue value, int widgetX) {
        // 统一主题(round 2):原版 CycleButton → ThemedCycleButton(点击循环 开启/关闭)
        ThemedCycleButton<Boolean> button = new ThemedCycleButton<>(widgetX, y + 4, WIDGET_WIDTH, 20,
                List.of(Boolean.TRUE, Boolean.FALSE),
                value.get() ? 0 : 1,
                v -> Component.translatable(PREFIX + ".value." + (v ? "on" : "off")),
                v -> {
                    value.set(v);
                    markChanged();
                });
        registerRow(key, button);
        return y + ROW_HEIGHT;
    }

    /** 滑条行(double 配置,默认数字显示)。 */
    private int addSliderRow(int y, String key, ModConfigSpec.DoubleValue value, double min, double max,
                             double step, int widgetX) {
        return addSliderRow(y, key, value.get(), min, max, step, widgetX, false, value::set);
    }

    /** 滑条行(double 配置,百分比显示:混色强度/不透明度等 0-100 配置)。 */
    private int addSliderRow(int y, String key, ModConfigSpec.DoubleValue value, double min, double max,
                             double step, int widgetX, boolean percent) {
        return addSliderRow(y, key, value.get(), min, max, step, widgetX, percent, value::set);
    }

    /** 滑条行(int 配置,四舍五入取整:形状纹理缓存上限等)。 */
    private int addSliderRow(int y, String key, ModConfigSpec.IntValue value, double min, double max,
                             double step, int widgetX) {
        return addSliderRow(y, key, value.get(), min, max, step, widgetX, false,
                v -> value.set((int) Math.round(v)));
    }

    /**
     * 「-1 = 跟随全局」滑条变体(展示框/掉落物厚度):滑条最左端 = -1,
     * 显示「跟随全局」;向右为覆盖值。
     *
     * @param value  配置值
     * @param max    覆盖值上限(下限恒为 -1)
     * @param step   步长
     * @param widgetX 控件 x
     * @return 下一行 y
     */
    private int addFollowableSliderRow(int y, String key, ModConfigSpec.DoubleValue value, double max,
                                       double step, int widgetX) {
        return addSliderRow(y, key, value.get(), -1.0, max, step, widgetX, false, value::set);
    }

    /**
     * 滑条行核心(2026-12-06 滑条化):拖动实时生效(仅内存 set),松开/提交才写盘
     * (markChanged) —— 避免拖动期间每帧整文件 save。
     *
     * @param y       行顶 y
     * @param key     配置键(语言键前缀,tooltip 同键 + .tooltip)
     * @param initial 初始值
     * @param min     最小值(-1 语义 = 跟随全局时,最左端显示 followGlobal)
     * @param max     最大值
     * @param step    步长(吸附精度,也决定显示小数位)
     * @param percent true = 值后追加 %(百分 比 类配置)
     * @param onChange 拖动实时回调(仅内存 set,不写盘)
     * @param widgetX 控件 x
     * @return 下一行 y
     */
    private int addSliderRow(int y, String key, double initial, double min, double max, double step,
                             int widgetX, boolean percent, DoubleConsumer onChange) {
        DoubleFunction<String> formatter = v -> {
            if (min <= -1.0 + 1.0e-9 && v <= min + 1.0e-9) {
                return Component.translatable(PREFIX + ".value.followGlobal").getString();
            }
            String num = formatSliderNumber(v, step);
            return percent ? num + "%" : num;
        };
        OutlineSlider slider = new OutlineSlider(widgetX, y + 4, WIDGET_WIDTH, 20,
                initial, min, max, step, onChange, formatter, this::markChanged);
        registerRow(key, slider);
        return y + ROW_HEIGHT;
    }

    /** 滑条数值格式化:小数位 = 步长精度(0.05 → 2 位),整数步长不带小数点。 */
    private static String formatSliderNumber(double v, double step) {
        int decimals = step >= 1.0 ? 0 : (int) Math.ceil(-Math.log10(step));
        if (decimals <= 0) {
            return String.valueOf(Math.round(v));
        }
        return String.format(Locale.ROOT, "%." + decimals + "f", v);
    }

    /**
     * 分组小标题行(非交互):琥珀金标签 + 全宽分隔线,随内容滚动/裁剪。
     *
     * @param y   行顶 y
     * @param key 分组键(语言键 PREFIX + ".section." + key)
     * @return 下一行 y
     */
    private int addSectionRow(int y, String key) {
        rows.add(new Row(Component.translatable(PREFIX + ".section." + key), null, true));
        return y + SECTION_HEIGHT;
    }

    private int addMergeModeRow(int y, int widgetX) {
        ThemedCycleButton<String> button = new ThemedCycleButton<>(widgetX, y + 4, WIDGET_WIDTH, 20,
                List.of("highest", "first"),
                Config.isHighestMerge() ? 0 : 1,
                v -> Component.translatable(PREFIX + ".mergeMode." + v),
                v -> {
                    Config.MERGE_MODE.set(v);
                    markChanged();
                });
        registerRow("mergeMode", button);
        return y + ROW_HEIGHT;
    }

    private int addColorRow(int y, String key, ModConfigSpec.ConfigValue<String> value, int widgetX) {
        // 输入框右移 32px,左侧留出色块入口(render/mouseClicked 按行位置同步绘制,2026-11-01)
        EditBox box = new EditBox(this.font, widgetX + 32, y + 4, WIDGET_WIDTH - 32, 20, Component.empty());
        // 颜色最长 #RRGGBB 共 7 位,限制后多余的字符无法输入
        box.setMaxLength(7);
        box.setResponder(s -> {
            String t = s.trim();
            if (Config.parseHex(t) >= 0 && !t.equalsIgnoreCase(value.get())) {
                value.set(t);
                markChanged();
            }
        });
        box.setValue(value.get());
        this.colorRowBox = box;
        this.colorRowValue = value;
        registerRow(key, box);
        return y + ROW_HEIGHT;
    }

    private int addLongTextRow(int y, String key, ModConfigSpec.ConfigValue<String> value, int widgetX) {
        return addLongTextRow(y, key, value, widgetX, null);
    }

    /**
     * 长文本行(带变更后回调):编辑保存后除写盘/失效缓存外,额外执行 afterChange
     * (轮廓包排序行用它触发仓库同步)。
     */
    private int addLongTextRow(int y, String key, ModConfigSpec.ConfigValue<String> value, int widgetX,
                               Runnable afterChange) {
        ThemedButton button = ThemedButton.themed(Component.literal(truncatePreview(value.get())), b -> {
            this.minecraft.setScreen(new LongTextEditScreen(this,
                    Component.translatable(PREFIX + "." + key),
                    PREFIX + "." + key + ".tooltip", value.get(), newValue -> {
                        value.set(newValue);
                        markChanged();
                        b.setMessage(Component.literal(truncatePreview(newValue)));
                        if (afterChange != null) {
                            afterChange.run();
                        }
                    }));
        }).bounds(widgetX, y + 4, WIDGET_WIDTH, 20);
        registerRow(key, button);
        return y + ROW_HEIGHT;
    }

    /**
     * 普通按钮行(标签在左、按钮在右;label = 调用方给定的文案;统一主题,round 2)。
     */
    private int addButtonRow(int y, String key, int widgetX,
                             java.util.function.Consumer<Button> onPress) {
        ThemedButton button = ThemedButton.themed(Component.translatable(PREFIX + "." + key),
                        b -> onPress.accept(b))
                .bounds(widgetX, y + 4, WIDGET_WIDTH, 20);
        registerRow(key, button);
        return y + ROW_HEIGHT;
    }


    private void registerRow(String key, AbstractWidget widget) {
        widget.setTooltip(Tooltip.create(Component.translatable(PREFIX + "." + key + ".tooltip")));
        rows.add(new Row(Component.translatable(PREFIX + "." + key), widget, false));
        this.addRenderableWidget(widget);
    }

    /** 全部行高总和(滚动上限计算用,含分组标题行)。 */
    private int contentHeight() {
        int height = 0;
        for (Row row : rows) {
            height += row.height();
        }
        return height;
    }

    private static String truncatePreview(String text) {
        if (text == null || text.isEmpty()) {
            return "...";
        }
        return text.length() > 24 ? text.substring(0, 24) + "..." : text;
    }

    // ==================== 渲染 ====================

    @Override
    protected void renderBlurredBackground(float partialTick) {
        // 禁用模糊背景，避免文字糊化
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        float progress = openProgress();
        int alpha = (int) (progress * 255);
        int animY = (int) ((1f - progress) * 10f);

        int panelTop = HEADER_HEIGHT;
        int panelBottom = this.height - FOOTER_HEIGHT;

        // 背景
        gui.fill(0, 0, this.width, this.height, BG);

        // 顶部：强调线 + 标题 + 副标题
        gui.fill(PADDING, panelTop - 2, this.width - PADDING, panelTop - 1, ACCENT);
        gui.drawString(this.font, this.title, PADDING + 2, 14 + animY, (alpha << 24) | (TITLE & 0xFFFFFF));
        gui.drawString(this.font, Component.translatable(PREFIX + ".subtitle"),
                PADDING + 2, 27 + animY, (alpha << 24) | (HINT & 0xFFFFFF));

        // 面板
        gui.fill(PADDING, panelTop, this.width - PADDING, panelBottom, PANEL);
        gui.fill(PADDING, panelTop, this.width - PADDING, panelTop + 1, PANEL_TOP_LINE);
        // 侧边栏分隔线
        gui.fill(CONTENT_LEFT - 8, panelTop, CONTENT_LEFT - 6, panelBottom, DIVIDER);

        // 侧边栏分类按钮(裁剪 + 独立滚动,round 2 修复:小 GUI 高度越界不可滚)
        this.sidebarScroll = Mth.clamp(this.sidebarScroll, 0, maxSidebarScroll());
        gui.enableScissor(PADDING, panelTop + 4, CONTENT_LEFT - 8, panelBottom);
        for (int i = 0; i < categoryButtons.size(); i++) {
            CategoryButton b = categoryButtons.get(i);
            b.setY(HEADER_HEIGHT + 10 - this.sidebarScroll + i * sidebarStep());
            b.render(gui, mouseX, mouseY, partialTick);
        }
        gui.disableScissor();

        // 内容区(裁剪 + 滚动;行驱动定位与分组标题渲染见 renderRows,2026-12-06 拆分)
        renderRows(gui, panelTop, panelBottom, alpha, animY, mouseX, mouseY, partialTick);

        renderScrollbar(gui, panelTop, panelBottom);

        // 底部反馈(仅保留保存提示;滚动提示与完成按钮重叠,已移除)
        if (savedFlash > 0.01f) {
            int flash = (int) (savedFlash * 255);
            gui.drawCenteredString(this.font, Component.translatable(PREFIX + ".saved"),
                    this.width / 2, this.height - 24, (flash << 24) | (SUCCESS & 0xFFFFFF));
        }

        doneButton.render(gui, mouseX, mouseY, partialTick);
    }

    /**
     * 内容行渲染(行驱动定位:分组标题与控件行同一循环,分组行加高更矮;
     * 2026-12-06 拆分自 render —— 行滑条化 + 分组后方法超长,方法长度门禁)。
     */
    private void renderRows(GuiGraphics gui, int panelTop, int panelBottom, int alpha, int animY,
                            int mouseX, int mouseY, float partialTick) {
        applyScrollInertia();
        gui.enableScissor(CONTENT_LEFT, panelTop + 6, this.width - PADDING, panelBottom - 6);

        long elapsed = System.currentTimeMillis() - openTime;
        int cy = panelTop + 12 - scrollOffset + animY;
        int index = 0;
        for (Row row : rows) {
            // 分类切换逐行错峰淡入(round 2):每行延迟 40ms,easeOutCubic,行内容轻微下移入位
            float progress = entryProgress(elapsed, Math.min(index, 10));
            int rowAlpha = (int) (alpha * progress);
            int rowAnimY = (int) ((1f - progress) * 8f);
            if (row.section()) {
                if (cy + row.height() > panelTop && cy < panelBottom) {
                    gui.drawString(this.font, row.label(), CONTENT_LEFT, cy + 4 + rowAnimY,
                            (rowAlpha << 24) | (ACCENT & 0xFFFFFF));
                    gui.fill(CONTENT_LEFT, cy + 17, this.width - PADDING, cy + 18, DIVIDER);
                }
            } else if (row.widget() != null) {
                AbstractWidget w = row.widget();
                w.setY(cy + 6 + rowAnimY);
                w.visible = cy + ROW_HEIGHT > panelTop && cy < panelBottom;
                gui.drawString(this.font, row.label(),
                        CONTENT_LEFT, cy + 8 + rowAnimY, (rowAlpha << 24) | (LABEL & 0xFFFFFF));
                if (w.visible) {
                    w.render(gui, mouseX, mouseY, partialTick);
                }
            }
            cy += row.height();
            index++;
        }
        // defaultColor 行色块入口(2026-11-01):画在行 EditBox 左侧 28px,点击弹出色板
        if (colorRowBox != null && colorRowBox.visible) {
            int sx = colorRowBox.getX() - 32;
            int sy = colorRowBox.getY();
            Integer rgb = Config.parseHex(colorRowValue.get());
            gui.fill(sx, sy, sx + 28, sy + 20, 0xFF000000 | (rgb != null ? rgb : 0x55FFFF));
            boolean hover = mouseX >= sx && mouseX < sx + 28 && mouseY >= sy && mouseY < sy + 20;
            gui.renderOutline(sx - 1, sy - 1, 30, 22, hover ? 0xFFFFFFFF : 0xFF2A2F38);
        }
        gui.disableScissor();
    }

    /** 错峰淡入进度:每行延迟 40ms,220ms easeOutCubic(随 renderRows 逐行调用)。 */
    private static float entryProgress(long elapsed, int index) {
        float t = (elapsed - index * 40f) / 220f;
        t = Math.max(0f, Math.min(1f, t));
        return 1f - (1f - t) * (1f - t) * (1f - t);
    }

    /** 帧驱动滚动惯性(与轮廓包界面同款,评审 #5:单一驱动点 = render)。 */
    private void applyScrollInertia() {
        if (this.scrollVel == 0) {
            return;
        }
        int panelBottom = this.height - FOOTER_HEIGHT;
        int visible = panelBottom - HEADER_HEIGHT - 12;
        int maxScroll = Math.max(0, contentHeight() - visible);
        this.scrollOffset = Mth.clamp(this.scrollOffset + (int) this.scrollVel, 0, maxScroll);
        this.scrollVel *= 0.85;
        if (Math.abs(this.scrollVel) < 0.5) {
            this.scrollVel = 0;
        }
    }

    private void renderScrollbar(GuiGraphics gui, int panelTop, int panelBottom) {
        int contentH = contentHeight();
        int visible = panelBottom - panelTop - 12;
        if (contentH <= visible) {
            return;
        }
        int trackX = this.width - PADDING - 4;
        int trackTop = panelTop + 8;
        int trackH = panelBottom - 8 - trackTop;
        int thumbH = Math.max(18, trackH * visible / contentH);
        int maxScroll = contentH - visible;
        int thumbY = trackTop + (trackH - thumbH) * scrollOffset / Math.max(1, maxScroll);
        gui.fill(trackX, trackTop, trackX + 2, trackTop + trackH, SCROLLBAR_TRACK);
        gui.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, SCROLLBAR_THUMB);
    }

    // ==================== 交互 ====================

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        // 悬停侧边栏 = 滚分类(round 2);悬停内容区 = 滚动条惯性(滚轮给速度增量,衰减在 render)
        if (mouseX < CONTENT_LEFT - 8) {
            this.sidebarScroll = Mth.clamp(this.sidebarScroll - (int) (scrollY * 18), 0, maxSidebarScroll());
            return true;
        }
        this.scrollVel = Mth.clamp(this.scrollVel - scrollY * 18, -80, 80);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        // defaultColor 行色块入口:点击弹出色板选择器
        if (colorRowBox != null && colorRowBox.visible
                && mouseX >= colorRowBox.getX() - 32 && mouseX < colorRowBox.getX() - 4
                && mouseY >= colorRowBox.getY() && mouseY < colorRowBox.getY() + 20) {
            this.minecraft.setScreen(new ColorSwatchScreen(this, colorRowValue.get(), newValue -> {
                colorRowValue.set(newValue);
                markChanged();
            }));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void tick() {
        super.tick();
        savedFlash = Math.max(0f, savedFlash - 0.06f);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }

    private void markChanged() {
        Config.save();
        // 解析缓存(默认色/逐附魔色/逐物品色/禁用列表)只在 ModConfigEvent 时失效,
        // 配置界面修改不会触发该事件 → 必须手动失效,否则改动不生效直到重启/F3+T。
        Config.invalidateCache();
        savedFlash = 1f;
    }

    private float openProgress() {
        long elapsed = System.currentTimeMillis() - openTime;
        float t = Math.min(1f, elapsed / 240f);
        return 1f - (1f - t) * (1f - t) * (1f - t); // easeOutCubic
    }

    // ==================== 滑条（自绘，2026-12-06 滑条化） ====================

    /**
     * 自绘滑条:轨道 + 已填充段 + 拖块,值文本居中显示。
     * 拖动/点击定位(按步长吸附);拖动中仅内存生效(onChangeLive),
     * 松开(commit)才写盘 —— 避免拖动期间每帧整文件 save。
     */
    private final class OutlineSlider extends AbstractWidget {

        private final double min;
        private final double max;
        private final double step;
        private final DoubleConsumer onChangeLive;
        private final DoubleFunction<String> formatter;
        private final Runnable onCommit;
        private double value;
        private boolean dragging;

        /** 拖块悬停/拖动增亮色(round 2 细节动效)。 */
        private static final int THUMB_HOVER = 0xFFFFCE73;

        @SuppressWarnings("this-escape")
        OutlineSlider(int x, int y, int w, int h, double value, double min, double max, double step,
                      DoubleConsumer onChangeLive, DoubleFunction<String> formatter, Runnable onCommit) {
            super(x, y, w, h, Component.empty());
            this.min = min;
            this.max = max;
            this.step = step;
            this.onChangeLive = onChangeLive;
            this.formatter = formatter;
            this.onCommit = onCommit;
            this.value = Mth.clamp(value, min, max);
            setMessage(Component.literal(formatter.apply(this.value)));
        }

        /** 按鼠标 x 定位并吸附到步长;值变化才回调(拖动期间回调频率 ≤ 步长档位)。 */
        private void applyValue(double mouseX) {
            double t = Mth.clamp((mouseX - getX() - 4) / Math.max(1, getWidth() - 8), 0.0, 1.0);
            double raw = this.min + t * (this.max - this.min);
            double snapped = Math.round(raw / this.step) * this.step;
            snapped = Math.round(snapped * 1.0e4) / 1.0e4; // 浮点吸附清理(0.30000000000000004 → 0.3)
            snapped = Mth.clamp(snapped, this.min, this.max);
            if (Math.abs(snapped - this.value) < 1.0e-9) {
                return;
            }
            this.value = snapped;
            setMessage(Component.literal(this.formatter.apply(this.value)));
            this.onChangeLive.accept(this.value);
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int trackY = getY() + 15;
            double t = (this.value - this.min) / Math.max(1.0e-6, this.max - this.min);
            int fillEnd = getX() + 4 + (int) (t * (getWidth() - 8));
            gui.fill(getX() + 4, trackY - 1, getX() + getWidth() - 4, trackY + 1, SCROLLBAR_TRACK);
            gui.fill(getX() + 4, trackY - 1, Math.max(getX() + 4, fillEnd), trackY + 1, ACCENT_DARK);
            int thumbX = Mth.clamp(fillEnd - 3, getX() + 1, getX() + getWidth() - 7);
            gui.fill(thumbX, getY() + 11, thumbX + 6, getY() + 19,
                    this.isHovered() || this.dragging ? THUMB_HOVER : VALUE);
            gui.drawCenteredString(font, getMessage(), getX() + getWidth() / 2, getY() + 3,
                    this.isHovered() || this.dragging ? LABEL : VALUE);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (this.visible && this.active && mouseX >= getX() && mouseX < getX() + getWidth()
                    && mouseY >= getY() && mouseY < getY() + getHeight()) {
                this.dragging = true;
                applyValue(mouseX);
                return true;
            }
            return false;
        }

        @Override
        public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            if (this.dragging) {
                applyValue(mouseX);
                return true;
            }
            return false;
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            if (this.dragging) {
                this.dragging = false;
                this.onCommit.run();
                return true;
            }
            return false;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            narration.add(NarratedElementType.TITLE, this.createNarrationMessage());
        }
    }

    // ==================== 分类按钮（自绘） ====================

    private final class CategoryButton extends Button {
        private final boolean selected;

        CategoryButton(boolean selected, int x, int y, int w, int h,
                       Component message, OnPress onPress) {
            super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
            this.selected = selected;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bg;
            if (selected) {
                bg = CATEGORY_SELECTED_BG;
            } else if (this.isHovered()) {
                bg = CATEGORY_HOVER_BG;
            } else {
                bg = 0xFF10141A;
            }
            gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), bg);
            if (selected) {
                gui.fill(getX(), getY() + 3, getX() + 2, getY() + getHeight() - 3, ACCENT);
            }
            int color = selected ? ACCENT : (this.isHovered() ? TITLE : VALUE);
            gui.drawCenteredString(font, getMessage(), getX() + getWidth() / 2,
                    getY() + (getHeight() - 8) / 2, color);
        }
    }

    // ==================== 长文本二级编辑 ====================

    private static final class LongTextEditScreen extends Screen {

        private final Screen parent;
        private final Component title;
        private final String tooltipKey;
        private final String initial;
        private final Consumer<String> onSave;
        private MultiLineEditBox box;

        LongTextEditScreen(Screen parent, Component title, String tooltipKey, String initial, Consumer<String> onSave) {
            super(title);
            this.parent = parent;
            this.title = title;
            this.tooltipKey = tooltipKey;
            this.initial = initial;
            this.onSave = onSave;
        }

        @Override
        protected void init() {
            // 多行可滚动编辑(2026-11-01,用户反馈:长配置单行编辑无法纵览、tooltip 溢出)。
            // MultiLineEditBox 自带纵向滚动条;无 maxLength 限制(原单行版需 16384 上限),直接 setValue。
            box = new MultiLineEditBox(this.font, this.width / 2 - 200, this.height / 2 - 12, 400, 88,
                    Component.empty(), Component.empty());
            box.setValue(initial);
            this.addRenderableWidget(box);

            this.addRenderableWidget(ThemedButton.themed(
                            Component.translatable(PREFIX + ".save"), b -> {
                                onSave.accept(box.getValue());
                                onClose();
                            })
                    .bounds(this.width / 2 - 100, this.height / 2 + 84, 90, 20));
            this.addRenderableWidget(ThemedButton.themed(CommonComponents.GUI_CANCEL, b -> onClose())
                    .bounds(this.width / 2 + 10, this.height / 2 + 84, 90, 20));
        }

        @Override
        protected void renderBlurredBackground(float partialTick) {
        }

        @Override
        public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            gui.fill(0, 0, this.width, this.height, 0xFF0A0D12);
            gui.fill(this.width / 2 - 220, this.height / 2 - 110, this.width / 2 + 220, this.height / 2 + 112, 0xFF10141A);
            gui.fill(this.width / 2 - 220, this.height / 2 - 110, this.width / 2 + 220, this.height / 2 - 109, ACCENT);
            gui.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 100, LABEL);
            // tooltip 分行绘制(2026-11-01,用户反馈:长 tooltip 单行居中会溢出面板被裁切)。
            // font.split 按面板内宽换行,最多 6 行,超出以省略号截断(完整说明看主界面悬停 tooltip)。
            List<FormattedCharSequence> tipLines =
                    this.font.split(Component.translatable(this.tooltipKey), 400);
            int ty = this.height / 2 - 86;
            for (int i = 0; i < tipLines.size() && i < 6; i++) {
                gui.drawCenteredString(this.font, tipLines.get(i), this.width / 2, ty, HINT);
                ty += 10;
            }
            if (tipLines.size() > 6) {
                gui.drawCenteredString(this.font, Component.literal("..."), this.width / 2, ty, HINT);
            }
            super.render(gui, mouseX, mouseY, partialTick);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                onSave.accept(box.getValue());
                onClose();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public void onClose() {
            this.minecraft.setScreen(parent);
        }
    }

    // ==================== 色板选择器(2026-11-01) ====================

    /**
     * defaultColor 行的色板选择器。
     * <p>
     * 预设 5x5 色块网格 + 当前色预览 + RRGGBB 输入框三向同步:点击色块或输入合法
     * hex 都会更新 current,保存时回调外层写盘。布局与 {@link LongTextEditScreen}
     * 同款二级屏幕风格;面板高度按屏幕自适应(小 GUI 缩放下压缩不越界)。
     */
    private static final class ColorSwatchScreen extends Screen {

        /** 网格单元尺寸(像素)。 */
        private static final int CELL = 20;
        /** 网格单元间距(像素)。 */
        private static final int GAP = 4;
        /** 网格列数。 */
        private static final int COLS = 5;

        /**
         * 预设色板(5x5,描边常用高对比色):灰阶 / 彩虹亮色 / 彩虹深色 / 蓝紫粉 / 金属大地。
         */
        private static final int[] SWATCH_COLORS = {
                0xFFFFFF, 0xBFBFBF, 0x808080, 0x404040, 0x14141A,
                0xFF5555, 0xFFAA00, 0xFFFF55, 0x55FF55, 0x55FFFF,
                0xAA0000, 0xAA5500, 0xAAAA00, 0x00AA00, 0x00AAAA,
                0x5555FF, 0xAA00AA, 0xFF55FF, 0xF0F8FF, 0xFFC0CB,
                0xFFD700, 0xB87333, 0xEDC9AF, 0x87CEEB, 0x9ACD32,
        };

        private final Screen parent;
        private final Consumer<String> onSave;
        /** 当前选中色(RRGGBB,无 # 前缀,大写)。 */
        private String current;
        private EditBox hexBox;

        /**
         * @param parent  返回目标屏幕(外层配置界面)
         * @param initial 初始颜色(可为 #RRGGBB 或 RRGGBB;非法时回退默认粉)
         * @param onSave  保存回调(接收 RRGGBB,外层负责写盘与缓存失效)
         */
        ColorSwatchScreen(Screen parent, String initial, Consumer<String> onSave) {
            super(Component.translatable(PREFIX + ".colorSwatch.title"));
            this.parent = parent;
            this.onSave = onSave;
            String t = initial == null ? "" : initial.trim();
            if (t.startsWith("#")) {
                t = t.substring(1);
            }
            this.current = Config.parseHex(t) >= 0 ? t.toUpperCase(Locale.ROOT) : "FFC0CB";
        }

        /** 面板高度(小 GUI 缩放下压缩,下限 150)。 */
        private int panelHeight() {
            return Math.min(216, Math.max(150, this.height - 30));
        }

        /** 面板顶 y(垂直居中)。 */
        private int panelTop() {
            return (this.height - panelHeight()) / 2;
        }

        /** 色块网格左上角 x(面板内水平居中)。 */
        private int gridLeft() {
            return this.width / 2 - (COLS * CELL + (COLS - 1) * GAP) / 2;
        }

        @Override
        protected void init() {
            int bottom = panelTop() + panelHeight();
            hexBox = new EditBox(this.font, this.width / 2 - 60, bottom - 58, 120, 20, Component.empty());
            // 颜色最长 #RRGGBB 共 7 位,限制后多余的字符无法输入
            hexBox.setMaxLength(7);
            hexBox.setResponder(s -> {
                String t = s.trim();
                if (Config.parseHex(t) >= 0) {
                    current = (t.startsWith("#") ? t.substring(1) : t).toUpperCase(Locale.ROOT);
                }
            });
            hexBox.setValue("#" + current);
            this.addRenderableWidget(hexBox);

            this.addRenderableWidget(ThemedButton.primary(
                            Component.translatable(PREFIX + ".colorSwatch.save"), b -> save())
                    .bounds(this.width / 2 - 100, bottom - 32, 90, 20));
            this.addRenderableWidget(ThemedButton.themed(CommonComponents.GUI_CANCEL, b -> onClose())
                    .bounds(this.width / 2 + 10, bottom - 32, 90, 20));
        }

        /** 保存当前颜色并返回(触发外层 markChanged 写盘)。 */
        private void save() {
            onSave.accept(current);
            onClose();
        }

        @Override
        protected void renderBlurredBackground(float partialTick) {
        }

        @Override
        public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            gui.fill(0, 0, this.width, this.height, 0xFF0A0D12);
            int top = panelTop();
            int bottom = top + panelHeight();
            int left = this.width / 2 - 170;
            int right = this.width / 2 + 170;
            gui.fill(left, top, right, bottom, 0xFF10141A);
            gui.fill(left, top, right, top + 1, ACCENT);
            gui.drawCenteredString(this.font, this.title, this.width / 2, top + 8, LABEL);
            gui.drawCenteredString(this.font, Component.translatable(PREFIX + ".colorSwatch.hint"),
                    this.width / 2, top + 22, HINT);

            // 色块网格(选中色白框,悬停灰框)
            int gx = gridLeft();
            int gy = top + 36;
            for (int i = 0; i < SWATCH_COLORS.length; i++) {
                int cx = gx + (i % COLS) * (CELL + GAP);
                int cy = gy + (i / COLS) * (CELL + GAP);
                String hex = String.format(Locale.ROOT, "%06X", SWATCH_COLORS[i]);
                boolean selected = hex.equalsIgnoreCase(current);
                boolean hovered = mouseX >= cx && mouseX < cx + CELL && mouseY >= cy && mouseY < cy + CELL;
                gui.fill(cx, cy, cx + CELL, cy + CELL, 0xFF000000 | SWATCH_COLORS[i]);
                if (selected || hovered) {
                    gui.renderOutline(cx - 1, cy - 1, CELL + 2, CELL + 2,
                            selected ? 0xFFFFFFFF : 0xFF8A8F98);
                }
            }

            // 当前色预览(hexBox 左侧)
            Integer preview = Config.parseHex(current);
            if (preview != null) {
                gui.fill(this.width / 2 - 100, bottom - 58, this.width / 2 - 66, bottom - 38,
                        0xFF000000 | preview);
                gui.renderOutline(this.width / 2 - 101, bottom - 59, 36, 22,
                        0xFF2A2F38);
            }
            super.render(gui, mouseX, mouseY, partialTick);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            int gx = gridLeft();
            int gy = panelTop() + 36;
            for (int i = 0; i < SWATCH_COLORS.length; i++) {
                int cx = gx + (i % COLS) * (CELL + GAP);
                int cy = gy + (i / COLS) * (CELL + GAP);
                if (mouseX >= cx && mouseX < cx + CELL && mouseY >= cy && mouseY < cy + CELL) {
                    current = String.format(Locale.ROOT, "%06X", SWATCH_COLORS[i]);
                    hexBox.setValue("#" + current);
                    return true;
                }
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                save();
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public void onClose() {
            this.minecraft.setScreen(parent);
        }
    }
}
