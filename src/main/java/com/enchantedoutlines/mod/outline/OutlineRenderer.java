package com.enchantedoutlines.mod.outline;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.enchantedoutlines.mod.EnchantedOutlines;
import com.enchantedoutlines.mod.platform.Platform;
import com.enchantedoutlines.mod.config.Config;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;


import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * 绘制时轮廓描边渲染器(GUI / 物品栏 / 快捷栏)。
 * <p>
 * 原理(参考资源包 Enchantment Outlines 的"描边图层"效果):
 * 在物品本体绘制前,用自定义核心着色器把物品模型的 <b>alpha 遮罩以纯描边色</b>
 * 沿 8 个屏幕方向各偏移 {@code thickness} 像素渲染一次;随后原版正常绘制物品本体
 * 覆盖中心区域,露出的外扩环即"沿物品形状的纯色描边"。
 * <p>
 * 与资源包"为每件物品预画描边贴图"不同,这里对任意物品模型(含模组物品)程序化生成,
 * 且每帧解析同一个模型 → 动画物品、NBT 变体、损伤模型天然一致。零烘焙、零像素读回、
 * 零缓存内存;每帧开销 ≈ 8 × quad 数 + 1 次着色器绘制。
 * <p>
 * 渲染路径(GUI 与实体多路并行,共用同一描边着色器):
 * <ul>
 *   <li>GUI 扁平物品:8 方向屏幕偏移;</li>
 *   <li>GUI 3D 物品与手持 3D 物品:顶点法线平均外扩(贴合表面、厚度均匀);</li>
 *   <li>手持扁平物品:整体平面内 8 方向平移;</li>
 *   <li>盔甲穿戴/投掷物实体:逐 cube 绕自身包围盒中心放大壳。</li>
 * </ul>
 * <p>
 * <b>子模块结构(2026-09-25 行为保持拆分)</b>:BEWLR 家族已拆为同包独立类,本类保留
 * 渲染管线核心(shader/uniform/RenderType/描边缓冲/缓存统一失效)与 BEWLR 统一派发
 * 入口,各子模块经构造时注入的本类实例访问共享设施:
 * <ul>
 *   <li>{@link BewlrCapture} —— 通用渲染捕获(任意模组零适配兜底;双守卫+节流诊断日志,
 *       "通用算法 v2"规范化捕获的落地战场);</li>
 *   <li>{@link LionfishOutline} —— LionfishAPI 骨骼(灾变)逐 cube 顶点法线外扩 / 整体壳
 *       回退描边;</li>
 *   <li>{@link TaczOutline} —— TACZ/Hazen 命名空间判定(2026-10-18 重做:TACZ 世界
 *       context 描边由 TaczGunModelMixin + TaczGunOutline 走查接管,GUI 仍走捕获);</li>
 *   <li>{@link GeoOutline} —— GeckoLib/AzureLib Geo 物品与盔甲描边(含盔甲类型检测,
 *       本类保留 mixin 所需公有门面);</li>
 *   <li>{@link BewlrModelResolver} —— 静态字段模型解析(永恒星光/灾变精确映射表+预变换
 *       类别,纯静态)。</li>
 * </ul>
 * <b>已知限制:</b>BEWLR 自定义渲染物品(盾牌、三叉戟、望远镜已用近似模型支持;
 * 其余在 GUI/掉落物/展示框下若有 {@code <itemId>_inventory} 平面模型变体则用其描边
 * (如永恒星光月弧长枪);手持 BEWLR 物品(月弧长枪/灾变武器等)本体是模组自定义
 * 实体模型,通过 {@link #renderBewlrEntityOutline} 反射其模型做逐 cube/整体放大壳描边。
 * <p>
 * ⚠️ <b>渲染架构铁律(违反即产生"正方形/立方体"描边 bug,详见仓库根目录 AGENTS.md):</b>
 * <ol>
 *   <li>独立纹理 PNG 读取一律用 {@code javax.imageio.ImageIO}(见
 *       {@link #shapeTextureForLocation})——palette(索引色)+ tRNS 透明贴图被
 *       {@code NativeImage.read} 读取会<b>丢失 alpha</b>,描边变实心立方体;</li>
 *   <li>亮度统计输出必须归一化到 0..1(÷255,见 {@link #averageLuma}),否则
 *       {@link #exposureScale} 算出 scale≈113 使 RGB 溢出 int,颜色完全错乱;</li>
 *   <li>形状算法是"统一轮廓"设计(扁平=形状纹理 / 3D=几何外扩 / 盔甲=逐 cube
 *       放大壳),任何优化不得改变其形状来源与几何语义。</li>
 * </ol>
 */
public final class OutlineRenderer {

    public static final OutlineRenderer INSTANCE = new OutlineRenderer();

    /**
     * 当前是否处于 {@code ItemInHandRenderer.renderItem} 渲染上下文的标记。
     * <p>
     * 玩家手持物品描边由 {@code ItemInHandRendererMixin} 在
     * {@code ItemInHandRenderer.renderItem} HEAD 渲染(该 pose 已含 Better Combat/
     * PlayerAnimator 攻击动画变换,描边与本体同步);{@code ItemRendererMixin} 的
     * 8 参 render HEAD 玩家手持分支据此跳过,避免"静态描边 + 动画描边"重复。
     * <p>
     * 放在本普通类而非 mixin 类:Mixin 会把非私有方法尝试合并进目标类,public
     * static 工具方法会抛 InvalidMixinException(2026-08-13 崩溃:
     * "contains non-private static method")。
     */
    private static final ThreadLocal<Boolean> IN_ITEM_IN_HAND_RENDERER =
            ThreadLocal.withInitial(() -> Boolean.FALSE);

    /**
     * 设置/清除 {@code ItemInHandRenderer.renderItem} 上下文标记(HEAD 设 true、
     * RETURN 设 false;渲染线程单线程,ThreadLocal 仅为严谨)。
     *
     * @param in true = 进入 ItemInHandRenderer 渲染(描边已由该层处理)
     */
    public static void markItemInHandRender(boolean in) {
        IN_ITEM_IN_HAND_RENDERER.set(in);
    }

    /**
     * 查询当前是否处于 {@code ItemInHandRenderer.renderItem} 渲染上下文。
     *
     * @return true = 玩家手持物品描边已由 {@code ItemInHandRendererMixin} 处理,
     *         调用方应跳过
     */
    public static boolean isInItemInHandRenderer() {
        return IN_ITEM_IN_HAND_RENDERER.get();
    }

    /**
     * 当前是否处于 {@code GuiGraphics.renderItem}(背包/容器/快捷栏等 GUI 物品)渲染
     * 上下文的标记。
     * <p>
     * ⚠️ <b>GUI 屏幕空间渲染不经 Iris 光影</b>(见 {@link #needVanillaShaderFallback}):
     * 光影激活状态只对世界渲染(LevelRenderer)生效,GUI 物品图标始终用原版渲染管线
     * 绘制自定义 shader。若 GUI 期间仍按光影状态 fallback 到 emissive RenderType
     * (带 LIGHTMAP/OVERLAY 状态、为世界渲染设计),背包/容器 UI 里<b>所有非方块物品</b>
     * 的轮廓会渲染成错误的淡灰色 —— 方块(GUI 3D)走 {@code handOutlineRenderType}
     * 恒自定义 shader 不受影响,所以"物品灰、方块正常"(2026-08-31 事故,波及含
     * TACZ/Spore 在内的全部模组扁平物品与 Geo/BEWLR GUI 图标)。
     * <p>
     * {@code GuiGraphicsMixin} 在 renderItem HEAD/RETURN 设置/清除本标记;期间
     * {@link #needVanillaShaderFallback()} 恒返回 false(且不更新全局缓存,避免污染
     * 世界渲染的光影判断)。
     * <p>
     * <b>嵌套计数</b>:除 renderItem 单品级标记外,{@code ScreenEvent.Render.Pre/Post}
     * 在<b>整个 Screen 渲染窗口</b>也置位本标记 —— 背包角色小人预览等 GUI 实体渲染
     * 不经 renderItem,此前 isInGuiRender() 为 false → 1.0.0 把它当成世界描边写深度
     * (GUI 坐标下深度后推≈0) → 外扩壳挡住盔甲本体,整件盔甲变实心色块。计数式
     * (true +1 / false -1,下限 0)让 Screen 级与单品级嵌套互不覆盖。
     * <p>
     * 放在本普通类而非 mixin 类:Mixin 会把非私有方法尝试合并进目标类,public
     * static 工具方法会抛 InvalidMixinException(2026-08-13 崩溃)。
     */
    private static final ThreadLocal<Integer> GUI_RENDER_DEPTH = ThreadLocal.withInitial(() -> 0);

    /**
     * 当前正在描边的物品 ID(ThreadLocal,由各 mixin 入口设置 / finally 恢复)。
     * <p>
     * 供深层混色决策({@code renderFlatOutlineShape} 的 mix、
     * {@code armorOutlineRenderType} 的光影纹理选择、光影 fallback 的纯白判定)
     * 查询<b>逐物品覆盖</b>(配置 {@code solidColorItems} / 程序化
     * {@code registerItemSolid})—— 这些决策点拿不到 stack,经本标记传递当前物品。
     * 与 GUI 渲染标记 / IN_ITEM_IN_HAND_RENDERER 同款模式(入口设 / finally 清)。
     */
    private static final ThreadLocal<ResourceLocation> CURRENT_OUTLINED_ITEM = new ThreadLocal<>();

    /**
     * 虹灯顶点色渐变用的时间戳(ms):每次描边绘制入口 {@link #setOutlineAlphaBoost}
     * 刷新一次,避免逐顶点调 System.currentTimeMillis()。
     */
    private static volatile long rainbowTimeMs = System.currentTimeMillis();

    /**
     * 轮廓包选择界面「内置卡实时预览」标记(ThreadLocal,markPreview/clearPreview
     * 窗口内生效,计划 2.4)。PREVIEW_COLOR 覆盖 GuiGraphicsMixin 的取色
     * (previewColorOrResolve)—— 预览物品(钻石剑)未附魔,ColorResolver 会返回
     * -1,必须覆盖才有描边;PREVIEW_ANIMATED 驱动扁平/3D 路径的 animated 判定 →
     * 虹灯卡预览走"白色烘培 + 顶点色"缓存稳定路径,逐帧变色不爆形状纹理缓存。
     */
    /** 预览着色器程序名(唯一化,评审 #1:同名会命中 Program 静态缓存导致热加载失效)。 */
    private static final String PREVIEW_SHADER_NAME = "outline_preview";

    private static final ThreadLocal<Integer> PREVIEW_COLOR = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> PREVIEW_ANIMATED = ThreadLocal.withInitial(() -> Boolean.FALSE);
    /** 预览屏「半透明轮廓」预览标记(ThreadLocal;null = 未预览,跟随当前选中轮廓包)。 */
    private static final ThreadLocal<Boolean> PREVIEW_TRANSLUCENT = new ThreadLocal<>();

    /**
     * 进入预览窗口(内置卡逐帧调用):覆盖描边取色并可选动画色语义。
     *
     * @param color    预览描边色(ARGB);null = 不覆盖(走正常取色)
     * @param animated true = 按"动画色物品"处理(白色烘培 + 顶点色)
     */
    public static void markPreview(Integer color, boolean animated) {
        PREVIEW_COLOR.set(color);
        PREVIEW_ANIMATED.set(animated);
    }

    /**
     * 标记预览是否按半透明渐隐风格烘焙(预览屏按被预览包 kind 设置,显式 false 覆盖:
     * 当前选中半透明包时预览其它包也显示实心;clearPreview 统一清)。
     *
     * @param translucent true = 半透明渐隐风格(内置轮廓包「半透明轮廓」)
     */
    public static void markPreviewTranslucent(boolean translucent) {
        PREVIEW_TRANSLUCENT.set(translucent);
    }

    /** 退出预览窗口(finally 清除,与 CURRENT_OUTLINED_ITEM 同款纪律)。 */
    public static void clearPreview() {
        PREVIEW_COLOR.remove();
        PREVIEW_ANIMATED.set(Boolean.FALSE);
        PREVIEW_TRANSLUCENT.remove();
        PREVIEW_THICKNESS.remove();
        PREVIEW_ARMOR_THICKNESS.remove();
    }

    /** 预览厚度覆盖(预览屏热加载:扁平/盔甲分别设;null = 跟随正常取值链)。 */
    private static final ThreadLocal<Float> PREVIEW_THICKNESS = new ThreadLocal<>();
    private static final ThreadLocal<Float> PREVIEW_ARMOR_THICKNESS = new ThreadLocal<>();

    /** 标记扁平预览厚度(被预览包 def.thickness 或全局滑条;clearPreview 统一清)。 */
    public static void markPreviewThickness(float thickness) {
        PREVIEW_THICKNESS.set(thickness);
    }

    /** 标记盔甲预览厚度(同上)。 */
    public static void markPreviewArmorThickness(float thickness) {
        PREVIEW_ARMOR_THICKNESS.set(thickness);
    }

    /** 预览厚度覆盖(ColorResolver.thickness 优先读);null = 无覆盖。 */
    public static Float previewThicknessOverride() {
        return PREVIEW_THICKNESS.get();
    }

    /** 预览盔甲厚度覆盖(ColorResolver.armorThickness 优先读);null = 无覆盖。 */
    public static Float previewArmorThicknessOverride() {
        return PREVIEW_ARMOR_THICKNESS.get();
    }

    /**
     * 逐帧动画色判定(2026-12-06 扩展):逐物品资源包 cycle 定义、RPG 虹灯,或
     * 资源包级 fallbackCycle(已由效果系统一期移除) 声明(shader 覆盖包的光影
     * 兼容近似,对全部描边物品全局生效)。
     * <p>
     * 动画色逐帧连续变化,所有动画判定点必须走"形状纹理烘白(缓存键恒定)+
     * 颜色经顶点色传入"路径,并跳过混色/原纹理采样 —— 否则:(a)烘焙色入缓存键,
     * 按帧重读 PNG + 重烘 + 注册纹理(爆炸);(b)原纹理 RGB 相乘把动画色调制淹没
     * (2026-12-06 实机反馈:cosmic 包 fallbackCycle 下盔甲描边呈"内置观感"的根因)。
     *
     * @param itemId 物品注册 id(可为 null:null 恒不命中逐物品定义,全局判定仍生效)
     * @return true = 描边色逐帧变化,须走烘白 + 顶点色路径
     */
    private static boolean isAnimatedColor(ResourceLocation itemId) {
        return OutlineResources.isAnimated(itemId)
                || Config.rainbowModeActive()
                || OutlinePackMeta.effect() != null;
    }

    /**
     * 动画色判定(含配置界面预览标记):仅供扁平/3D 绘制路径使用
     * (PREVIEW_ANIMATED 驱动预览物品的白色烘培 + 顶点色语义)。
     *
     * @param itemId 物品注册 id
     * @return true = 按动画色物品处理
     */
    private static boolean isAnimatedColorWithPreview(ResourceLocation itemId) {
        return isAnimatedColor(itemId) || Boolean.TRUE.equals(PREVIEW_ANIMATED.get());
    }

    /** 当前是否处于轮廓包预览窗口(供 GuiGraphicsMixin 放行主菜单的 entity==null 预览)。 */
    public static boolean isPreviewRender() {
        return PREVIEW_COLOR.get() != null;
    }

    /**
     * 预览取色:预览窗口内返回覆盖色;否则正常解析
     * ({@link ColorResolver#resolve})。
     *
     * @param stack 当前物品
     * @return 描边 ARGB;-1 = 不描边
     */
    public static int previewColorOrResolve(ItemStack stack) {
        Integer color = PREVIEW_COLOR.get();
        return color != null ? color : ColorResolver.resolve(stack);
    }

    /**
     * 设置当前正在描边的物品(各 mixin 入口调用)。
     *
     * @param stack 正在描边的物品栈(空栈按 AIR 处理,不报错)
     */
    public static void markOutlinedItem(ItemStack stack) {
        ResourceLocation id = stack.getItemHolder().unwrapKey().map(key -> key.location()).orElse(null);
        CURRENT_OUTLINED_ITEM.set(id);
    }

    /** 清空当前描边物品标记(各 mixin 入口的 finally 调用)。 */
    public static void clearOutlinedItem() {
        CURRENT_OUTLINED_ITEM.remove();
    }

    /** 当前正在描边的物品 ID;无上下文返回 null。 */
    static ResourceLocation currentOutlinedItem() {
        return CURRENT_OUTLINED_ITEM.get();
    }

    /**
     * 进入/退出 GUI 渲染标记(嵌套计数:true 入栈 +1,false 出栈 -1,下限 0)。
     *
     * @param in true = 进入 GUI 渲染上下文(描边恒用自定义 shader,不写世界深度)
     */
    public static void markGuiRender(boolean in) {
        int depth = GUI_RENDER_DEPTH.get();
        GUI_RENDER_DEPTH.set(in ? depth + 1 : Math.max(0, depth - 1));
    }

    /**
     * 查询当前是否处于 GUI 渲染上下文(Screen 渲染窗口 / renderItem 单品渲染)。
     *
     * @return true = GUI 屏幕空间渲染(不经 Iris,恒自定义 shader,不写深度)
     */
    public static boolean isInGuiRender() {
        return GUI_RENDER_DEPTH.get() > 0;
    }

    /** 全亮光照(GUI 物品标准光照)。 */
    static final int FULL_BRIGHT = 0xF000F0;

    /**
     * 厚度缩放系数。配置里的 thickness 只是"名义像素",实际偏移 = thickness × 系数。
     * <p>
     * 为什么小于 1:描边画的是完整 alpha 遮罩,物品贴图自带的边缘渐变/抗锯齿像素
     * 也会被算进描边,视觉宽度 ≈ 偏移量 + 约 1px 贴图边缘;再加上 8 方向中的对角
     * 偏移距离是 √2 倍且拐角处叠加,1 像素名义偏移的视觉环宽会接近 2px。
     * 0.5 系数让 thickness=1 变成半像素细线,thickness=8 仍有 4px 的粗描边余地。
     */
    static final float THICKNESS_SCALE = 0.5f;

    /**
     * 手持 3D 物品的顶点法线外扩距离增量(像素每单位)。世界渲染中 3D 物品
     * (三叉戟/盾牌/方块)的描边距离 = thickness × THICKNESS_SCALE × 本系数,
     * 作为 {@link #renderVertexNormalExpand} 的 offset。
     */
    private static final float HAND_INFLATE_PER_THICKNESS = 0.08f;

    /**
     * 盔甲描边放大增量。盔甲模型约 1.8 单位高,远大于手持物品;同样 scale 下外扩的
     * 绝对量按"中心距"放大,轮廓显得过大。取手持系数约一半,视觉描边宽度才接近。
     */
    static final float ARMOR_INFLATE_PER_THICKNESS = 0.04f;

    /**
     * 投掷物实体描边放大增量。三叉戟实体模型 pole 仅 25px(=1.56 单位)高、宽 1px,
     * 是又细又长的物体:沿用 ARMOR 系数时外扩量按半对角线(≈0.78)计算,
     * thickness=2 下 scale-1 仅 0.04,视觉几乎不可见。取更大的专用系数,
     * 让投掷物在远处也能看到清晰的描边。
     */
    private static final float PROJECTILE_INFLATE_PER_THICKNESS = 0.12f;

    /** 盔甲参考半对角线(模型单位):原版胸甲 body cube(8×12×4 像素)→ √(8²+12²+4²)/2/16 ≈ 0.468。包内可见(Geo 盔甲路径对齐外扩量用)。 */
    static final float ARMOR_REF_DIAG = 0.468f;

    /** 立方体角点对角位移 → 面法线位移系数:1/(2√3)≈0.2887(见 inflateCustomCube)。 */
    private static final float CUBE_FACE_INFLATE_FACTOR = 0.28867513f;

    /**
     * 4 个对角偏移方向(BEWLR v2.1 平坦捕获几何专用;扁平标准描边自 2026-12-13 起
     * 改用轮廓膨胀 + 单份放大 quad,不再使用本表 —— 见铁律 3.5)。
     * <p>
     * 2026-10-02 统合自 Enchantment Glint Outline 的 thickenQuad 思路,替代旧 8 方向。
     * <p>
     * <b>为什么 4 对角就够:</b>对角拷贝(位移 (±t,±t))在任一轴上的范围
     * [min+t, max+t] 与基向拷贝(位移 (0,±t))的 [min, max]+t <b>完全一致</b>
     * → 环的外边界在边中点方向不变;且 t ≤ 面片半径时对角拷贝覆盖基向拷贝的
     * 全部覆盖区 —— 基向 4 拷贝<b>纯冗余</b>。删掉后:绘制量减半(GUI 每物品每帧
     * 8→4 拷贝),且边中点区域从"对角+基向双重绘制(alpha 叠加变浓)"变为单次
     * 覆盖 → alpha 更均匀。
     * <p>
     * ⚠️ 已知限制:极端情况 t > 面片半径(超大厚度 × 极小物品)会在 4 个正方向
     * 出现细缝 —— 接受(视觉为环轻微变细,非错位;标准扁平路径 t ≤ 0.25 模型单位
     * 而面片半径 ≥ 0.5,恒安全)。
     */
    static final float[][] DIAG_OFFSETS = {
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    /**
     * 外扩面的法线 ε 推挤量(模型单位,2026-10-02 统合自 Enchantment Glint Outline
     * 的 growVert):外扩顶点在正常外扩之外额外沿法线推 1e-4,保证描边面与本体表面
     * <b>永不共面</b>。本架构描边恒先画、本体后画覆盖(COLOR_WRITE 不写深度),
     * 正常情况无 z-fighting;ε 推挤保护边界情况(光影 fallback 渲染顺序差异、
     * 捕获拷贝与本体共面等),零视觉影响(1e-4 模型单位 ≈ 0.0016px)。
     */
    static final float NORMAL_EPSILON = 1e-4f;

    /** 由 RegisterShadersEvent 的 onLoaded 回调写入(F3+T 重载时自动更新)。 */
    volatile ShaderInstance outlineShader;

    /**
     * 描边着色器的 alpha 强化 Uniform 引用(缓存,避免每帧每格重复字符串查找)。
     * 资源重载(F3+T)时随 {@link #setOutlineShader} 一起更新。
     */
    private volatile Uniform outlineAlphaBoostUniform;

    /** 描边着色器的硬切不透明 Uniform 引用(缓存,避免每帧每格重复字符串查找)。 */
    private volatile Uniform outlineCutoutUniform;

    /**
     * 描边着色器"写深度通道"开关 Uniform 引用(OutlineDepthWrite,2026-12-19)。
     * 世界描边 RenderType 开启深度写入后,自定义 shader 需丢弃透明像素(a&lt;0.05)
     * 才能避免整块 quad 写入深度;旧资源包覆盖的 outline.fsh 未声明时 getUniform
     * 返回 null → 世界描边 RT 退回不写深度(旧行为)。
     */
    private volatile Uniform outlineDepthWriteUniform;

    /**
     * 描边着色器的"混色来源" Uniform 引用(缓存,避免每帧每格重复字符串查找)。
     * 扁平"形状纹理"路径与盔甲混色路径需在顶点色之外混入贴图 RGB,
     * 而 3D 几何壳路径颜色全在顶点色里 —— 用该 uniform 区分(见 fsh)。
     */
    private volatile Uniform outlineBlendUniform;
    // 效果系统 uniform(2026-12-06,资源包 effect 声明 → 参数化星空)
    private volatile Uniform effectModeUniform;
    private final Uniform[] effectColorUniforms = new Uniform[4];
    private volatile Uniform effectParamsUniform;
    // 极光虹灯 shader 参数(EffectMode=2):x=相位(0..1) y=空间展开圈数
    private volatile Uniform rainbowParamsUniform;

    /**
     * 内置预览专用着色器实例(与 outlineShader 同源同文件,但由 RegisterShadersEvent
     * 从<b>模组自身 classpath</b> 编译,不经资源包覆盖)。null = 注册失败,内置预览
     * 回退当前活跃着色器(activeGuiShader 兜底)。
     */
    private volatile ShaderInstance previewShader;
    private volatile Uniform previewAlphaBoostUniform;
    private volatile Uniform previewCutoutUniform;
    private volatile Uniform previewBlendUniform;
    private volatile Uniform previewDepthWriteUniform;

    /**
     * 描边专用缓冲源。独立于 GuiGraphics.bufferSource(),渲染完立即 endBatch →
     * 描边一定在物品本体之前绘制,不依赖共享 BufferSource 的遍历顺序。
     */
    final MultiBufferSource.BufferSource outlineBuffers;

    /**
     * 世界描边"写深度" RenderType 集合(identity set,2026-12-19)。
     * 这些 RenderType 的顶点经 {@link DepthPushConsumer} 沿相机视线后推
     * {@link #worldDepthPush},写入的深度略晚于描边壳 → 描边先画、本体后画仍能
     * 遮住中心;而之后绘制的几何(展示框背板、半透明水面、云/天空合成)不再盖住描边。
     * 随 {@link #invalidateCaches()} 清空(资源重载后按需重建重新登记)。
     */
    private final Set<RenderType> worldDepthWriteTypes =
            Collections.newSetFromMap(new IdentityHashMap<>());

    /** 世界描边默认相机视线后推量(模型单位/方块):平面内偏移不改变深度,只需越过浮点舍入。 */
    static final float DEFAULT_WORLD_DEPTH_PUSH = 0.02f;

    /** 本次世界描边绘制的相机视线后推量(渲染线程;各绘制入口经 setOutlineAlphaBoost 重置)。 */
    private float worldDepthPush = DEFAULT_WORLD_DEPTH_PUSH;

    private RenderType handOutlineRenderType;
    /** 世界版 3D 手持描边 RenderType(自定义 shader,写深度 + 视线后推;GUI 用 COLOR_WRITE 原版)。 */
    private RenderType worldHandOutlineRenderType;
    /** 世界版 3D 纯色手持描边 RenderType(动画色物品,写深度 + 视线后推)。 */
    private RenderType worldHandOutlinePureRenderType;
    /** 光影兼容世界渲染 RenderType 缓存(内置 entity_translucent,按纹理区分:BLOCK_SHEET 与白色/独立纹理)。 */
    private final Map<ResourceLocation, RenderType> worldOutlineRenderTypes = new HashMap<>();
    /**
     * 光影兼容世界渲染 RenderType 缓存(entity_translucent_emissive 亮光通道,0.3.0 观感):
     * 由 {@link Config#IRIS_EMISSIVE_FALLBACK} 选中时使用;与上表分开缓存 → 配置切换即时生效。
     */
    private final Map<ResourceLocation, RenderType> worldEmissiveGlowRenderTypes = new HashMap<>();
    private BakedModel shieldModel;
    /** 生成 shieldModel 时使用的 transforms(blocking 与非 blocking 不同,需跟踪重建)。 */
    private ItemTransforms shieldTransforms;
    private BakedModel tridentModel;
    /** 生成 tridentModel 时使用的 transforms(in_hand 与 throwing 不同,需跟踪重建)。 */
    private ItemTransforms tridentTransforms;
    /**
     * 盔甲/Geo 自定义 shader 描边 RenderType 缓存(按采样纹理 location)。
     * <p>
     * ⚠️ 双生产方共用本表:{@code armorOutlineRenderType}(盔甲/鞘翅/投掷物)与
     * {@code geoOutlineRenderType}(Geo 物品)都可能以 WHITE_TEXTURE 为 key 写入,
     * 两者 RenderType 状态一致故安全;若未来二者状态分叉,必须拆表或改缓存键,
     * 否则后写入者会覆盖先写入者的状态(2026-11-01 审计注记)。
     */
    private final Map<ResourceLocation, RenderType> armorRenderTypes = new HashMap<>();

    /** GUI/手持扁平描边的"形状纹理"RenderType 缓存(按纹理 location)。 */
    private final Map<ResourceLocation, RenderType> guiShapeRenderTypes = new HashMap<>();

    /** 世界版扁平描边形状纹理 RenderType 缓存(自定义 shader,写深度 + 视线后推)。 */
    private final Map<ResourceLocation, RenderType> worldShapeRenderTypes = new HashMap<>();

    /** GUI(preview 盔甲架)专用盔甲描边 RenderType 缓存(COLOR_WRITE,不写深度)。 */
    private final Map<ResourceLocation, RenderType> armorGuiRenderTypes = new HashMap<>();

    /**
     * 盔甲世界描边两遍法第一遍(只写颜色不写深度,COLOR_WRITE)光影 fallback 缓存。
     * 本体后画时因为第一遍不写深度而直接覆盖内部失链/网格 → 只剩整体 2D 剪影。
     */
    private final Map<ResourceLocation, RenderType> armorFallbackColorTypes = new HashMap<>();

    /** 同上,emissive 亮光通道变体(按 {@link Config#IRIS_EMISSIVE_FALLBACK} 分开缓存)。 */
    private final Map<ResourceLocation, RenderType> armorFallbackColorGlowTypes = new HashMap<>();

    /** 盔甲世界描边两遍法第二遍(只写深度,DEPTH_WRITE)自定义 shader 缓存。 */
    private final Map<ResourceLocation, RenderType> armorDepthRenderTypes = new HashMap<>();

    /** 盔甲世界描边两遍法第二遍(只写深度,DEPTH_WRITE)光影 fallback 缓存。 */
    private final Map<ResourceLocation, RenderType> armorFallbackDepthTypes = new HashMap<>();

    /** 盔甲世界描边两遍法:第一遍记录已通过的背面壳顶点,本体画完后回放为只写深度。 */
    private final ArmorSealRecorder armorSealRecorder = new ArmorSealRecorder();
    /** 第二遍使用的只写深度 RenderType(null = 无待补写)。 */
    private RenderType armorSealRenderType;
    /** true = 本次 renderArmorPiece 已有记录顶点,待 RETURN 补写深度。 */
    private boolean armorSealPending;
    /** 第一遍生成壳时抬高的视线后推量,第二遍只写深度时沿用(避免与共面本体 z-fighting)。 */
    private float armorSealDepthPush = DEFAULT_WORLD_DEPTH_PUSH;

    /** 世界版 Geo 纯几何描边 RenderType 缓存(写深度 + 视线后推)。 */
    private final Map<ResourceLocation, RenderType> geoRenderTypes = new HashMap<>();

    /** GUI 版 Geo 纯几何描边 RenderType 缓存(COLOR_WRITE)。 */
    private final Map<ResourceLocation, RenderType> geoGuiRenderTypes = new HashMap<>();

    /**
     * "描边色形状纹理"缓存:扁平物品在光影兼容下关闭混色时,为每个 (物品贴图, 描边色)
     * 生成一张 RGB=描边色、A=贴图 alpha 的动态纹理,让描边既保留物品形状又是纯描边色。
     * 纹理注册到 TextureManager(资源重载时自动销毁),本缓存随之清空重建。
     */
    private final Map<ShapeKey, ResourceLocation> shapeTextures =
            new LinkedHashMap<>(64, 0.75f, true); // accessOrder:true = LRU 语义(2026-11-01)

    /**
     * 序列图(mcata 动画贴图)描边采样缓存(BUG1 修复,2026-09-25):
     * 原纹理 → 首帧烘焙动态纹理 location;非序列图缓存自映射。GPU 采样模式
     * (emissive/自定义 shader)经 {@link #animatedSampleTexture} 统一替换,
     * 防止把"整张 sheet 的全帧并集"画成描边巨块。随 invalidateCaches 清理。
     */
    private final Map<ResourceLocation, ResourceLocation> animFrameTextures = new HashMap<>();

    /**
     * 序列纹理当前帧号追踪(帧感知描边形状,2026-10-25):SpriteContents → 最近一次
     * 帧切换的帧格索引。由 {@code SpriteContentsAnimatedTextureMixin} 在原版
     * {@code AnimatedTexture.uploadFrame} 的 HEAD 记录(帧切换才触发,帧格索引 =
     * 正在显示的帧);弱引用,精灵重载后自动回收。供 {@link #shapeTextureFor} 按当前
     * 帧烘焙描边形状 → 描边随本体序列纹理动画。miss = 帧 0(未切换过帧/单帧纹理,
     * 与旧行为一致)。登记于 {@link #invalidateCaches}(铁律 6)。
     */
    private final Map<SpriteContents, Integer> spriteFrameTracker = new WeakHashMap<>();

    /**
     * 源贴图 location → 平均感知亮度缓存(关闭混色时按物体颜色压暗曝光用)。
     * 同一贴图的不同描边色会各自生成形状纹理,亮度只依赖贴图内容 → 按 location
     * 缓存避免对同一张图反复遍历像素。资源重载(F3+T)时随 {@link #setOutlineShader}
     * 一起清空,贴图文件变更后重算。
     */
    private final Map<ResourceLocation, Float> lumaCache = new HashMap<>();

    /**
     * 模型几何缓存(WeakHashMap,键为 BakedModel 实例)。BakedModel 烘焙后不可变 →
     * quads / 法线外扩预处理 / 平均亮度一次性计算,帧间直接复用。
     * 资源重载(F3+T)后模型是全新实例,旧条目随弱引用自动回收,无需手动清理。
     */
    private final Map<BakedModel, ModelGeometry> modelGeometryCache = new WeakHashMap<>();

    /**
     * 形状纹理缓存键:物品贴图 + 描边色(RGB) + 是否压暗曝光 + 量化混色强度(0..10,
     * 0=纯色) + 帧格索引(序列纹理帧感知,2026-10-25) + alpha 二值化(2026-11-01,
     * 展示框不透明) + 量化不透明度(1..10=半透明渐隐档位,0=实心或硬切,二者靠
     * binaryAlpha 维区分)。
     * <p>
     * 强度/不透明度按 10% 量化(2026-12-06「混色强度/描边不透明度」滑条):拖动
     * 最多 11 档/键,防逐 1% 爆纹理;超限由 LRU(shapeTextureCacheLimit)驱逐。
     */
    private record ShapeKey(ResourceLocation spriteName, int color, boolean reduceExposure, int mixStrengthQ,
                            int frame, boolean binaryAlpha, int opacityQ, int starfieldFrame, int upscale) {
    }

    /**
     * 记录序列纹理当前显示的帧格索引({@code SpriteContentsAnimatedTextureMixin} 回调)。
     * <p>
     * 由原版 {@code AnimatedTexture.uploadFrame} HEAD 调用,帧切换才触发;记录值 =
     * 正在显示的帧格。所属 SpriteContents 经 {@link #animatedTextureOwnerField}
     * 运行期按类型解析(合成外类字段,不依赖编译名);解析失败静默跳过
     * (tracker 无记录 → 描边按帧 0,与旧行为一致)。
     *
     * @param animatedTexture mixin 实例(即 AnimatedTexture 对象)
     * @param frameIndex      当前切换到的帧格索引
     */
    public static void recordSpriteFrame(Object animatedTexture, int frameIndex) {
        try {
            if (animatedTexture == null) {
                return;
            }
            Field ownerField = animatedTextureOwnerField(animatedTexture.getClass());
            if (ownerField == null) {
                return;
            }
            SpriteContents contents = (SpriteContents) ownerField.get(animatedTexture);
            if (contents != null) {
                INSTANCE.spriteFrameTracker.put(contents, frameIndex);
            }
        } catch (Throwable ignored) {
            // 记录失败(反射受限等):描边回退帧 0,不影响本体渲染
        }
    }

    /**
     * 定位 AnimatedTexture → 所属 SpriteContents 的合成外类字段(运行期按类型,
     * 不依赖编译名"this$0"——2026-10-25 事故:remap/distclean 后合成字段名不可靠,
     * @Shadow 按名匹配失败导致启动崩溃)。
     * <p>
     * AnimatedTexture 的声明字段中类型恰为 {@code SpriteContents} 的成员唯一
     * (其余为 frames/interpolateFrames/interpolationData 等);解析一次后静态缓存。
     *
     * @param cls 运行期 AnimatedTexture 类(mixin 织入后含合成字段)
     * @return 外类引用字段;未找到返回 null(记录路径静默降级)
     */
    private static Field animatedTextureOwnerField(Class<?> cls) {
        if (animatedTextureOwnerField == null && !animatedTextureOwnerFieldResolved) {
            animatedTextureOwnerFieldResolved = true;
            for (Field f : cls.getDeclaredFields()) {
                if (f.getType() == SpriteContents.class) {
                    f.setAccessible(true);
                    animatedTextureOwnerField = f;
                    break;
                }
            }
        }
        return animatedTextureOwnerField;
    }

    /** AnimatedTexture → SpriteContents 的合成外类字段(按类型定位,一次缓存)。 */
    private static volatile Field animatedTextureOwnerField;
    /** 外类字段是否已解析(含"未找到"的负缓存,避免每帧重扫)。 */
    private static boolean animatedTextureOwnerFieldResolved;

    /**
     * "纹理是否全透明"(无任何 alpha&gt;0 像素)检测缓存(按纹理 location)。
     * <p>
     * 用途:盔甲/鞘翅/投掷物描边采样纹理 alpha 做遮罩,若纹理<b>完全透明</b>(如真菌感染
     * Spore 的 SporeBaseArmor.getArmorTexture 恒返回 spore:textures/entity/empty.png),
     * 描边壳整体透明不可见 → {@link #armorOutlineRenderType} 把采样源回退为
     * {@link #WHITE_TEXTURE}(纯几何壳)。检测结果与帧无关,按 location 缓存避免每帧读 PNG;
     * 资源重载(F3+T)时随 {@link #invalidateCaches} 清空重建。
     */
    private final Map<ResourceLocation, Boolean> transparentTextureCache = new HashMap<>();

    /** 三叉戟实体纹理(投掷物 ThrownTrident 的模型材质)。 */
    private static final ResourceLocation TRIDENT_ENTITY_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/trident.png");

    /** 鞘翅实体纹理(ElytraLayer 的默认鞘翅材质)。 */
    private static final ResourceLocation ELYTRA_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/elytra.png");

    /**
     * 纯白纹理(1×1,不透明)。光影兼容世界渲染专用。
     * <p>
     * 用于<b>采样物品贴图会导致异常</b>的路径:
     * <ul>
     *   <li>盾牌/三叉戟近似盒模型:盒顶点 UV 是方块图集 stone 精灵的 UV,若采样
     *       BLOCK_SHEET 会被光影误判为方块材质(盾/三叉戟"反射四周方块纹理");
     *       纯白独立纹理 → 无方块材质反查,且 1×1 纹理任意 UV 采样结果相同;</li>
     *   <li>扁平物品(剑/弓/工具)在混色强度为 0(纯色,旧混色开关语义已由
     *       配置 mixStrength 接管)时:纯白 → 纯描边色,但失去
     *       贴图形状(矩形轮廓)。</li>
     * </ul>
     */
    static final ResourceLocation WHITE_TEXTURE =
            ResourceLocation.fromNamespaceAndPath("enchanted_outlines", "textures/white.png");

    /**
     * 世界渲染是否需走<b>内置兼容通道</b>的判断逻辑(2026-12-18 定稿)。
     * <p>
     * <b>光影激活 → 走内置兼容通道</b>:Iris 默认跳过未知 core shader
     * ({@code iris$shouldSkipThis}),本模组自定义描边 shader 在光影下无法直接绘制
     * (2026-12-05 实测:即使放行(allowUnknownShaders=true),输出进 gbuffer 缺材质
     * 语义,composite 会丢弃),所以世界/手持描边改用内置 {@code entity_translucent}
     * 通道(见 {@link #worldEmissiveOutlineRenderType(ResourceLocation)})。
     * <p>
     * <b>2026-12-18 根因修复(手持描边光影下时隐时现闪烁)</b>:此前内置通道用的是
     * {@code entity_translucent_emissive}。反编译 Iris 1.8.14 + 光影包源码证实:
     * Iris 把 {@code getRendertypeEntityTranslucentEmissiveShader} 覆盖为
     * {@code ShaderKey.ENTITIES_EYES_TRANS} → 光影包的 <b>gbuffers_spidereyes</b>
     * 程序。该程序在 Complementary/Euphoria 只写 {@code DRAWBUFFERS:06}(albedo +
     * emissive),并把 colortex6 写成 {@code vec4(0,0,0,1)}(光照/材质数据清零)——
     * 其余 gbuffer(法线/光照/材质)保留背景绘制留下的脏数据 → composite 打光结果
     * 随背景/视角跳变 → 手持描边「时隐时现」(观感像两层:一层闪一层稳)。
     * 改用 {@code entity_translucent} 后 Iris 映射到光影包的 entities / hand 程序
     * (ENTITIES_TRANSLUCENT / HAND_CUTOUT_DIFFUSE,写完整 gbuffer;顶点 lightmap
     * 传 FULL_BRIGHT → 全亮)。
     * <p>
     * GUI 渲染不经光影,始终用自定义 shader。
     * <p>
     * ⚠️ 本方法是<b>渲染热路径</b>(每帧每格/每槽位调用),结果按 500ms 间隔缓存:
     * 不要改成每次实时反射检测(两次 invoke 开销大);切换光影包最多延迟半秒生效,
     * 可接受(AGENTS.md #5)。
     */
    /**
     * 描边路径异常节流日志(5s/路径#物品,常驻诊断 2026-12-06)。
     * <p>
     * 世界/手持/盔甲描边入口均用 {@code catch (Throwable)} 兜底(描边是附加效果,
     * 绝不能影响本体渲染)—— 但静默吞异常曾让 {@code IllegalClassLoadError}
     * 导致"世界描边全消失"完全无从定位(事故见 {@code IrisShaderCompat} 旧 javadoc,
     * 该类已随 irisShaderCompat 开关删除,事故记录见 AGENTS.md 铁律 6.10)。
     * 因此异常一律记录 warn(节流,低频事件不刷屏):用户报障附 latest.log 即可定位。
     *
     * @param path  描边路径(hand/armor/itemrender/bewlr...)
     * @param item  物品(用于分键节流与定位)
     * @param t     被吞掉的异常
     */
    public static void logOutlineFailure(String path, Object item, Throwable t) {
        String key = path + "#" + item;
        long now = System.currentTimeMillis();
        Long last = FAILURE_LOG_LAST.get(key);
        if (last != null && now - last < 5000L) {
            return;
        }
        FAILURE_LOG_LAST.put(key, now);
        EnchantedOutlines.LOGGER.warn(
                "[Enchanted Outlines] 描边渲染失败(已静默跳过,本体渲染不受影响): path={} item={} err={}",
                path, item, t.toString());
    }

    /** 失败日志节流表(路径#物品 -> 上次时间戳)。 */
    private static final java.util.Map<String, Long> FAILURE_LOG_LAST =
            new java.util.concurrent.ConcurrentHashMap<>();

    private boolean needVanillaShaderFallback() {
        // ⚠️ GUI 渲染不经光影,始终用自定义 shader:背包/容器/快捷栏等 GuiGraphics
        // 物品渲染期间,即使光影激活也绝不 fallback —— fallback 的 emissive RenderType
        // 带 LIGHTMAP/OVERLAY 状态(为世界渲染设计),在 GUI 屏幕空间会把轮廓渲染成
        // 淡灰色(2026-08-31 事故:方块走 handOutlineRenderType 恒自定义,扁平物品
        // renderFlatOutlineShape 内部查本方法 → 物品灰、方块正常)。GUI 期间直接返回
        // false 且<b>不更新</b> 500ms 缓存(避免污染随后世界渲染的光影判断)。
        if (isInGuiRender()) {
            return false;
        }
        // 渲染热路径(每帧每格调用):反射检测有真实开销,按时间间隔缓存结果。
        // Iris 光影包切换不频繁,500ms 刷新一次即可;切换后最多延迟半秒生效。
        long now = System.currentTimeMillis();
        if (now - lastShaderStateCheck >= SHADER_STATE_REFRESH_MS) {
            // 光影激活 → 走内置兼容通道(entity_translucent,见上方 javadoc 的
            // 2026-12-18 根因说明)。allowUnknownShaders 仅作诊断记录,不参与判定。
            boolean inUse = isShaderPackInUse();
            boolean allowUnknown = isUnknownShadersAllowed();
            cachedNeedVanillaShaderFallback = inUse;
            lastShaderStateCheck = now;
            logShaderStateOnce(inUse, allowUnknown);
        }
        return cachedNeedVanillaShaderFallback;
    }

    /** 上次记录的光影状态(bit0=shaderPackInUse, bit1=allowUnknownShaders;-1 = 未记录)。 */
    private static int lastLoggedShaderState = -1;

    /**
     * 光影状态变化时打一条常驻诊断日志(切换光影包/开关的瞬间各一条,不刷屏)。
     * <p>
     * 用户报障时 latest.log 里直接能看到"当前走的是哪条描边通道",避免再次出现
     * "所有配置项都试过但看不出走的哪条路径"的排查黑洞。未安装 Iris 时不打印。
     *
     * @param inUse        光影是否激活
     * @param allowUnknown Iris 是否允许未知 shader(仅诊断,不影响判定)
     */
    private static void logShaderStateOnce(boolean inUse, boolean allowUnknown) {
        if (IRIS_API_INSTANCE == null) {
            return; // 未安装 Iris:无光影概念,不产生日志噪音
        }
        int state = (inUse ? 1 : 0) | (allowUnknown ? 2 : 0);
        if (state == lastLoggedShaderState) {
            return;
        }
        lastLoggedShaderState = state;
        EnchantedOutlines.LOGGER.info(
                "[Enchanted Outlines] 光影状态: shaderPackInUse={} allowUnknownShaders={} → 世界/手持描边走{}",
                inUse, allowUnknown, inUse ? "内置 entity_translucent 兼容通道" : "自定义描边着色器");
    }

    /** 反射缓存的 IrisApi 单例(无 Iris 时为 null)。 */
    private static final Object IRIS_API_INSTANCE = resolveIrisApiInstance();

    /** 反射缓存的 IrisApi.isShaderPackInUse(无 Iris 时为 null)。 */
    private static final java.lang.reflect.Method IRIS_IS_SHADER_PACK_IN_USE =
            resolveIrisApiMethod("isShaderPackInUse");

    /** 反射缓存的 IrisConfig 实例(经 Iris.getIrisConfig(),无 Iris 时为 null)。 */
    private static final Object IRIS_CONFIG_INSTANCE = resolveIrisConfigInstance();

    /** 反射缓存的 IrisConfig.shouldAllowUnknownShaders(无 Iris 时为 null)。 */
    private static final java.lang.reflect.Method IRIS_SHOULD_ALLOW_UNKNOWN_SHADERS =
            resolveIrisUnknownShadersMethod();

    /**
     * 光影状态检测结果缓存刷新间隔(毫秒)。
     * <p>
     * {@link #needVanillaShaderFallback} 在<b>每帧每格/每槽位</b>都会被调用(渲染热路径),
     * 每次都做两次反射 invoke。Iris 光影包切换是低频操作(玩家手动切换),缓存 500ms
     * 后重新检测即可:切换后最多延迟半秒生效,换来每帧省去数百次反射调用。
     */
    private static final long SHADER_STATE_REFRESH_MS = 500L;

    /** 上次光影状态检测时间(epoch ms);初始 0 保证首次调用立即检测。 */
    private static long lastShaderStateCheck = 0L;

    /** 缓存的上次 {@link #needVanillaShaderFallback} 检测结果。 */
    private static boolean cachedNeedVanillaShaderFallback = false;


    /** 反射获取 IrisApi 单例(getInstance 静态方法)。失败(未装 Iris)返回 null。 */
    private static Object resolveIrisApiInstance() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            return api.getMethod("getInstance").invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 反射获取 IrisApi 实例方法。失败返回 null。 */
    private static java.lang.reflect.Method resolveIrisApiMethod(String name) {
        try {
            if (IRIS_API_INSTANCE == null) {
                return null;
            }
            return IRIS_API_INSTANCE.getClass().getMethod(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 反射获取 IrisConfig 单例(经 Iris.getIrisConfig() 静态方法)。失败返回 null。 */
    private static Object resolveIrisConfigInstance() {
        try {
            Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
            return iris.getMethod("getIrisConfig").invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 反射获取 IrisConfig.shouldAllowUnknownShaders 实例方法。失败返回 null。 */
    private static java.lang.reflect.Method resolveIrisUnknownShadersMethod() {
        try {
            if (IRIS_CONFIG_INSTANCE == null) {
                return null;
            }
            return IRIS_CONFIG_INSTANCE.getClass().getMethod("shouldAllowUnknownShaders");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 光影是否激活(Iris 有光影包编译成功并在使用)。
     *
     * @return true = 光影正在接管世界渲染
     */
    private static boolean isShaderPackInUse() {
        try {
            return (Boolean) IRIS_IS_SHADER_PACK_IN_USE.invoke(IRIS_API_INSTANCE);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Iris 是否允许未知 shader 渲染(iris.properties 的 allowUnknownShaders)。
     * <p>
     * <b>2026-12-07 起仅用于诊断日志</b>,不再参与 {@link #needVanillaShaderFallback}
     * 判定:该开关为 true 时 Iris 会放行 EO 的自定义 shader,但绘制目标会被绑回
     * gbuffer,而单输出 shader 写不完整 gbuffer → 光影 composite 读到脏数据 → 闪烁。
     * 详见 {@link #needVanillaShaderFallback} 的 javadoc。
     *
     * @return true = Iris 允许未知 shader(描边仍走内置 emissive 通道)
     */
    private static boolean isUnknownShadersAllowed() {
        try {
            return (Boolean) IRIS_SHOULD_ALLOW_UNKNOWN_SHADERS.invoke(IRIS_CONFIG_INSTANCE);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private OutlineRenderer() {
        this.outlineBuffers = new OutlineBufferSource(this, new ByteBufferBuilder(262144));
    }

    /**
     * 世界描边深度后推顶点代理:位置 p 以相机为原点缩放到 {@code p × (1 + push/|p|)}。
     * <p>
     * 透视投影下同一条相机射线上的点屏幕坐标不变、仅视距增加 push → 描边颜色与形状
     * 完全不变,只把写入的深度推后一点。这样:
     * <ul>
     *   <li>描边先画、本体后画:本体深度比推后的描边深度更近 → 仍能通过 LEQUAL 盖住中心,
     *       3D 描边壳的位移由各发射器 {@link #raiseWorldDepthPush} 抬高后推量盖过;</li>
     *   <li>之后绘制的几何(展示框背板、半透明水面、Iris 云/天空合成)比推后的描边深 →
     *       不再盖住描边(修复展示框背板背景透明、云朵/水面盖描边)。
     * </ul>
     */
    private static final class DepthPushConsumer implements VertexConsumer {
        private final VertexConsumer delegate;
        private final OutlineRenderer owner;

        DepthPushConsumer(VertexConsumer delegate, OutlineRenderer owner) {
            this.delegate = delegate;
            this.owner = owner;
        }

        /**
         * 相机视线后推缩放系数。世界渲染的顶点坐标是相机相对坐标(相机在原点)。
         * 原点附近(len≈0)跳过缩放防除零。
         */
        private float pushScale(float x, float y, float z) {
            float push = this.owner.worldDepthPush;
            float len2 = x * x + y * y + z * z;
            if (push <= 0f || len2 < 1e-6f) {
                return 1.0f;
            }
            return 1.0f + push / (float) Math.sqrt(len2);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            float s = pushScale(x, y, z);
            this.delegate.addVertex(x * s, y * s, z * s);
            return this;
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v,
                              int packedOverlay, int packedLight,
                              float normalX, float normalY, float normalZ) {
            float s = pushScale(x, y, z);
            this.delegate.addVertex(x * s, y * s, z * s, color, u, v,
                    packedOverlay, packedLight, normalX, normalY, normalZ);
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.delegate.setColor(red, green, blue, alpha);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            this.delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            this.delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            this.delegate.setNormal(normalX, normalY, normalZ);
            return this;
        }
    }

    /**
     * 3D 描边壳的「朝向相机面」判定(2027-01-02,背面剔除的唯一判据来源)。
     * <p>
     * 所有描边 RenderType 都是 {@code NO_CULL}(扁平形状纹理需双面可见),3D 壳的正/背/内部面
     * 全发射 → 半透明轮廓包下叠加成「半透明保护层」并透出内部结构。本方法判定一个壳 quad
     * 是否朝向相机(应发射),供全部 3D 发射器共用:
     * <ul>
     *   <li><b>世界空间</b>(pose 为相机相对坐标,相机在原点、朝 -Z):{@code dot(n, c) < 0};</li>
     *   <li><b>GUI 正交空间</b>(pose z 越大越靠近观察者:GameRenderer GUI ortho
     *       {@code setOrtho(0,w,h,0,1000,guiFarPlane)} + modelview {@code 10000 - guiFarPlane}):
     *       {@code n.z > 0}。</li>
     * </ul>
     *
     * @param nx,ny,nz 渲染空间面法线
     * @param cx,cy,cz 渲染空间面中心
     * @param gui      true = GUI 正交空间,false = 世界相机空间
     * @return true = 朝向相机,应发射
     */
    static boolean isFacingCamera(float nx, float ny, float nz,
                                  float cx, float cy, float cz, boolean gui) {
        return gui ? nz > 0f : nx * cx + ny * cy + nz * cz < 0f;
    }

    /**
     * 3D 描边壳的「朝相机面」过滤器:只发射朝向相机的壳面,背向相机与朝向内部的壳面丢弃。
     * <p>
     * 每个立方体只保留朝向相机的 3 个面,与不透明几何的面剔除观感一致。判据统一委托
     * {@link #isFacingCamera}(世界:面法线 · 面中心 &lt; 0;GUI 正交空间:法线 z &gt; 0);
     * 顶点须按 quad(4 顶点)写入(cube.compile / TaCZ compile 恒为 quad)。
     * 世界盔甲两遍法的 {@link ArmorSealRecorder} 只记录通过的朝相机面顶点(第二遍仍只封可见环)。
     */
    static final class FrontFaceCullConsumer implements VertexConsumer {
        /** 单个 quad 的顶点数。 */
        private static final int QUAD_VERTS = 4;
        /** 主 consumer:过滤后的朝相机壳顶点写入这里(通常是 DepthPushConsumer 等代理)。 */
        private final VertexConsumer delegate;
        /** true = GUI 正交空间(观察者沿 +Z 方向,法线 z > 0 为朝相机);false = 世界相机空间。 */
        private final boolean gui;
        /** 可选:记录通过的顶点供本体画完后第二遍只写深度(null = 不记录)。 */
        private final ArmorSealRecorder recorder;
        /** 当前 quad 已收集的顶点数据(位置/颜色/UV/叠加/光照/法线)。 */
        private final float[] px = new float[QUAD_VERTS];
        private final float[] py = new float[QUAD_VERTS];
        private final float[] pz = new float[QUAD_VERTS];
        private final float[] us = new float[QUAD_VERTS];
        private final float[] vs = new float[QUAD_VERTS];
        private final float[] nx = new float[QUAD_VERTS];
        private final float[] ny = new float[QUAD_VERTS];
        private final float[] nz = new float[QUAD_VERTS];
        private final int[] colors = new int[QUAD_VERTS];
        private final int[] overlays = new int[QUAD_VERTS];
        private final int[] lights = new int[QUAD_VERTS];
        /** 当前 quad 已收集的顶点数(满 4 即判定/发射并归零)。 */
        private int index;
        /** 链式写入方式的当前顶点暂存(addVertex → setColor/setUv/setNormal...)。 */
        private boolean pending;
        private float curX;
        private float curY;
        private float curZ;
        private float curU;
        private float curV;
        private float curNx;
        private float curNy;
        private float curNz;
        private int curColor;
        private int curOverlay;
        private int curLight;

        FrontFaceCullConsumer(VertexConsumer delegate, ArmorSealRecorder recorder, boolean gui) {
            this.delegate = delegate;
            this.recorder = recorder;
            this.gui = gui;
        }

        /** 无记录器的常用构造(鞘翅/投掷物/TaCZ 等;包内类可直接 new)。 */
        FrontFaceCullConsumer(VertexConsumer delegate, boolean gui) {
            this(delegate, null, gui);
        }

        /** 结束收集:提交链式写入的最后一个顶点(不完整 quad 丢弃)。 */
        void finish() {
            commitPending();
            this.index = 0;
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            commitPending();
            this.curX = x;
            this.curY = y;
            this.curZ = z;
            this.pending = true;
            return this;
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v,
                              int packedOverlay, int packedLight,
                              float normalX, float normalY, float normalZ) {
            commitPending();
            storeVertex(x, y, z, color, u, v, packedOverlay, packedLight, normalX, normalY, normalZ);
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.curColor = (alpha << 24) | (red << 16) | (green << 8) | blue;
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.curU = u;
            this.curV = v;
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            this.curOverlay = (v << 16) | (u & 0xFFFF);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            this.curLight = (v << 16) | (u & 0xFFFF);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            this.curNx = normalX;
            this.curNy = normalY;
            this.curNz = normalZ;
            return this;
        }

        /** 把链式写入暂存的顶点落入当前 quad。 */
        private void commitPending() {
            if (!this.pending) {
                return;
            }
            this.pending = false;
            storeVertex(this.curX, this.curY, this.curZ, this.curColor, this.curU, this.curV,
                    this.curOverlay, this.curLight, this.curNx, this.curNy, this.curNz);
        }

        /** 记录一个顶点;满 4 个即判定该 quad 并发射/丢弃。 */
        private void storeVertex(float x, float y, float z, int color, float u, float v,
                                 int packedOverlay, int packedLight,
                                 float normalX, float normalY, float normalZ) {
            int i = this.index;
            this.px[i] = x;
            this.py[i] = y;
            this.pz[i] = z;
            this.colors[i] = color;
            this.us[i] = u;
            this.vs[i] = v;
            this.overlays[i] = packedOverlay;
            this.lights[i] = packedLight;
            this.nx[i] = normalX;
            this.ny[i] = normalY;
            this.nz[i] = normalZ;
            this.index = i + 1;
            if (this.index == QUAD_VERTS) {
                flushQuad();
            }
        }

        /** 朝相机的壳面发射到主 consumer;背向相机的壳面直接丢弃(不写缓冲)。 */
        private void flushQuad() {
            if (isFrontFacing()) {
                for (int i = 0; i < QUAD_VERTS; i++) {
                    this.delegate.addVertex(this.px[i], this.py[i], this.pz[i], this.colors[i],
                            this.us[i], this.vs[i], this.overlays[i], this.lights[i],
                            this.nx[i], this.ny[i], this.nz[i]);
                    if (this.recorder != null) {
                        this.recorder.record(this.px[i], this.py[i], this.pz[i], this.colors[i],
                                this.us[i], this.vs[i], this.overlays[i], this.lights[i],
                                this.nx[i], this.ny[i], this.nz[i]);
                    }
                }
            }
            this.index = 0;
        }

        /**
         * 判定当前 quad 是否朝向相机(应发射)。
         * <p>
         * 顶点坐标与法线都在渲染空间;判据统一委托 {@link #isFacingCamera}
         * (世界:面法线 · 面中心 &lt; 0;GUI 正交空间:法线 z &gt; 0)。
         * 法线缺失时退回顶点绕序叉积求面法线。
         *
         * @return true = 朝向相机,应发射
         */
        private boolean isFrontFacing() {
            float cx = (this.px[0] + this.px[1] + this.px[2] + this.px[3]) * 0.25f;
            float cy = (this.py[0] + this.py[1] + this.py[2] + this.py[3]) * 0.25f;
            float cz = (this.pz[0] + this.pz[1] + this.pz[2] + this.pz[3]) * 0.25f;
            float nX = this.nx[0];
            float nY = this.ny[0];
            float nZ = this.nz[0];
            if (nX * nX + nY * nY + nZ * nZ < 1e-12f) {
                // 法线缺失:用顶点绕序叉积求面法线 (p1-p0) × (p2-p0)
                float ax = this.px[1] - this.px[0];
                float ay = this.py[1] - this.py[0];
                float az = this.pz[1] - this.pz[0];
                float bx = this.px[2] - this.px[0];
                float by = this.py[2] - this.py[0];
                float bz = this.pz[2] - this.pz[0];
                nX = ay * bz - az * by;
                nY = az * bx - ax * bz;
                nZ = ax * by - ay * bx;
            }
            return isFacingCamera(nX, nY, nZ, cx, cy, cz, this.gui);
        }
    }

    /**
     * 盔甲描边深度补写顶点记录器(两遍法第二遍的回放源)。
     * <p>
     * 第一遍(HEAD,本体前)只写颜色不写深度,顶点同时记到这里;本体渲染过程中
     * 会把内部薄板接缝全部覆盖掉;第二遍(RETURN)把记录的顶点原样回放给只写深度的
     * RenderType → 仅给仍可见的外轮廓环补写深度(供水面/云层/光影合成正确遮挡)。
     * <p>
     * 单线程渲染路径专用,数组复用扩容,每槽位重置。
     */
    private static final class ArmorSealRecorder {
        /** 每顶点 float 数: x,y,z,u,v,nx,ny,nz。 */
        private static final int FLOATS_PER_VERT = 8;
        /** 每顶点 int 数: color, packedOverlay, packedLight。 */
        private static final int INTS_PER_VERT = 3;
        /** 顶点浮点属性数组(位置/UV/法线)。 */
        private float[] floats = new float[FLOATS_PER_VERT * 256];
        /** 顶点整型属性数组(颜色/叠加/光照)。 */
        private int[] ints = new int[INTS_PER_VERT * 256];
        /** 已记录顶点数。 */
        private int count;

        /** 清空记录(每槽位开始时调用)。 */
        void reset() {
            this.count = 0;
        }

        /** 已记录顶点数。 */
        int count() {
            return this.count;
        }

        /** 记录一个顶点(必要时扩容)。 */
        void record(float x, float y, float z, int color, float u, float v, int overlay, int light,
                    float nx, float ny, float nz) {
            int need = this.count + 1;
            if (need * FLOATS_PER_VERT > this.floats.length) {
                grow(need * 2);
            }
            int fo = this.count * FLOATS_PER_VERT;
            int io = this.count * INTS_PER_VERT;
            this.floats[fo] = x;
            this.floats[fo + 1] = y;
            this.floats[fo + 2] = z;
            this.floats[fo + 3] = u;
            this.floats[fo + 4] = v;
            this.floats[fo + 5] = nx;
            this.floats[fo + 6] = ny;
            this.floats[fo + 7] = nz;
            this.ints[io] = color;
            this.ints[io + 1] = overlay;
            this.ints[io + 2] = light;
            this.count = need;
        }

        /** 扩容到至少 cap 个顶点容量。 */
        private void grow(int cap) {
            this.floats = java.util.Arrays.copyOf(this.floats, cap * FLOATS_PER_VERT);
            this.ints = java.util.Arrays.copyOf(this.ints, cap * INTS_PER_VERT);
        }

        /** 把记录的顶点回放给目标 consumer。 */
        void replay(VertexConsumer target) {
            for (int i = 0; i < this.count; i++) {
                int fo = i * FLOATS_PER_VERT;
                int io = i * INTS_PER_VERT;
                target.addVertex(this.floats[fo], this.floats[fo + 1], this.floats[fo + 2],
                        this.ints[io], this.floats[fo + 3], this.floats[fo + 4],
                        this.ints[io + 1], this.ints[io + 2],
                        this.floats[fo + 5], this.floats[fo + 6], this.floats[fo + 7]);
            }
        }
    }

    /**
     * 描边专用 BufferSource:对 {@link #worldDepthWriteTypes} 中的世界描边 RenderType
     * 返回 {@link DepthPushConsumer}(顶点沿相机视线后推后写深度),其余 RenderType
     * (GUI / 不写深度的回退路径)原样返回。
     */
    private static final class OutlineBufferSource extends MultiBufferSource.BufferSource {
        private final OutlineRenderer owner;

        OutlineBufferSource(OutlineRenderer owner, ByteBufferBuilder shared) {
            super(shared, new LinkedHashMap<>());
            this.owner = owner;
        }

        @Override
        public VertexConsumer getBuffer(RenderType type) {
            VertexConsumer base = super.getBuffer(type);
            if (this.owner.worldDepthWriteTypes.contains(type)) {
                base = new DepthPushConsumer(base, this.owner);
            }
            if (Config.rainbowModeActive()) {
                base = new RainbowGradientConsumer(this.owner, base, currentOutlinedItem());
            }
            return base;
        }
    }

    /**
     * 虹灯空间渐变顶点色包装(2027-01-01):把顶点色按 uv 对角投影改成空间彩虹色
     * (与 shader EffectMode=2 同公式),让<b>光影 fallback</b>(原版 shader 只能用
     * 顶点色)与不支持 EffectMode 的旧覆盖包也能在同一描边上呈现多种颜色。
     * <p>
     * 只重写 8 参 {@code addVertex}(描边发射器与原版 {@code ModelPart.Cube.compile}
     * 都走这条重载);链式写入(addVertex(x,y,z) 后 setColor/setUv)拿不到 uv →
     * 原样委托。
     */
    private static final class RainbowGradientConsumer implements VertexConsumer {
        private final OutlineRenderer owner;
        private final VertexConsumer delegate;
        private final double phase;

        RainbowGradientConsumer(OutlineRenderer owner, VertexConsumer delegate, ResourceLocation itemId) {
            this.owner = owner;
            this.delegate = delegate;
            // 相位在开批时算一次(含时间×物品速度 + 物品相位 + 缓动),逐顶点只查表
            this.phase = ColorResolver.rainbowPhaseAt(itemId, rainbowTimeMs);
        }

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this.delegate.addVertex(x, y, z);
        }

        @Override
        public void addVertex(float x, float y, float z, int color, float u, float v,
                              int packedOverlay, int packedLight,
                              float normalX, float normalY, float normalZ) {
            double hue = this.phase + ColorResolver.rainbowSpatialOffset(u, v);
            int rainbow = (color & 0xFF000000) | (ColorResolver.rainbowColorAtPhase(hue) & 0xFFFFFF);
            this.delegate.addVertex(x, y, z, this.owner.glowTinted(rainbow), u, v,
                    packedOverlay, packedLight, normalX, normalY, normalZ);
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.delegate.setColor(red, green, blue, alpha);
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            this.delegate.setUv(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            this.delegate.setUv1(u, v);
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            this.delegate.setUv2(u, v);
            return this;
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            this.delegate.setNormal(normalX, normalY, normalZ);
            return this;
        }
    }

    /**
     * 抬高本次世界描边绘制的相机视线后推量(只增不减;每次绘制入口 setOutlineAlphaBoost
     * 重置为 {@link #DEFAULT_WORLD_DEPTH_PUSH})。外扩壳朝相机的最大位移由各发射器传入:
     * 必须大于该位移,否则本体后画时会被描边写入的深度挡住。
     *
     * @param blocks 后推量(模型单位/方块)
     */
    void raiseWorldDepthPush(float blocks) {
        if (blocks > this.worldDepthPush) {
            this.worldDepthPush = blocks;
        }
    }

    /** 着色器加载回调入口(供 EnchantedOutlinesClient 调用)。 */
    public void setOutlineShader(ShaderInstance shader) {
        this.outlineShader = shader;
        // 缓存 Uniform 引用:setUniform 是热路径(GUI 每格每帧),getUniform 是字符串
        // 查找;资源重载后 shader 是新实例,Uniform 引用随之刷新。
        this.outlineAlphaBoostUniform = shader != null ? shader.getUniform("OutlineAlphaBoost") : null;
        this.outlineCutoutUniform = shader != null ? shader.getUniform("OutlineCutout") : null;
        this.outlineBlendUniform = shader != null ? shader.getUniform("OutlineBlend") : null;
        this.outlineDepthWriteUniform = shader != null ? shader.getUniform("OutlineDepthWrite") : null;
        // 效果系统 uniform(旧覆盖包 shader 未声明时 getUniform 返回 null → 跳过)
        this.effectModeUniform = shader != null ? shader.getUniform("EffectMode") : null;
        for (int i = 0; i < 4; i++) {
            this.effectColorUniforms[i] = shader != null
                    ? shader.getUniform("EffectColor" + i) : null;
        }
        this.effectParamsUniform = shader != null ? shader.getUniform("EffectParams") : null;
        this.rainbowParamsUniform = shader != null ? shader.getUniform("RainbowParams") : null;

        // 资源重载(F3+T 触发 RegisterShadersEvent)时,TextureManager 已销毁全部注册纹理,
        // 全部缓存(形状纹理/亮度/RenderType/近似模型)一并失效 → 清空以便按需重建
        // (AGENTS.md #7:缓存不随资源重载清理会导致"退出服务器重进渲染错误"等脏状态)。
        invalidateCaches();
    }

    /**
     * 内置预览着色器加载回调(与 {@link #setOutlineShader} 同款;由
     * EnchantedOutlinesClient 在 RegisterShadersEvent 里从模组自身 classpath
     * 编译并注册 —— 不经资源包覆盖,内置预览不受已加载包的 shader 影响)。
     */
    /**
     * 编译并安装预览着色器(预览屏打开时,渲染线程;评审 #1:程序名唯一化
     * {@code outline_preview},provider 负责把 json 的 vertex/fragment 改写到该名,
     * 绕开 Program.getOrCreate 的同名静态缓存 —— 否则热加载静默复用主程序)。
     * 编译失败(含 JsonParseException 等运行时异常,评审 #3)回退活跃着色器并留痕。
     *
     * @param provider 预览资源源(被预览包/模组 classpath 优先,当前栈兜底)
     */
    public void compilePreviewShader(ResourceProvider provider) {
        closePreviewShader();
        try {
            ShaderInstance shader = new ShaderInstance(provider,
                    Platform.id(EnchantedOutlines.MODID, PREVIEW_SHADER_NAME), DefaultVertexFormat.NEW_ENTITY);
            this.previewShader = shader;
            this.previewAlphaBoostUniform = shader.getUniform("OutlineAlphaBoost");
            this.previewCutoutUniform = shader.getUniform("OutlineCutout");
            this.previewBlendUniform = shader.getUniform("OutlineBlend");
            this.previewDepthWriteUniform = shader.getUniform("OutlineDepthWrite");
            EnchantedOutlines.LOGGER.info("[OutlineRenderer] 预览着色器已热加载: {}", PREVIEW_SHADER_NAME);
        } catch (Exception e) {
            EnchantedOutlines.LOGGER.warn("[OutlineRenderer] 预览着色器热加载失败, 回退活跃着色器: {}", e.getMessage());
            closePreviewShader();
        }
    }

    /** 释放预览着色器(GL 程序 close;资源重载挂钩与预览屏 removed() 调用)。 */
    public void closePreviewShader() {
        if (this.previewShader != null) {
            try {
                this.previewShader.close();
            } catch (Throwable ignored) {
                // close 失败不影响后续(实例引用随即置空)
            }
        }
        this.previewShader = null;
        this.previewAlphaBoostUniform = null;
        this.previewCutoutUniform = null;
        this.previewBlendUniform = null;
        this.previewDepthWriteUniform = null;
    }

    /** 预览着色器槽位是否已热装(渲染期间活跃)。 */
    public boolean isPreviewShaderActive() {
        return this.previewShader != null;
    }

    /**
     * GUI/描边 RenderType 当前应绑定的着色器:预览热加载窗口返回被预览包的
     * 着色器(以轮廓包为准),其余返回常规描边着色器。
     */
    private ShaderInstance activeGuiShader() {
        return this.previewShader != null ? this.previewShader : this.outlineShader;
    }

    /**
     * 清空全部渲染缓存,供<b>资源重载</b>与<b>加入/离开世界</b>时调用。
     * <p>
     * 多人游戏"退出后重进渲染严重错误"(issue #1)根因:进入服务器下载/应用资源包会触发
     * 资源重载,TextureManager 销毁全部动态纹理,而本渲染器的 RenderType 缓存
     * ({@link #worldOutlineRenderTypes}/{@link #armorRenderTypes} 等)与近似模型缓存
     * ({@link #shieldModel}/{@link #tridentModel})从不清理 → 旧缓存引用已失效的资源,
     * 描边渲染成 missing 纹理/错误状态;进单人世界恰好触发 RegisterShadersEvent 清理
     * 一部分缓存才"恢复"。修复:统一入口,资源重载与进出世界都清空。
     * <ul>
     *   <li>形状纹理/亮度缓存:纹理文件变更后重算;</li>
     *   <li>RenderType 缓存:纹理位置可能指向已销毁的动态纹理,重建引用新纹理;</li>
     *   <li>盾牌/三叉戟近似模型:持有旧 transforms/旧 atlas sprite 引用,重建。</li>
     * </ul>
     */
    public void invalidateCaches() {
        this.shapeTextures.clear();        this.animFrameTextures.clear(); // BUG1:序列图首帧烘焙纹理(动态纹理随重载失效)
        this.spriteFrameTracker.clear(); // 帧感知:精灵重载后 contents 为新实例,旧记录随弱引用回收,显式清理兜底
        this.lumaCache.clear();
        this.worldOutlineRenderTypes.clear();
        this.worldEmissiveGlowRenderTypes.clear();
        this.armorRenderTypes.clear();
        this.armorGuiRenderTypes.clear();
        this.armorFallbackColorTypes.clear();
        this.armorFallbackColorGlowTypes.clear();
        this.armorDepthRenderTypes.clear();
        this.armorFallbackDepthTypes.clear();
        this.armorSealRecorder.reset();
        this.armorSealRenderType = null;
        this.armorSealPending = false;
        this.armorSealDepthPush = DEFAULT_WORLD_DEPTH_PUSH;
        this.geoRenderTypes.clear();
        this.geoGuiRenderTypes.clear();
        this.guiShapeRenderTypes.clear();
        this.worldShapeRenderTypes.clear();
        this.worldDepthWriteTypes.clear();
        this.handOutlineRenderType = null;
        this.worldHandOutlineRenderType = null;
        this.worldHandOutlinePureRenderType = null;
        this.handOutlinePureRenderType = null;
        this.shieldModel = null;
        this.shieldTransforms = null;
        this.tridentModel = null;
        this.tridentTransforms = null;
        this.modelGeometryCache.clear();
        this.lionfishOutline.invalidate(); // Lionfish 静态几何缓存(WeakHashMap,模型换实例自动回收)
        this.geoOutline.invalidate();      // Geo 静态几何/模型解析/盔甲检测缓存
        this.transparentTextureCache.clear();
        SodiumCompat.invalidate();         // Sodium 精灵标记缓存(弱引用,显式清理兜底)
    }

    /**
     * 描边批次安全兜底 flush(供各 mixin 顶层 finally 调用,批次闭合铁律)。
     * <p>
     * <b>事故背景(2026-09-25,"头顶巨大模型"根因之一)</b>:描边各路径
     * {@code getBuffer} 写入顶点后,若中途异常被顶层 {@code catch (Throwable ignored)}
     * 吞掉且无人 endBatch,半写脏批会滞留在共享 builder 里;下一次任意描边路径
     * {@code getBuffer} 到<b>不同</b> RenderType 时,该批被当场以<b>当时的 GL 状态/
     * 坐标系</b>画出(或同 RenderType 时被续写合并)—— 手持局部空间的顶点在世界
     * 渲染阶段上屏,表现为"巨大模型出现在错误位置"。所有 mixin 顶层入口在 finally
     * 里调用本方法,保证无论内部哪条路径异常/提前退出,描边缓冲都不跨渲染阶段滞留。
     * <p>
     * 正常路径已 endBatch 后再调用是空批 no-op(空批 flush 不产生绘制),零视觉影响。
     */
    public void flushOutlineBatch() {
        try {
            this.outlineBuffers.endBatch();
        } catch (Throwable ignored) {
            // flush 自身失败也绝不影响本体渲染
        }
    }

    /**
     * 重置盔甲描边两遍法状态(每个 renderArmorPiece 入口最开头调用)。
     * <p>
     * 防止上一次调用异常中途退出(没跑到 RETURN)时残留的顶点记录或待补写标记
     * 被下一次入口误用。
     */
    public void cancelArmorSeal() {
        this.armorSealPending = false;
        this.armorSealRenderType = null;
        this.armorSealDepthPush = DEFAULT_WORLD_DEPTH_PUSH;
        this.armorSealRecorder.reset();
    }

    /**
     * 盔甲描边第二遍:只写深度(本体渲染完成后调用)。
     * <p>
     * 第一遍(HEAD,本体前)只写颜色不写深度,本体后画会直接覆盖内部薄板接缝。
     * ⚠️ 本体顶点在实体共享缓冲里是<b>延迟 flush</b> 的:不先把本体 flush 出来,
     * 第二遍写的深度会与共面薄板本体 z-fighting/挡本体(2027-01-02 远处整盔甲
     * 冒方格回归)→ 先用 {@code endLastBatch()} 把本体真正上屏,再回放记录的壳
     * 顶点到只写深度 RenderType(带第一遍抬高的视线后推,避免与共面本体抢深度)。
     *
     * @param buffers 本体实体渲染的 MultiBufferSource(通常是共享 BufferSource)
     */
    public void sealArmorOutlineDepth(MultiBufferSource buffers) {
        if (!this.armorSealPending) {
            return;
        }
        this.armorSealPending = false;
        RenderType type = this.armorSealRenderType;
        this.armorSealRenderType = null;
        if (type == null || this.armorSealRecorder.count() == 0 || this.outlineShader == null) {
            this.armorSealRecorder.reset();
            return;
        }
        try {
            if (!(buffers instanceof MultiBufferSource.BufferSource buffered)) {
                // 特殊包装缓冲无法主动 flush 本体 → 放弃深度补写;本体稍后仍会覆盖第一遍颜色
                return;
            }
            buffered.endLastBatch();
            setOutlineAlphaBoost(2.0f);
            // setOutlineAlphaBoost 会把后推量重置为默认值;沿用第一遍壳位移抬高的量
            this.worldDepthPush = Math.max(DEFAULT_WORLD_DEPTH_PUSH, this.armorSealDepthPush);
            this.armorSealRecorder.replay(this.outlineBuffers.getBuffer(type));
        } catch (Throwable t) {
            logOutlineFailure("armor-seal", "", t);
        } finally {
            this.armorSealRecorder.reset();
            flushOutlineBatch();
        }
    }

    /**
     * 设置描边 alpha 强化倍率(OutlineAlphaBoost uniform)。
     * <p>
     * 描边画的是物品贴图的 alpha 遮罩,贴图边缘自带抗锯齿渐变(alpha&lt;1);
     * 手持描边在远处场景背景下会显得半透明,抬高倍率让描边更实心。
     * GUI 传 1.0(保持原样),手持传 2.0。
     */
    void setOutlineAlphaBoost(float boost) {
        rainbowTimeMs = System.currentTimeMillis();
        ShaderInstance shader = this.outlineShader;
        if (shader == null) {
            return;
        }
        // 内置预览专用实例同步设置(同 uniform 契约,见 setOutlineBuiltinShader)
        if (this.previewShader != null) {
            Uniform builtin = this.previewAlphaBoostUniform;
            if (builtin != null) {
                builtin.set(pulseModulated(boost));
            }
        }
        // 各渲染路径默认半透明 → 重置 cutout;需要不透明的路径(物品展示框)在 boost
        // 之后再用 setOutlineCutout(true) 覆盖(见 renderHandOutline 6 参重载)。
        setOutlineCutout(false);
        // 世界描边默认写深度(顶点由 DepthPushConsumer 沿相机视线后推);GUI 不写深度。
        this.worldDepthPush = DEFAULT_WORLD_DEPTH_PUSH;
        setOutlineDepthWrite(!isInGuiRender());
        // 默认不混入贴图 RGB:3D 几何壳颜色全在顶点色里;扁平形状纹理/盔甲混色路径
        // 在各自绘制前用 setOutlineBlend(1) 覆盖。
        setOutlineBlend(0.0f);
        setEffectUniforms();
        Uniform uniform = this.outlineAlphaBoostUniform;
        if (uniform != null) {
            uniform.set(pulseModulated(boost));
        }
    }

    /**
     * 效果系统 uniform 喂入(2026-12-06):OutlinePackMeta.effect() 声明 →
     * mode=1 + palette 4 色 + 参数(density/size/twinkle/period)。本方法经
     * {@link #setOutlineAlphaBoost}(全部描边绘制路径的公共入口)每次绘制
     * 前调用;无声明时 mode=0(fsh 原路径,行为逐位不变)。palette 不足 4 色
     * 时用首色补齐(fsh 按 4 相插值,1~3 色 palette 循环仍平滑)。
     */
    private void setEffectUniforms() {
        if (this.effectModeUniform == null) {
            return;
        }
        if (Config.rainbowModeActive()) {
            // 极光虹灯(EffectMode=2):shader 程序化时空彩虹(空间渐变 + 流动);
            // 相位含每物品速度/相位(同屏错落),顶点色 rgb 被 shader 忽略、只留 alpha。
            this.effectModeUniform.set(2);
            Uniform rainbow = this.rainbowParamsUniform;
            if (rainbow != null) {
                rainbow.set(ColorResolver.rainbowPhaseAt(currentOutlinedItem()),
                        ColorResolver.RAINBOW_SPREAD, 0f, 0f);
            }
            return;
        }
        OutlineEffect effect = OutlineEffectConverter.current();
        if (effect == null) {
            OutlineEffectConverter.uploadGpu(this.effectModeUniform, this.effectColorUniforms,
                    this.effectParamsUniform, 0f, 0f, 0f, 0f);
            return;
        }
        OutlineEffectConverter.uploadGpu(this.effectModeUniform, this.effectColorUniforms,
                this.effectParamsUniform, effect.starDensity(), effect.starSize(),
                effect.twinkleSec(), Math.max(1f, effect.colorCycle().periodTicks()));
    }

    /**
     * 描边脉动调制(2026-11-01,「描边脉动」配置)。
     * <p>
     * {@link Config#PULSE_EFFECT} 开启时,alpha boost 乘以随时间正弦波动的系数
     * (0.875 ± 0.125,即 0.75..1.0;周期 = 3200ms ÷ pulseSpeed)。半透明混合路径
     * (手持/掉落物/世界 emissive/自定义 shader 半透明)呈呼吸感;<b>硬切不透明路径
     * (物品展示框 cutout / 无光影纯色)的输出 alpha 恒为 1,乘法不改变输出</b>,
     * 天然满足"必须看清的场景不呼吸"的语义,无需路径级判定。
     *
     * @param boost 原始 alpha boost(1.0 手持 / 2.0 盔甲等)
     * @return 调制后的 boost;脉动关闭时原样返回
     */
    private static float pulseModulated(float boost) {
        if (!Config.PULSE_EFFECT.get()) {
            return boost;
        }
        double speed = Math.max(0.2, Config.PULSE_SPEED.get());
        long period = (long) (3200.0 / speed);
        double phase = (System.currentTimeMillis() % period) / (double) period * 2.0 * Math.PI;
        return boost * (0.875f + 0.125f * (float) Math.sin(phase));
    }

    /**
     * 设置描边着色器是否进入"写深度通道"(OutlineDepthWrite uniform,2026-12-19)。
     * <p>
     * 世界描边 RenderType 开启了深度写入,而自定义 shader 无法用 GL alpha test →
     * fsh 在该开关为 1 时丢弃 a&lt;0.05 的透明像素(否则扁平物品整块矩形 quad 都会
     * 写深度,挡住背景几何/光影天空合成)。GUI 路径恒为 0,行为与旧版逐位一致。
     * 旧轮廓包覆盖的 outline.fsh 未声明该 uniform 时 getUniform 返回 null → 无效果。
     *
     * @param depthWrite true = 世界描边写深度通道
     */
    private void setOutlineDepthWrite(boolean depthWrite) {
        Uniform uniform = this.outlineDepthWriteUniform;
        if (uniform != null) {
            uniform.set(depthWrite ? 1.0f : 0.0f);
        }
        if (this.previewShader != null) {
            Uniform builtin = this.previewDepthWriteUniform;
            if (builtin != null) {
                builtin.set(depthWrite ? 1.0f : 0.0f);
            }
        }
    }

    /**
     * 设置描边是否硬切不透明(OutlineCutout uniform)。
     * <p>
     * 半透明混合下,贴图边缘渐变像素(alpha&lt;1)即使 boost 抬升后仍透出背景 →
     * 物品展示框等<b>背景物体</b>在明亮场景中轮廓几乎不可见。开启后 fsh 把任何
     * 非透明像素切成 alpha=1.0 的纯色,轮廓完全不透明。
     *
     * @param opaque true = 不透明硬切(展示框),false = 半透明(手持/GUI/默认)
     */
    private void setOutlineCutout(boolean opaque) {
        ShaderInstance shader = this.outlineShader;
        if (shader == null) {
            return;
        }
        Uniform uniform = this.outlineCutoutUniform;
        if (uniform != null) {
            uniform.set(opaque ? 1.0f : 0.0f);
        }
        // 内置预览专用实例同步设置(同 uniform 契约,见 setOutlineBuiltinShader)
        if (this.previewShader != null) {
            Uniform builtin = this.previewCutoutUniform;
            if (builtin != null) {
                builtin.set(opaque ? 1.0f : 0.0f);
            }
        }
    }

    /**
     * 设置描边颜色是否混入贴图 RGB(OutlineBlend uniform)。
     * <p>
     * fsh 的颜色公式:{@code vertexColor.rgb × mix(1, texel.rgb, OutlineBlend)}:
     * <ul>
     *   <li>{@code blend=0}(默认):纯描边色 —— 3D 几何壳路径的颜色全在顶点色里
     *       {@code emitVertexNormalExpand} / {@code renderGui3dInflate} 等;</li>
     *   <li>{@code blend=1}:混入贴图 RGB —— 扁平"形状纹理"把描边色烘焙进贴图
     *       (顶点色为白 → 结果 = 描边色,修复 GUI/手持扁平描边被渲染成<b>白色</b>
     *       的事故);以及盔甲混色开({@link Config#ARMOR_PIXEL_COLOR_GLINT})时
     *       描边色 × 盔甲纹理色混合。</li>
     * </ul>
     * ⚠️ uniform 是 shader 程序级全局状态,必须在<b>该批顶点 flush 之前</b>设置、
     * 且各绘制路径在 setOutlineAlphaBoost 里已默认重置为 0,路径内再按需覆盖;
     * 每个绘制都在 endBatch 收尾,不存在 3D/扁平跨批污染。
     *
     * @param blend 0 = 纯描边色(默认);1 = 混入贴图 RGB
     */
    private void setOutlineBlend(float blend) {
        Uniform uniform = this.outlineBlendUniform;
        if (uniform != null) {
            uniform.set(blend);
        }
        // 内置预览专用实例同步设置(同 uniform 契约,见 setOutlineBuiltinShader)
        if (this.previewShader != null) {
            Uniform builtin = this.previewBlendUniform;
            if (builtin != null) {
                builtin.set(blend);
            }
        }
    }

    /**
     * 渲染描边。调用方需已完成前置判断(总开关、附魔、entity、custom renderer)。
     *
     * @param pose      GuiGraphics.pose()(原始 GUI 帧 PoseStack)
     * @param model     GUI 上下文解析出的物品 BakedModel
     * @param x         物品格子 x(像素)
     * @param y         物品格子 y(像素)
     * @param quadSize  GuiGraphics 私有 renderItem 的 quadSize 参数(3D 物品的 z 偏移)
     * @param color     ARGB 描边颜色
     * @param thickness 描边厚度(像素,可浮点)
     */
    @SuppressWarnings("deprecation") // getTransforms 在 1.21.1 已过时但 vanilla ItemRenderer 同款使用,无更优替代
    public void renderOutline(PoseStack pose, BakedModel model,
                              int x, int y, int quadSize, int color, float thickness) {
        if (thickness <= 0f || this.outlineShader == null) {
            return;
        }
        setOutlineAlphaBoost(1.0f);

        int packedColor = 0xFF000000 | (color & 0xFFFFFF);
        int z = 150 + (model.isGui3d() ? quadSize : 0);

        // 几何(quads / 法线外扩预处理)按 BakedModel 缓存,同物品多格共享,不再每帧重算
        ModelGeometry geo = geometryOf(model);
        List<BakedQuad> quads = geo.quads;
        if (quads.isEmpty()) {
            return;
        }

        if (model.isGui3d()) {
            // 3D 物品(方块/铁砧/盾牌等):顶点法线平均外扩(见 renderGui3dInflate)。
            // 用 COLOR_WRITE(不写深度)的 RenderType,本体随后覆盖中心露出外扩环。
            VertexConsumer shellConsumer = outlineBuffers.getBuffer(handOutlineRenderType());
            renderGui3dInflate(pose, geo, x, y, z, model, shellConsumer, packedColor, thickness);
        } else {
            // 扁平物品:8 方向屏幕偏移(各方向整体平移,屏幕像素语义)。
            // 基础矩阵链(scale + display transform + 居中)与方向无关 → 只应用一次。
            // ⚠️ 用形状纹理路径(renderFlatOutlineShape),不依赖模型 UV 采样 BLOCK_SHEET
            // —— 模组扁平模型 UV 常为 [0,1] 全图,旧 emitQuad 采样越界 → 平面正方形
            // (2026-08-16 事故,见 renderFlatOutlineShape 注释)。
            // ⚠️ GUI 是屏幕空间渲染,不经 Iris 光影(见 needVanillaShaderFallback 注释),
            // 由 GuiGraphicsMixin 设置的 IN_GUI_RENDER 标记保证本路径恒用自定义 shader——
            // 若按光影状态切 emissive,开光影时背包扁平物品轮廓会变淡灰(2026-08-31
            // 事故:方块走 handOutlineRenderType 恒自定义不受影响,扁平物品在此被错误
            // fallback)。
            pose.pushPose();
            try {
                pose.translate(x + 8, y + 8, z);
                pose.scale(16.0F, -16.0F, 16.0F);
                model.getTransforms().getTransform(ItemDisplayContext.GUI).apply(false, pose);
                pose.translate(-0.5F, -0.5F, -0.5F);
                renderFlatOutlineShape(geo, pose, color, thickness);
            } finally {
                pose.popPose();
            }
        }
        // 立即绘制描边:保证在物品本体(由 GuiGraphics 后续 flush)之前完成。
        outlineBuffers.endBatch();
    }

    /**
     * GUI 3D 物品描边:与手持 3D 同构的<b>顶点法线平均外扩</b>(见 {@link #renderVertexNormalExpand})。
     * <p>
     * 整体缩放壳(绕包围盒中心放大)的外扩量 = (scale-1)×点到中心距离 → 离中心远的
     * 部分(立体物品的上下两端)外扩更多,视觉上轮廓向模型上方偏移、且 thickness
     * 越大越明显。顶点法线固定距离外扩则描边宽度处处相等,消除偏移。
     */
    private void renderGui3dInflate(PoseStack pose, ModelGeometry geo, int x, int y, int z,
                                    BakedModel model, VertexConsumer consumer,
                                    int packedColor, float thickness) {
        pose.pushPose();
        try {
            pose.translate(x + 8, y + 8, z);
            pose.scale(16.0F, -16.0F, 16.0F);
            model.getTransforms().getTransform(ItemDisplayContext.GUI).apply(false, pose);
            pose.translate(-0.5F, -0.5F, -0.5F);
            // GUI 1 模型单位 = 16px,扁平物品屏幕偏移为 thickness×0.5px →
            // 模型空间偏移 = thickness×0.5/16,保持两种路径描边宽度一致。
            // 顶点法线外扩贴合表面、无中心偏移,与手持 3D 一致。
            renderVertexNormalExpand(geo, pose, consumer, packedColor,
                    thickness * THICKNESS_SCALE / 16.0f);
        } finally {
            pose.popPose();
        }
    }

    /** 顶点位置 key(用原始 float 位做 equals/hashCode,精确去重共享顶点;捕获路径共用)。 */
    record Position(float x, float y, float z) {
    }

    /**
     * 外扩预处理顶点:位置/UV + 平均法线方向(已归一化)。
     * 由 {@link #prepareExpand} 一次性算好缓存进 {@link ModelGeometry},
     * 帧内只做矩阵变换,不再每帧分配 HashMap 与顶点对象。
     */
    private record ExpandVertex(float x, float y, float z, float u, float v,
                                float nx, float ny, float nz) {
    }

    /**
     * 单个 BakedModel 的渲染预处理缓存(模型不可变 → 一次性计算,帧间复用)。
     * <p>
     * 原实现里 {@link #collectQuads(BakedModel)} 与顶点法线平均外扩在<b>每次渲染</b>
     * 都重新执行:GUI 中同一物品 64 格 → 每帧 64 次全模型遍历 + 64 次法线 HashMap;
     * 手持/盔甲每帧同样重复。这里按 BakedModel 实例缓存全部与帧无关的结果:
     * <ul>
     *   <li>{@link #quads}:模型全部 quad(collectQuads 结果);</li>
     *   <li>{@link #expandVertices} / {@link #expandNormals}:顶点法线平均外扩的预处理
     *       (顶点坐标 + 归一化平均法线方向 + 每 quad 面法线),帧内只做矩阵变换;</li>
     *   <li>{@link #bySprite} / {@link #spriteQuadIndices}:按 sprite 分组
     *       (扁平物品形状纹理路径),索引映射一次算好,帧内按索引取法线;</li>
     *   <li>{@link #luma}:主 sprite 平均感知亮度(关闭混色时按物体颜色压暗曝光)。</li>
     * </ul>
     * <p>
     * ⚠️ <b>缓存纪律(AGENTS.md #4)</b>:只缓存与帧无关的输入(顶点坐标/UV/法线),
     * 帧内仍做矩阵变换;任何优化不得改变渲染结果 —— 改完后必须在开启/关闭光影
     * 两种模式下验证形状与颜色不变。
     */
    private static final class ModelGeometry {
        final List<BakedQuad> quads;
        final List<ExpandVertex[]> expandVertices;
        final List<Vec3i> expandNormals;
        final Map<TextureAtlasSprite, List<BakedQuad>> bySprite;
        /** 每个 sprite 的 quad 在 {@link #quads} 中的索引(与 {@link #bySprite} 顺序一致,用于取法线)。 */
        final Map<TextureAtlasSprite, int[]> spriteQuadIndices;
        final float luma;
        /** 是否全部 quad 使用 stone 精灵(盾牌/三叉戟盒模型,光影 fallback 下恒纯白纯色)。 */
        final boolean allStone;
        /**
         * 每个 sprite 在模型空间的 XY 包围盒 `{minX,minY,maxX,maxY}`
         * (轮廓膨胀描边的顶点外扩基准,2026-12-13)。
         * <p>
         * 膨胀描边把整张 quad 按包围盒中心<b>逐轴等比放大</b> pad 个 texel,
         * UV 同时映射到带 padding 的纹理,于是描边形状 = 贴图 alpha 的像素膨胀
         * (不再是整张 quad 平移副本)。
         */
        final Map<TextureAtlasSprite, float[]> spriteBounds;

        ModelGeometry(BakedModel model) {
            this.quads = collectQuads(model);
            List<Vec3i> normals = new ArrayList<>(quads.size());
            for (BakedQuad q : quads) {
                normals.add(safeQuadNormal(q));
            }
            this.expandNormals = normals;
            this.expandVertices = prepareExpand(quads, normals);
            Map<TextureAtlasSprite, int[]> spriteIndices = new LinkedHashMap<>();
            this.bySprite = groupBySprite(quads, spriteIndices);
            this.spriteQuadIndices = spriteIndices;
            this.luma = mainSpriteLuma(quads);
            this.allStone = usesOnlyStoneSprite(quads);
            this.spriteBounds = spriteBounds(quads);
        }
    }

    /**
     * 计算每个 sprite 的模型空间 XY 包围盒(膨胀描边顶点外扩用)。
     *
     * @param quads 模型全部 quad
     * @return sprite → `{minX,minY,maxX,maxY}`
     */
    private static Map<TextureAtlasSprite, float[]> spriteBounds(List<BakedQuad> quads) {
        Map<TextureAtlasSprite, float[]> out = new LinkedHashMap<>();
        for (BakedQuad quad : quads) {
            TextureAtlasSprite sprite = quad.getSprite();
            if (sprite == null) {
                continue;
            }
            float[] box = out.computeIfAbsent(sprite, k -> new float[] {
                    Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE });
            int[] v = quad.getVertices();
            for (int i = 0; i + 8 <= v.length; i += 8) {
                float x = Float.intBitsToFloat(v[i]);
                float y = Float.intBitsToFloat(v[i + 1]);
                box[0] = Math.min(box[0], x);
                box[1] = Math.min(box[1], y);
                box[2] = Math.max(box[2], x);
                box[3] = Math.max(box[3], y);
            }
        }
        return out;
    }

    /**
     * 取 quad 的面法线,兼容任意模组模型。
     * <p>
     * {@code BakedQuad.getDirection()} 可返回 null:vanilla 语义里 null 表示"无方向"的
     * 未着色面,部分模组手写 BakedQuad 时构造器传 null(构造器不校验)。原版
     * {@code VertexConsumer.putBulkData} 对此会 NPE,但我们的描边在物品本体<b>之前</b>
     * 执行,必须先兜底。做法:direction 为 null 时,用前 3 个顶点的叉积推导法线
     * (退化面返回零向量,该面不参与外扩,但不崩溃)。
     */
    private static Vec3i safeQuadNormal(BakedQuad quad) {
        Direction dir = quad.getDirection();
        if (dir != null) {
            return dir.getNormal();
        }
        int[] v = quad.getVertices();
        if (v.length < 24) { // 不足 3 个完整顶点,无法叉积
            return Vec3i.ZERO;
        }
        float ax = Float.intBitsToFloat(v[0]);
        float ay = Float.intBitsToFloat(v[1]);
        float az = Float.intBitsToFloat(v[2]);
        float bx = Float.intBitsToFloat(v[8]);
        float by = Float.intBitsToFloat(v[9]);
        float bz = Float.intBitsToFloat(v[10]);
        float cx = Float.intBitsToFloat(v[16]);
        float cy = Float.intBitsToFloat(v[17]);
        float cz = Float.intBitsToFloat(v[18]);
        // (b-a) × (c-a),再归一化到整数坐标 Vec3i
        float abx = bx - ax, aby = by - ay, abz = bz - az;
        float acx = cx - ax, acy = cy - ay, acz = cz - az;
        float nx = aby * acz - abz * acy;
        float ny = abz * acx - abx * acz;
        float nz = abx * acy - aby * acx;
        float lenSq = nx * nx + ny * ny + nz * nz;
        if (lenSq <= 1e-6f) {
            return Vec3i.ZERO; // 退化面
        }
        float inv = 1.0f / (float) Math.sqrt(lenSq);
        return new Vec3i(Math.round(nx * inv), Math.round(ny * inv), Math.round(nz * inv));
    }

    /**
     * 顶点法线平均外扩(立体物品):每个顶点沿<b>相邻面法线平均值</b>方向移动固定距离。
     * <p>
     * 优点:描边贴合表面、厚度均匀,<b>不依赖任何几何中心</b> → 视觉重心≠几何中心、
     * 或细长物品(三叉戟 pole 两端、盾牌薄板)不会"向一端偏移"。这也是图形学中
     * 生成外扩轮廓(膨胀壳)的标准做法。
     * <p>
     * 注意:扁平物品(单层平面)顶点法线只有 ±z,外扩沿 z 不可见 → 扁平物品不走本方法,
     * 改用整体 8 方向平移(UV 不变,剑形轮廓均匀外扩)。
     * <p>
     * <b>性能</b>:法线平均计算与顶点数据(坐标/UV/方向)与帧无关,已由
     * {@link ModelGeometry} 一次性预处理缓存;本方法每帧只做矩阵变换与顶点写入,
     * 不再分配 HashMap / 顶点对象(共享顶点仍按 quad 重复输出,与 GPU 顶点级语义一致)。
     *
     * @param geo         模型几何缓存(含外扩预处理)
     * @param pose        已居中(translate(-0.5))的 PoseStack
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param offset      外扩距离(模型单位)
     */
    private void renderVertexNormalExpand(ModelGeometry geo, PoseStack pose, VertexConsumer consumer,
                                          int packedColor, float offset) {
        renderVertexNormalExpand(geo, pose, consumer, packedColor, offset, null);
    }

    /**
     * 顶点法线平均外扩(按 quad 索引子集发射)。
     * <p>
     * 供光影 fallback 的"逐 sprite 形状纹理"路径使用:同一模型的不同 sprite 需要绑定
     * 不同的采样纹理(纹理在 RenderType 级),故按 {@link ModelGeometry#spriteQuadIndices}
     * 分组发射。几何算法与全量版本完全一致,仅限定参与发射的 quad 范围。
     *
     * @param geo         模型几何缓存(含外扩预处理)
     * @param pose        已居中的 PoseStack
     * @param consumer    顶点写入目标(该 sprite 对应的 RenderType 缓冲)
     * @param packedColor 描边色(ABGR 打包)
     * @param offset      外扩距离(模型单位)
     * @param quadIndices 参与发射的 quad 索引(按 {@link ModelGeometry#quads} 顺序);
     *                    null = 全部 quad
     */
    private void renderVertexNormalExpand(ModelGeometry geo, PoseStack pose, VertexConsumer consumer,
                                          int packedColor, float offset, int[] quadIndices) {
        Matrix4f poseMatrix = pose.last().pose();
        Vector3f tmp = new Vector3f(); // 复用,避免每顶点分配
        Vector3f tmpN = new Vector3f(); // 复用:渲染空间面法线
        boolean gui = isInGuiRender();
        // 深度后推量必须 > 外扩壳朝相机的最大位移(本方法沿法线外移 offset)
        raiseWorldDepthPush(offset + NORMAL_EPSILON + 0.01f);
        // ε 推挤(见 NORMAL_EPSILON):正常外扩之外额外沿法线推 1e-4,描边面与本体
        // 表面永不共面(防 z-fighting 边界情况)
        float off = offset + NORMAL_EPSILON;
        List<ExpandVertex[]> quadVertices = geo.expandVertices;
        List<Vec3i> quadNormals = geo.expandNormals;
        int count = quadIndices == null ? quadVertices.size() : quadIndices.length;
        for (int k = 0; k < count; k++) {
            int qi = quadIndices == null ? k : quadIndices[k];
            Vec3i n = quadNormals.get(qi);
            ExpandVertex[] verts = quadVertices.get(qi);
            // 3D 描边壳面剔除:面法线经法线矩阵变换到渲染空间,面中心取外扩后 4 顶点均值
            pose.last().transformNormal(n.getX(), n.getY(), n.getZ(), tmpN);
            float cx = 0f, cy = 0f, cz = 0f;
            for (ExpandVertex v : verts) {
                Vector3f p = poseMatrix.transformPosition(
                        v.x() + v.nx() * off, v.y() + v.ny() * off, v.z() + v.nz() * off, tmp);
                cx += p.x();
                cy += p.y();
                cz += p.z();
            }
            float inv = verts.length > 0 ? 1.0f / verts.length : 0f;
            if (!isFacingCamera(tmpN.x(), tmpN.y(), tmpN.z(), cx * inv, cy * inv, cz * inv, gui)) {
                continue;
            }
            for (ExpandVertex v : verts) {
                Vector3f p = poseMatrix.transformPosition(
                        v.x() + v.nx() * off, v.y() + v.ny() * off, v.z() + v.nz() * off, tmp);
                consumer.addVertex(p.x(), p.y(), p.z(), packedColor, v.u(), v.v(),
                        OverlayTexture.NO_OVERLAY, FULL_BRIGHT, n.getX(), n.getY(), n.getZ());
            }
        }
    }

    /**
     * 手持描边(第一/第三人称世界渲染)。
     * <p>
     * 3D 世界物品不能像 GUI 那样做屏幕像素偏移,改用壳以描边色渲染、
     * <b>不写深度</b>(COLOR_WRITE),物品本体随后覆盖中心,露出外扩环:
     * <ul>
     *   <li>3D 物品(三叉戟/盾牌/方块等):顶点法线平均外扩 —— 每个顶点沿相邻面
     *       法线平均值方向移动固定距离,描边贴合表面、厚度均匀。不依赖几何中心,
     *       细长物品(三叉戟 pole)两端对称延伸,不会"向一端偏移"。</li>
     *   <li>扁平物品(剑/工具等):整体平面内 8 方向平移,UV 不变 → 剑形轮廓
     *       均匀外扩、边缘贴合。移动顶点会拉伸 UV → 外扩量 = (scale-1)×到中心
     *       距离,剑身中部离中心近、外扩少,剑头离中心远、外扩多 → 轮廓裂开;
     *       整体平移则每个方向外扩量恒定,与 GUI 扁平物品的屏幕偏移同思路。</li>
     * </ul>
     * 调用方需已完成 display transform 与 translate(-0.5) 居中。
     *
     * @param model     物品 BakedModel(手持变体已由调用方解析)
     * @param pose      已居中(translate(-0.5,-0.5,-0.5))的 PoseStack
     * @param color     ARGB 描边颜色
     * @param thickness 描边厚度(像素语义,可浮点)
     */
    public void renderHandOutline(BakedModel model, PoseStack pose, int color, float thickness) {
        // 手持描边发光半透明:boost=1.0(物品内部≈1、边缘渐变更淡),配合全亮光照呈
        // 半透明发光效果;不再抬升到 2.0(那会让第一人称近距物品的描边完全实心不透明)。
        renderHandOutline(model, pose, color, thickness, 1.0f, false);
    }

    /**
     * 手持描边,可指定 alpha 强化与<b>是否硬切不透明</b>。
     * <p>
     * 偏移系数不变,仅着色器 alpha 处理不同:
     * <ul>
     *   <li>半透明(opaque=false):boost 抬升贴图边缘渐变 alpha,仍带混合 —— 第一人称
     *       近距手持保持发光效果;</li>
     *   <li>不透明(opaque=true):fsh 把非透明像素硬切为 alpha=1.0 纯色,轮廓完全不透明。
     *       物品展示框(FIXED)等<b>背景物体</b>贴墙/距玩家远,半透明描边在明亮场景中
     *       几乎不可见,必须不透明才能看清。</li>
     * </ul>
     *
     * @param boost  OutlineAlphaBoost(半透明 1.0;不透明 2.0 确保内部像素切满)
     * @param opaque true = 硬切不透明(物品展示框),false = 半透明(手持/掉落物)
     */
    public void renderHandOutline(BakedModel model, PoseStack pose, int color, float thickness,
                                  float boost, boolean opaque) {
        if (thickness <= 0f || this.outlineShader == null) {
            return;
        }
        setOutlineAlphaBoost(boost);
        setOutlineCutout(opaque);
        // 几何(quads / 法线外扩预处理 / 平均亮度)按 BakedModel 缓存,帧间复用
        ModelGeometry geo = geometryOf(model);
        List<BakedQuad> quads = geo.quads;
        if (quads.isEmpty()) {
            return;
        }
        int packedColor = 0xFF000000 | (color & 0xFFFFFF);
        // 动画色物品(资源包 cycle 定义 / RPG 虹灯内置包):色相逐帧变化,
        // 与物品贴图混色无意义(2026-12-05 修复"虹灯 × 物品贴图 = 过度渗透发暗"),
        // 与扁平路径的 animated 语义对齐 —— 3D 一律走纯色(WHITE 采样)。
        boolean animated = isAnimatedColorWithPreview(currentOutlinedItem());

        // 光影兼容:自定义 shader 在 Iris 下被跳过 → 改用内置 emissive 通道;
        // 纯色只能靠"烘白/描边色形状纹理 + 顶点色"表达(emissive 无法屏蔽 texel.rgb)。
        // 展示框(opaque=true)走 alpha 二值化(hard cut),手持/掉落物保持半透明发光。
        // 扁平物品的形状来源见铁律 3.5(轮廓膨胀 + 单份放大 quad)。
        // ⚠️ 形状算法是"统一轮廓"设计(AGENTS.md #3):下方各分支只换"采样纹理"与
        // "几何算法"的既定组合,不得拆分/替换形状来源 —— 扁平=形状纹理、
        // 3D=顶点法线外扩、盔甲/鞘翅/投掷物=逐 cube 放大壳,保持 v0.1.2 语义。
        boolean fallback = needVanillaShaderFallback();
        // (v0.3.1 终版)扁平物品恒纯色:原"关混色走形状纹理、开混色走 BLOCK_SHEET"
        // 分叉已随混色废弃而合并 —— 光影/无光影统一走 renderFlatOutlineShape(纯色烘焙)
        // 或 emissive+烘焙纹理,不再有采样原纹理的染暗路径。
        float offset = thickness * THICKNESS_SCALE * HAND_INFLATE_PER_THICKNESS;
        // 混色开 = 光影 + 混色强度>0 + 非强制纯色 + 非动画色物品
        // (3D 与扁平共用判定;色相混合模式下亮度恒定,与纯色观感一致)
        boolean mixWanted = fallback && mixStrengthQuantized() > 0
                && !ColorResolver.isSolidOutline(currentOutlinedItem()) && !animated;
        if (fallback && model.isGui3d()) {
            renderHand3dFallback(geo, pose, packedColor, offset, opaque, mixWanted);
            return;
        }
        RenderType renderType;
        if (fallback) {
            if (model.isGui3d()) {
                // 不可达:gui3d 已在上方 return(防御分支,保持结构完整)
                renderType = worldEmissiveOutlineRenderType(WHITE_TEXTURE);
            } else {
                // 扁平物品:纯色/色相混合形状纹理(烘焙)经 emissive;展示框不透明由
                // shapeTexture alpha 二值化(binaryAlpha)实现,通道不变。
                renderType = worldEmissiveOutlineRenderType();
            }
        } else {
            // 动画色物品(虹灯/资源包 cycle):纯色渲染,不采 BLOCK_SHEET
            // (2026-12-05:与扁平路径 animated 语义对齐,修"虹灯×物品贴图过度渗透")
            // GUI 实体预览(背包小人手持物品等)用 COLOR_WRITE 的 GUI 版 RT:
            // 世界版写深度且坐标是 GUI 像素量级,会写脏 GUI 深度/遮挡本体。
            if (isInGuiRender()) {
                renderType = animated ? handOutlinePureRenderType() : handOutlineRenderType();
            } else {
                renderType = animated ? worldHandOutlinePureRenderType() : worldHandOutlineRenderType();
            }
        }
        VertexConsumer consumer = outlineBuffers.getBuffer(renderType);
        if (model.isGui3d()) {
            // 立体物品(三叉戟/盾牌/方块等):顶点法线平均外扩 —— 每个顶点沿相邻面
            // 法线平均值方向移动固定距离,描边贴合表面、厚度均匀。不依赖几何中心,
            // 细长物品(三叉戟 pole)两端对称延伸,不再"向一端偏移"。
            renderVertexNormalExpand(geo, pose, consumer, packedColor, offset);
        } else {
            // 扁平物品(剑/工具等):8 方向平移 + 形状纹理(不依赖模型 UV)。
            // ⚠️ 旧实现 emitQuad + 模型 UV 采样 BLOCK_SHEET,模组扁平模型 UV 常为 [0,1]
            // 全图 → 采样越界 → 平面正方形(2026-08-16 事故,见 renderFlatOutlineShape)。
            renderFlatOutlineShape(geo, pose, color, thickness, opaque);
        }
        outlineBuffers.endBatch();
    }

    /**
     * 手持/GROUND/FIXED 的 3D 物品在<b>光影 fallback</b> 下的描边(2026-12-13 从
     * {@link #renderHandOutline} 拆出,满足 MethodLength 门禁)。
     * <p>
     * 展示框/石质盒模型恒烘白纯色(alpha 二值化);普通 3D 物品按「混色强度」决定
     * 色相混合烘焙或烘白。几何恒为顶点法线外扩(铁律 3),本方法只选采样纹理。
     *
     * @param geo         模型几何缓存
     * @param pose        已居中的 PoseStack
     * @param packedColor 描边色(不透明 ARGB)
     * @param offset      顶点外扩距离(模型单位)
     * @param opaque      true = 展示框硬切不透明
     * @param mixWanted   true = 色相混合烘焙
     */
    private void renderHand3dFallback(ModelGeometry geo, PoseStack pose, int packedColor, float offset,
                                      boolean opaque, boolean mixWanted) {
        // 石质盒模型(盾牌/三叉戟)与展示框:恒烘白纯色(石质精灵会把色相混成灰)
        if (opaque || geo.allStone || !mixWanted) {
            renderWorld3dShapeMasked(geo, pose, packedColor, offset, opaque);
            outlineBuffers.endBatch();
            return;
        }
        // 混色开:逐 sprite 采样色相混合形状纹理(HSL,亮度恒定),顶点色白
        for (Map.Entry<TextureAtlasSprite, List<BakedQuad>> entry : geo.bySprite.entrySet()) {
            int[] quadIndices = geo.spriteQuadIndices.get(entry.getKey());
            if (quadIndices == null || quadIndices.length == 0) {
                continue;
            }
            ResourceLocation shapeTex = shapeTextureFor(entry.getKey(), packedColor,
                    false, true, opaque, -1);
            if (shapeTex == null) {
                continue;
            }
            VertexConsumer consumer = outlineBuffers.getBuffer(worldEmissiveOutlineRenderType(shapeTex));
            renderVertexNormalExpand(geo, pose, consumer, glowTinted(0xFFFFFFFF), offset, quadIndices);
        }
        outlineBuffers.endBatch();
    }

    /**
     * 光影 fallback 下 3D 物品的"纯白纯色"描边:逐 sprite 形状纹理(烘白 + 顶点色)。
     * <p>
     * 背景(2026-11-08 修复):旧实现整模型绑定 {@link #WHITE_TEXTURE}(1×1 不透明),
     * 形状完全依赖几何外扩。零厚度贴片模型(十字/平面:杜鹃花、树苗等)正反面法线相反,
     * 聚合后为零 → 不外扩 → 描边 quad 与本体同位,本体贴图透明处透出实心矩形
     * ("下部方形")。改为每个 sprite 绑定一张<b>烘白 rgb + 源贴图 alpha</b> 的形状纹理,
     * 颜色经顶点色传入(内置 emissive 输出 {@code 白texel × vertexColor} = 纯描边色,
     * 与烘焙色数学等价);透明区域 alpha=0,不再画出实心块。
     * <p>
     * 几何算法保持顶点法线外扩不变(铁律 3):实心物品贴图 alpha 恒满 → 输出与旧纯白
     * 完全一致;仅消除"贴图透明区被实心描边填满"的伪影。
     * <p>
     * 渲染顺序:每个 sprite 的顶点各写各的批,所有批都<b>先于本体</b>绘制(COLOR_WRITE
     * 不写深度,本体随后覆盖中心),与全量路径语义一致。
     *
     * @param geo         模型几何缓存(需含 bySprite / spriteQuadIndices 分组)
     * @param pose        已居中的 PoseStack
     * @param packedColor 描边色(ABGR,尚未按亮度压暗)
     * @param offset      外扩距离(模型单位)
     * @param opaque      true = 展示框不透明模式(形状纹理 alpha 二值化)
     */
    private void renderWorld3dShapeMasked(ModelGeometry geo, PoseStack pose, int packedColor,
                                          float offset, boolean opaque) {
        // 曝光压暗仅对"实心纯色"有意义;星空效果下顶点色是调色板流动色,
        // 压暗会让星空整体发灰 → 效果激活时跳过(与 CPU 烘焙路径 reduce=false 对齐)
        // 动画色(虹灯 / 资源包 cycle 定义)与星空:顶点色即最终颜色,
        // 压暗会让色环整体发灰(虹灯观感变暗浊,2026-12-13 回归修复)。
        boolean animated = isAnimatedColor(currentOutlinedItem());
        boolean vivid = animated || OutlineEffectConverter.starfieldActive(currentOutlinedItem());
        int tintColor = glowTinted(vivid ? packedColor : darkenByLuma(packedColor, geo.luma));
        int grouped = 0;
        for (Map.Entry<TextureAtlasSprite, List<BakedQuad>> entry : geo.bySprite.entrySet()) {
            int[] quadIndices = geo.spriteQuadIndices.get(entry.getKey());
            if (quadIndices == null || quadIndices.length == 0) {
                continue;
            }
            grouped += quadIndices.length;
            // 烘白:ShapeKey 与描边色无关 → 全部物品共享同一张形状纹理(缓存稳定,不随颜色膨胀)
            // 动画色物品(fallbackCycle/逐物品 cycle/虹灯):星空亮度图帧(光影
            // fallback 下星星由纹理承担,色调由顶点色流动染色,2026-12-06);
            // 普通物品:纯白烘焙(颜色走顶点色)。
            int starFrame = OutlineEffectConverter.starfieldFrameFor(currentOutlinedItem());
            ResourceLocation shapeTex = shapeTextureFor(entry.getKey(), 0xFFFFFFFF,
                    false, false, opaque, starFrame);
            if (shapeTex == null) {
                continue;
            }
            VertexConsumer consumer = outlineBuffers.getBuffer(worldEmissiveOutlineRenderType(shapeTex));
            renderVertexNormalExpand(geo, pose, consumer, tintColor, offset, quadIndices);
        }
        if (grouped < geo.quads.size()) {
            // 无 sprite 的 quad(第三方手写模型,groupBySprite 会跳过):沿用纯白外扩,
            // 不静默丢失描边(右键 sprite 为 null 的模型极罕见,属防御分支)
            int[] rest = new int[geo.quads.size() - grouped];
            int ri = 0;
            for (int qi = 0; qi < geo.quads.size(); qi++) {
                if (geo.quads.get(qi).getSprite() == null) {
                    rest[ri++] = qi;
                }
            }
            if (ri > 0) {
                VertexConsumer consumer = outlineBuffers.getBuffer(worldEmissiveOutlineRenderType(WHITE_TEXTURE));
                renderVertexNormalExpand(geo, pose, consumer, tintColor, offset, rest);
            }
        }
    }

    /**
     * 收集模型全部 quads(与 ItemRenderer.renderModelLists 完全相同的遍历方式)。
     * <p>
     * 兼容性:部分模组手写 BakedModel 的 {@code getQuads} 在个别方向可能返回 null
     * (vanilla 契约是 List 非空,但第三方实现不可靠),这里跳过 null 防止 NPE。
     * <p>
     * ⚠️ 本方法只在 {@link ModelGeometry} 构造时调用一次(结果已缓存,AGENTS.md #4);
     * 不要在渲染热路径里直接调用它 —— 那会让几何在每帧每格重复计算。
     */
    private static List<BakedQuad> collectQuads(BakedModel model) {
        List<BakedQuad> quads = new ArrayList<>();
        RandomSource random = RandomSource.create();
        for (Direction direction : Direction.values()) {
            random.setSeed(42L);
            List<BakedQuad> list = model.getQuads(null, direction, random);
            if (list != null) {
                quads.addAll(list);
            }
        }
        random.setSeed(42L);
        List<BakedQuad> list = model.getQuads(null, null, random);
        if (list != null) {
            quads.addAll(list);
        }
        return quads;
    }

    /**
     * 取(或构建)模型的几何缓存,帧间复用 quads / 法线外扩预处理 / 平均亮度。
     * 弱引用缓存:模型不再被引用(资源重载)时自动回收。
     */
    private ModelGeometry geometryOf(BakedModel model) {
        ModelGeometry geo = this.modelGeometryCache.get(model);
        if (geo == null) {
            geo = new ModelGeometry(model);
            this.modelGeometryCache.put(model, geo);
        }
        return geo;
    }

    /**
     * 顶点法线平均外扩的预处理:第一遍累加每个共享顶点的相邻面法线并归一化,
     * 第二遍把"顶点坐标 / UV / 平均法线方向"打包成 {@link ExpandVertex} 缓存。
     * 原实现每帧重复这两遍并分配 HashMap;现在只在模型首次渲染时算一次。
     * <p>
     * 兼容性:direction 为 null 的 quad 用 safeQuadNormal 叉积兜底;零法线(退化面)
     * 跳过累加——零向量若参与 accumulate 后 normalize 会得 NaN(0/0),污染整件物品描边。
     *
     * @param quads       模型 quads(与 quadNormals 顺序一致)
     * @param quadNormals 每 quad 的面法线(缓存复用)
     * @return 与 quads 一一对应的外扩顶点数组
     */
    private static List<ExpandVertex[]> prepareExpand(List<BakedQuad> quads, List<Vec3i> quadNormals) {
        Map<Position, Vector3f> normals = new HashMap<>();
        for (int qi = 0; qi < quads.size(); qi++) {
            Vec3i n = quadNormals.get(qi);
            if (n.getX() == 0 && n.getY() == 0 && n.getZ() == 0) {
                continue;
            }
            int[] v = quads.get(qi).getVertices();
            for (int i = 0; i + 8 <= v.length; i += 8) {
                Position key = new Position(Float.intBitsToFloat(v[i]),
                        Float.intBitsToFloat(v[i + 1]), Float.intBitsToFloat(v[i + 2]));
                normals.computeIfAbsent(key, k -> new Vector3f()).add(n.getX(), n.getY(), n.getZ());
            }
        }
        for (Vector3f n : normals.values()) {
            if (n.lengthSquared() > 1e-6f) {
                n.normalize();
            }
        }
        List<ExpandVertex[]> out = new ArrayList<>(quads.size());
        for (int qi = 0; qi < quads.size(); qi++) {
            int[] v = quads.get(qi).getVertices();
            ExpandVertex[] verts = new ExpandVertex[v.length / 8];
            int vi = 0;
            for (int i = 0; i + 8 <= v.length; i += 8, vi++) {
                float x = Float.intBitsToFloat(v[i]);
                float y = Float.intBitsToFloat(v[i + 1]);
                float z = Float.intBitsToFloat(v[i + 2]);
                float u = Float.intBitsToFloat(v[i + 4]);
                float vv = Float.intBitsToFloat(v[i + 5]);
                // 防御:顶点未参与第一遍(极端 float 位不一致)→ 零方向,不外扩
                Vector3f dir = normals.get(new Position(x, y, z));
                float dx = dir != null ? dir.x() : 0f;
                float dy = dir != null ? dir.y() : 0f;
                float dz = dir != null ? dir.z() : 0f;
                verts[vi] = new ExpandVertex(x, y, z, u, vv, dx, dy, dz);
            }
            out.add(verts);
        }
        return out;
    }

    /**
     * 按 sprite 分组(扁平物品形状纹理路径用);无 sprite 的 quad 忽略。
     * 同时把每个 quad 在 quads 列表中的索引写入 spriteIndices(用于帧内按索引取法线,
     * 避免每帧 indexOf 搜索)。
     */
    private static Map<TextureAtlasSprite, List<BakedQuad>> groupBySprite(
            List<BakedQuad> quads, Map<TextureAtlasSprite, int[]> spriteIndices) {
        Map<TextureAtlasSprite, List<BakedQuad>> bySprite = new LinkedHashMap<>();
        Map<TextureAtlasSprite, java.util.List<Integer>> indexAcc = new LinkedHashMap<>();
        for (int i = 0; i < quads.size(); i++) {
            TextureAtlasSprite sprite = quads.get(i).getSprite();
            if (sprite == null) {
                continue;
            }
            bySprite.computeIfAbsent(sprite, k -> new ArrayList<>()).add(quads.get(i));
            indexAcc.computeIfAbsent(sprite, k -> new ArrayList<>()).add(i);
        }
        for (Map.Entry<TextureAtlasSprite, java.util.List<Integer>> e : indexAcc.entrySet()) {
            int[] idx = new int[e.getValue().size()];
            for (int i = 0; i < idx.length; i++) {
                idx[i] = e.getValue().get(i);
            }
            spriteIndices.put(e.getKey(), idx);
        }
        return bySprite;
    }

    /**
     * 模型主 sprite 的平均感知亮度(0..1;读取失败返回 -1)。
     * 关闭混色时按物体颜色压暗纯色描边曝光(见 {@link #exposureScale})。
     */
    private static float mainSpriteLuma(List<BakedQuad> quads) {
        for (BakedQuad q : quads) {
            TextureAtlasSprite s = q.getSprite();
            if (s == null) {
                continue;
            }
            NativeImage img = spriteOriginalImage(s);
            if (img != null) {
                float luma;
                try {
                    luma = averageLuma(img);
                } catch (Exception ignored) {
                    // 该贴图无法读取亮度(如格式不支持)→ 试下一个;绝不中断几何缓存构建
                    continue;
                }
                if (luma >= 0f) {
                    return luma;
                }
            }
        }
        return -1f;
    }

    /**
     * 平均感知亮度(Rec.601 加权,按 alpha 加权平均;全透明或无法读取返回 -1)。
     * 大图自动降采样(步长 = 像素数 / 4096),16×16 贴图全量遍历,只算一次并缓存。
     * <p>
     * ⚠️ <b>返回范围必须是 0..1(已 ÷255)</b>:曾因漏除 255 导致
     * {@link #exposureScale} 输出 scale≈113.9,描边色 RGB 乘巨大值后溢出 32 位
     * int → 颜色完全错乱(2026-08-08 事故)。任何人改动本方法,先确认返回值域。
     */
    private static float averageLuma(NativeImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int step = Math.max(1, (w * h) / 4096);
        long sum = 0, count = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                // NativeImage RGBA 内存小端 → getPixelRGBA 返回 ABGR,alpha 在最高字节
                int abgr = img.getPixelRGBA(x, y);
                int a = (abgr >>> 24) & 0xFF;
                if (a == 0) {
                    continue;
                }
                int r = abgr & 0xFF, g = (abgr >> 8) & 0xFF, b = (abgr >> 16) & 0xFF;
                sum += (long) (299 * r + 587 * g + 114 * b) * a;
                count += a;
            }
        }
        if (count == 0) {
            return -1f;
        }
        // Rec.601 加权平均后 ÷255 归一化到 0..1
        return (float) (sum / (double) (count * 1000 * 255));
    }

    /**
     * 取(并缓存)源贴图的平均感知亮度;无法读取时返回 -1(不压暗)。
     * 缓存按 location,资源重载时清空。
     * <p>
     * ⚠️ 返回 -1(而非异常)是设计:任何亮度读取失败只"不压暗",
     * <b>绝不</b>中断或改变形状纹理生成(否则描边退化为矩形,见 AGENTS.md #2)。
     */
    private float lumaOf(ResourceLocation source, NativeImage img) {
        Float cached = this.lumaCache.get(source);
        if (cached != null) {
            return cached;
        }
        float luma;
        try {
            luma = averageLuma(img);
        } catch (Exception ignored) {
            // 亮度读取失败(如贴图格式不支持 getPixelRGBA):不压暗、不中断形状纹理生成
            luma = -1f;
        }
        this.lumaCache.put(source, luma);
        return luma;
    }

    /**
     * 纯色描边的曝光缩放:物体越暗,描边越暗(0.35..1.0)。
     * <p>
     * 模拟"混合算法根据物体颜色降低曝光亮度":混色时 {@code texel × vertexColor}
     * 被暗色物品贴图天然压暗;纯色路径没有这层调制,亮色描边在 emissive 全亮下
     * 会过曝刺眼 → 按物体平均亮度补上。luma=1(纯白)保持原亮度,luma=0(纯黑)
     * 压到 35%(下限保证描边仍可见)。
     *
     * @param luma 物体平均感知亮度(0..1);-1 = 无法读取,不压暗
     */
    // ⚠️ 返回值域硬约束 0.35..1.0:调用方(lumaOf/shapeTexture/darkenByLuma)依赖此范围,
    // 若 luma 不是 0..1(如 averageLuma 漏除 255)本函数会输出 55~113 的非法 scale。
    private static float exposureScale(float luma) {
        if (luma < 0f) {
            return 1.0f;
        }
        return 0.35f + 0.65f * luma;
    }

    /**
     * 按物体平均亮度压暗 ARGB 描边色(仅 RGB,色相不变;配置关闭时原样返回)。
     * <p>
     * ⚠️ 输入 luma 必须是 0..1(见 {@link #averageLuma} 的归一化铁律);scale 溢出
     * 会破坏颜色。改动前先确认调用链的归一化未被破坏(AGENTS.md #2)。
     */
    private static int darkenByLuma(int argb, float luma) {
        if (!OutlinePackMeta.exposureReduce()) {
            return argb;
        }
        float scale = exposureScale(luma);
        int r = (int) (((argb >> 16) & 0xFF) * scale);
        int g = (int) (((argb >> 8) & 0xFF) * scale);
        int b = (int) ((argb & 0xFF) * scale);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * 光影兼容（emissive）世界描边通道的发光强度调制：把描边顶点色 RGB 乘以
     * {@link Config#OUTLINE_GLOW_STRENGTH}（alpha 不变 → 色相、透明度不变）。
     * <p>
     * 仅光影兼容的世界自发光通道生效（{@link #needVanillaShaderFallback()} 且
     * {@link Config#IRIS_EMISSIVE_FALLBACK} 开启，非 GUI）：Iris 把 emissive 通道映射到
     * 光影包的发光程序，光影包按像素亮度叠加泛光/曝光 → 亮色描边在明亮场景过曝，
     * 调低系数即等比压暗发光。GUI（屏幕空间不经光影）与无光影的自定义 shader 路径原样返回。
     * <p>
     * ⚠️ 只调<b>顶点色</b>，不改烘进形状纹理的颜色（ShapeKey 与发光强度无关 →
     * 拖动滑条即时生效、不重烘纹理）。
     *
     * @param argb 描边顶点色（ARGB）
     * @return 调制后的 ARGB；强度 1.0 或非光影 emissive 通道原样返回
     */
    int glowTinted(int argb) {
        float strength = (float) (double) Config.OUTLINE_GLOW_STRENGTH.get();
        if (strength >= 0.999f) {
            return argb; // 默认 1.0：快速路径，不触发光影检测
        }
        if (!Config.IRIS_EMISSIVE_FALLBACK.get() || !needVanillaShaderFallback()) {
            return argb;
        }
        int r = Math.round(((argb >> 16) & 0xFF) * strength);
        int g = Math.round(((argb >> 8) & 0xFF) * strength);
        int b = Math.round((argb & 0xFF) * strength);
        return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
    }

    /**
     * 判断模型是否全部 quad 都使用 {@code minecraft:block/stone} 精灵 ——
     * 即 {@link #shieldModel} / {@link #tridentModel} 自建的近似盒模型。
     * <p>
     * 盒模型 UV 采样 stone(全不透明,只为 alpha 遮罩);若在光影 fallback 下让其
     * 采样 BLOCK_SHEET,会被 Iris 当作方块材质反查(盾/三叉戟"反射四周方块纹理")
     * 且 stone 灰会把描边色染暗 → 必须恒用纯白纹理。
     *
     * @param quads 收集到的模型 quads
     * @return true = 全部 stone,视为盒模型
     */
    private static boolean usesOnlyStoneSprite(List<BakedQuad> quads) {
        if (quads.isEmpty()) {
            return false;
        }
        for (BakedQuad q : quads) {
            TextureAtlasSprite s = q.getSprite();
            if (s == null || !s.contents().name().equals(ResourceLocation.withDefaultNamespace("block/stone"))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 扁平物品(GUI/手持)描边统一入口:8 方向平移 + <b>形状纹理</b>(CPU 读贴图 alpha),
     * <b>不依赖模型 UV 采样 BLOCK_SHEET</b>。
     * <p>
     * ⚠️ <b>为什么必须用形状纹理而不是模型 UV(2026-08-16 事故):</b>扁平描边旧实现用
     * {@link #emitQuad} 直接把<b>模型 UV</b> 交给着色器采样 BLOCK_SHEET。原版扁平物品
     * (剑/工具)烘焙后的 quad UV 是精灵在 atlas 的<b>绝对 UV</b>(模型生成器写入),
     * 采样正确 → 剑形轮廓;但<b>模组扁平模型</b>的 UV 常是 [0,1] 全图(或自定义值),
     * 采样 BLOCK_SHEET 越出精灵区域 → 整块 quad 全不透明 → <b>描边变成平面正方形</b>。
     * 修复:一律改走 {@link #shapeTextureFor} 形状纹理(alpha=贴图 alpha)+
     * {@link #emitQuadShape}(精灵相对 UV 0..1)渲染,形状完全由贴图 alpha 决定,
     * 与模型 UV 无关 → 任意模组扁平物品都遵循轮廓。
     * <ul>
     *   <li>无光影:自定义描边 shader + 形状纹理({@link #guiOutlineRenderType});</li>
     *   <li>光影 fallback(仅世界渲染):内置 emissive + 形状纹理({@link #worldEmissiveOutlineRenderType})。</li>
     * </ul>
     * 颜色恒为<b>纯描边色</b>(形状纹理 RGB 已烘焙) —— 这是摆脱模型 UV 依赖的必然代价
     * (不采样 BLOCK_SHEET,任意模组扁平物品轮廓完整)。
     * <p>
     * <b>不开光影强制纯色(2026-10-02 用户决策,覆盖全部算法)</b>:
     * <ul>
     *   <li>不开光影(自定义 shader):mix 恒 false —— 形状纹理烘<b>纯描边色</b>,
     *       无视混色开关(GUI 与世界一致,色相统一);</li>
     *   <li>开光影(兼容模式):GUI 外混色依据「混色强度」配置(Config#MIX_STRENGTH,
     *       >0 时烘焙 <b>描边色 × 贴图像素色相</b>,贴合物品本体颜色调制;0 时纯色),
     *       GUI 内仍恒纯色(2026-09-06 约定保留)。</li>
     * </ul>
     *
     * @param geo      已收集的模型几何(bySprite / 法线 / quad 索引缓存)
     * @param pose     已居中(translate(-0.5))且已应用 GUI/display 变换的 PoseStack
     * @param color    ARGB 描边色
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     */
    private void renderFlatOutlineShape(ModelGeometry geo, PoseStack pose, int color, float thickness) {
        renderFlatOutlineShape(geo, pose, color, thickness, false);
    }

    /**
     * 扁平描边形状纹理的最近邻超采样倍率(2026-12-19,取消 1 texel 位移下限的配套)。
     * <p>
     * 描边环 = 4 对角平移整张 quad + 形状纹理 alpha 遮罩。亚 texel 平移时 16×16 遮罩
     * 经 GPU 双线性采样会在 1 texel 宽度内渐变 → 描边破碎发白(2026-12-13 旧下限的由来)。
     * 烘焙后的形状纹理最近邻放大 4× 后,alpha 边界过渡从 1 texel 缩到 0.25 texel,
     * 0.25 texel 级别的位移也能清晰成像 → thickness 可自由调细(不再被下限抬高)。
     */
    static final int FLAT_SHAPE_UPSCALE = 4;

    /** 基准贴图边长(原版物品贴图 16px,{@link #THICKNESS_SCALE} 的分母口径)。 */
    private static final float BASE_TEXELS = 16.0f;

    /**
     * 扁平描边的对角平移量(模型单位):{@code thickness × 0.5 / 16}(相对物品宽度语义)。
     * <p>
     * 2026-12-19 取消旧「最小 1 texel」下限:下限让 16×16 贴图上 thickness&lt;2 全部被抬到
     * 1 texel(厚度无法调细)。亚 texel 平移的采样发虚改由形状纹理 4× 最近邻超采样
     * ({@link #FLAT_SHAPE_UPSCALE})解决。
     *
     * @param thickness 描边厚度(相对物品宽度,见 {@code Config#THICKNESS})
     * @return 平移量(模型单位)
     */
    private static float flatOutlineOffset(float thickness) {
        return thickness * THICKNESS_SCALE / BASE_TEXELS;
    }

    /**
     * 最近邻整数倍放大 NativeImage(形状纹理超采样用):只复制像素不做插值 →
     * 遮罩形状逐 texel 不变,仅提高亚 texel 采样分辨率。
     */
    private static NativeImage upsampleNearest(NativeImage src, int factor) {
        int w = src.getWidth();
        int h = src.getHeight();
        NativeImage out = new NativeImage(w * factor, h * factor, false);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int abgr = src.getPixelRGBA(x, y);
                for (int dy = 0; dy < factor; dy++) {
                    int oy = y * factor + dy;
                    for (int dx = 0; dx < factor; dx++) {
                        out.setPixelRGBA(x * factor + dx, oy, abgr);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 扁平物品描边(2026-12-13 定稿:「纹理投影只影响颜色,不影响外形」)。
     * <p>
     * <b>外形</b>:与 v0.3.0 基线一致 —— 4 个对角方向<b>平移整张 quad</b> 叠加,形状完全
     * 由本体贴图 alpha 决定;不放大几何、不做 texel 膨胀、不做 padding 重映射 →
     * 纹理投影<b>无法</b>改变轮廓外形。
     * <p>
     * <b>颜色</b>:混色开启时由 {@link #shapeTextureFor} 的 mix 烘焙产出 —— alpha 取本体
     * 贴图(外形不变),RGB 取<b>最近轮廓像素</b>与描边色的色相混合(与 alpha 共用同一次
     * BFS,逐 texel → 方块状;强度由内到外衰减) → 投影从轮廓开始,而不是从物品中心。
     * <p>
     * 两件事彻底解耦:alpha 走原贴图 = 外形;rgb 走边缘色场 = 投影。
     *
     * @param opaque true = 展示框不透明模式(alpha 二值化)
     */
    private void renderFlatOutlineShape(ModelGeometry geo, PoseStack pose, int color, float thickness, boolean opaque) {
        boolean fallback = needVanillaShaderFallback();
        // 动画色物品(虹灯/资源包 cycle):烘白 + 顶点色逐帧染色(颜色入缓存键会爆纹理)
        boolean animated = isAnimatedColorWithPreview(currentOutlinedItem());
        // 色相混合仅在光影 fallback 且混色强度>0 时生效(不开光影恒纯色);强制纯色/动画色不参与
        boolean mix = fallback && !isInGuiRender() && mixStrengthQuantized() > 0
                && !ColorResolver.isSolidOutline(currentOutlinedItem()) && !animated;
        // 形状纹理烘了描边色(纯色)或边缘色场(混色) → 自定义 shader 必须混入 texel.rgb
        setOutlineBlend(1.0f);
        // 光影 fallback：顶点色再乘发光强度（纹理烘色不变，滑条即时生效）
        int vertexColor = glowTinted(animated ? color : 0xFFFFFFFF);
        int starFrame = animated ? -1 : OutlineEffectConverter.starfieldFrameFor(currentOutlinedItem());
        Vector3f tmp = new Vector3f();
        for (Map.Entry<TextureAtlasSprite, List<BakedQuad>> entry : geo.bySprite.entrySet()) {
            TextureAtlasSprite sprite = entry.getKey();
            List<BakedQuad> spriteQuads = entry.getValue();
            int[] quadIndices = geo.spriteQuadIndices.get(sprite);
            if (quadIndices == null || quadIndices.length == 0) {
                continue;
            }
            // 位移线性随 thickness(2026-12-19 取消 1 texel 下限;亚 texel 采样由
            // 形状纹理 4× 超采样解决,见 FLAT_SHAPE_UPSCALE)
            float t = flatOutlineOffset(thickness);
            // 唯一形状来源:混色/纯色/动画共用同一套烘焙(alpha 逐位一致 → 外形严格一致)。
            // 混色只改 RGB(色相取最近轮廓像素),动画走烘白 + 顶点色。
            ResourceLocation tex = shapeTextureFor(sprite, animated ? 0xFFFFFFFF : color,
                    false, mix, opaque, starFrame);
            if (tex == null) {
                // 读图失败:宁可该 sprite 无描边,也不画实心白矩形(铁律 6.9)
                continue;
            }
            RenderType rt = fallback ? worldEmissiveOutlineRenderType(tex)
                    : (isInGuiRender() ? guiOutlineRenderType(tex) : worldFlatOutlineRenderType(tex));
            VertexConsumer consumer = outlineBuffers.getBuffer(rt);
            for (float[] off : DIAG_OFFSETS) {
                pose.pushPose();
                try {
                    pose.translate(off[0] * t, off[1] * t, 0.0f);
                    Matrix4f m = pose.last().pose();
                    for (int i = 0; i < spriteQuads.size(); i++) {
                        emitQuadShape(sprite, spriteQuads.get(i), geo.expandNormals.get(quadIndices[i]),
                                m, consumer, tmp, vertexColor);
                    }
                } finally {
                    pose.popPose();
                }
            }
        }
    }

    /**
     * GUI/手持扁平描边的"形状纹理" RenderType:自定义描边 shader + 指定形状纹理。
     * 无光影时用(有光影时走内置 emissive 的 {@link #worldEmissiveOutlineRenderType})。
     */
    private RenderType guiOutlineRenderType(ResourceLocation tex) {
        RenderType type = this.guiShapeRenderTypes.get(tex);
        if (type == null) {
            type = RenderType.create("enchanted_outlines_gui_shape",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(tex, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            this.guiShapeRenderTypes.put(tex, type);
        }
        return type;
    }

    /**
     * 世界版扁平描边"形状纹理" RenderType(自定义 shader,2026-12-19 写深度修复):
     * 与 {@link #guiOutlineRenderType} 同着色器/纹理/半透明,但写深度且顶点经
     * {@link DepthPushConsumer} 沿相机视线后推 → 本体后画仍盖住中心,展示框背板/
     * 半透明水面/光影天空合成不再盖住描边。旧包 fsh 缺 OutlineDepthWrite 时退回 COLOR_WRITE。
     */
    private RenderType worldFlatOutlineRenderType(ResourceLocation tex) {
        RenderType type = this.worldShapeRenderTypes.get(tex);
        if (type == null) {
            boolean depth = this.outlineDepthWriteUniform != null;
            type = RenderType.create("enchanted_outlines_world_shape",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(tex, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(depth ? RenderStateShard.COLOR_DEPTH_WRITE
                                    : RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            if (depth) {
                this.worldDepthWriteTypes.add(type);
            }
            this.worldShapeRenderTypes.put(tex, type);
        }
        return type;
    }

    /**
     * 生成(或取缓存)"描边色形状纹理":与源贴图同尺寸,RGBA 中 RGB=描边色、
     * A=源贴图 alpha。注册到 TextureManager,之后 RenderType 可直接按 location 采样。
     * <p>
     * <b>统一入口</b>:扁平物品(atlas sprite)与盔甲/鞘翅/投掷物(独立纹理)共用
     * 同一套生成逻辑 —— 无论混色开关如何,描边形状始终贴合源贴图的 alpha 遮罩,
     * 只是"颜色来源"不同(混色开 = 纹理 RGB × 描边色;混色关 = 纯描边色)。
     * <p>
     * 缓存键 = (源贴图 location, 描边色);资源重载时 TextureManager 销毁纹理,缓存由
     * {@link #setOutlineShader} 清空,按需重建。
     *
     * @param source 源贴图 location(仅作缓存键与纹理命名)
     * @param src    源贴图像素(读取方负责获取与关闭)
     * @param color  ARGB 描边色
     * @param reduce true = 按源贴图亮度压暗纯色描边(仅 {@link Config.OUTLINE_EXPOSURE_REDUCE});
     *               false = 恒为纯描边色(与方块/3D 几何路径一致,不再压暗)
     * @param mix    true = 烘焙 <b>描边色 × 贴图像素色</b>(GUI 外混物体贴图色,见
     *               {@link #renderFlatOutlineShape});false = 烘焙纯描边色(GUI 内)
     * @param frame  帧格索引(帧感知形状,2026-10-25):atlas 序列纹理按当前帧烘焙,
     *               缓存键与注册名含帧号;非序列/独立纹理路径传 0
     * @return 已注册的纹理 location
     */
    /**
     * 计算距离场(mix 烘焙用):每像素到最近"物品不透明像素"(alpha>0)的 BFS 距离
     * (4 邻接,单位=像素)。
     * <p>
     * 输出数组尺寸 w×h,索引 {@code y*w+x};**物品自身像素**(alpha>0)距离 0,
     * 描边是向外扩的,但形状纹理只覆盖"描边着色器画出的外扩区域"——纹理空间里,
     * 离物品越远的透明像素 = 描边越靠外的部分(因为 8/4 方向平移是整体平移,
     * 描边像素的纹理坐标不变,平移的是整张 quad)。因此距离场直接在**源贴图空间**
     * 计算即可:描边像素与本体像素共享 UV,离本体不透明区越远的 UV 采样点 = 描边
     * 越外侧的可见部分 → 距离场即"由内到外"的度量。
     *
     * @param src 源贴图(已有 alpha)
     * @param w,h 贴图尺寸
     * @return 距离数组(像素单位);全透明贴图返回全 MAX(全纯色,防御)
     */
    private static float[] computeDistanceField(NativeImage src, int w, int h) {
        return computeEdgeField(src, w, h, null)[0];
    }

    /**
     * 距离场 + 最近轮廓像素索引(2026-12-13)。
     * <p>
     * 一次 BFS 同时产出两样东西,保证<b>色相投影</b>与<b>alpha 渐隐</b>共用同一份距离与源像素
     * —— 外形与颜色彻底解耦,不会因为两份独立 BFS 实现而产生形状差异(实机:钻石长矛
     * 手持与世界环境描边不一致的根因)。
     *
     * @param src     源贴图
     * @param w       宽
     * @param h       高
     * @param nearest 输出参数:最近轮廓像素索引数组(长度 w*h;null = 不需要)
     * @return [0] = 距离场(float[w*h]);[1] 未使用
     */
    private static float[][] computeEdgeField(NativeImage src, int w, int h, int[] nearest) {
        float[] dist = new float[w * h];
        int[] srcIndex = new int[w * h];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                int a = (src.getPixelRGBA(x, y) >>> 24) & 0xFF;
                if (a > 0) {
                    dist[idx] = 0f;
                    srcIndex[idx] = idx;
                    queue.add(idx);
                } else {
                    dist[idx] = Float.MAX_VALUE;
                    srcIndex[idx] = -1;
                }
            }
        }
        spreadEdgeField(w, h, dist, srcIndex, queue);
        if (nearest != null) {
            System.arraycopy(srcIndex, 0, nearest, 0, srcIndex.length);
        }
        return new float[][] {dist};
    }

    /**
     * alpha 渐隐专用的「轮廓边缘向内」距离场（4 邻接 BFS，曼哈顿语义）：
     * 以<b>形状轮廓边缘像素</b>（不透明且 4 邻接透明，或位于贴图边界）为种子 dist=0，
     * 仅在不透明像素内向物品内部递增；透明像素不参与扩散。
     * <p>
     * 与 {@link #computeEdgeField} 分开：后者仍供混色（色相衰减/最近轮廓像素），
     * 保持已验证的光影混色/精细度口径不变；本方法仅供 alpha 渐隐（2027-01-01 回补）。
     *
     * @param src 源贴图
     * @param w   宽
     * @param h   高
     * @return 距离数组（轮廓边缘=0，向内每像素 +1；全透明贴图无种子，值无意义）
     */
    private static float[] computeInteriorEdgeField(NativeImage src, int w, int h) {
        float[] dist = new float[w * h];
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                dist[idx] = Float.MAX_VALUE;
                if (alphaAt(src, x, y) > 0 && isShapeBoundary(src, x, y, w, h)) {
                    dist[idx] = 0f;
                    queue.add(idx);
                }
            }
        }
        while (!queue.isEmpty()) {
            int idx = queue.poll();
            int cx = idx % w;
            int cy = idx / w;
            float next = dist[idx] + 1f;
            if (cx > 0 && alphaAt(src, cx - 1, cy) > 0 && dist[idx - 1] > next) {
                dist[idx - 1] = next;
                queue.add(idx - 1);
            }
            if (cx < w - 1 && alphaAt(src, cx + 1, cy) > 0 && dist[idx + 1] > next) {
                dist[idx + 1] = next;
                queue.add(idx + 1);
            }
            if (cy > 0 && alphaAt(src, cx, cy - 1) > 0 && dist[idx - w] > next) {
                dist[idx - w] = next;
                queue.add(idx - w);
            }
            if (cy < h - 1 && alphaAt(src, cx, cy + 1) > 0 && dist[idx + w] > next) {
                dist[idx + w] = next;
                queue.add(idx + w);
            }
        }
        return dist;
    }

    /**
     * 是否为形状轮廓边缘像素：4 邻接存在透明像素，或位于贴图边界（贴图外视为透明）。
     *
     * @param src 源贴图
     * @param x   像素 x
     * @param y   像素 y
     * @param w   宽
     * @param h   高
     * @return true = 轮廓边缘像素
     */
    private static boolean isShapeBoundary(NativeImage src, int x, int y, int w, int h) {
        if (x == 0 || y == 0 || x == w - 1 || y == h - 1) {
            return true;
        }
        return alphaAt(src, x - 1, y) == 0 || alphaAt(src, x + 1, y) == 0
                || alphaAt(src, x, y - 1) == 0 || alphaAt(src, x, y + 1) == 0;
    }

    /**
     * 读取像素 alpha（0..255）。
     *
     * @param src 源贴图
     * @param x   像素 x
     * @param y   像素 y
     * @return alpha 0..255
     */
    private static int alphaAt(NativeImage src, int x, int y) {
        return (src.getPixelRGBA(x, y) >>> 24) & 0xFF;
    }

    /**
     * 距离场 BFS 扩散(4 邻接,曼哈顿语义;同时传播最近轮廓像素索引)。
     *
     * @param w       宽
     * @param h       高
     * @param dist    距离数组(就地更新)
     * @param nearest 最近轮廓像素索引(就地更新)
     * @param queue   BFS 队列(已播种)
     */
    private static void spreadEdgeField(int w, int h, float[] dist, int[] nearest,
                                        java.util.ArrayDeque<Integer> queue) {
        while (!queue.isEmpty()) {
            int idx = queue.poll();
            int cx = idx % w;
            int cy = idx / w;
            float base = dist[idx];
            if (cx > 0) {
                edgeStep(dist, nearest, queue, cy * w + cx - 1, base + 1f, nearest[idx]);
            }
            if (cx < w - 1) {
                edgeStep(dist, nearest, queue, cy * w + cx + 1, base + 1f, nearest[idx]);
            }
            if (cy > 0) {
                edgeStep(dist, nearest, queue, (cy - 1) * w + cx, base + 1f, nearest[idx]);
            }
            if (cy < h - 1) {
                edgeStep(dist, nearest, queue, (cy + 1) * w + cx, base + 1f, nearest[idx]);
            }
        }
    }

    /**
     * 单步距离场松弛:更短则更新距离并继承"最近轮廓像素"。
     *
     * @param dist      距离数组
     * @param nearest   最近轮廓像素索引
     * @param queue     BFS 队列
     * @param to        目标索引
     * @param candidate 候选距离
     * @param srcIdx    来源的最近轮廓像素索引
     */
    private static void edgeStep(float[] dist, int[] nearest, java.util.ArrayDeque<Integer> queue,
                                 int to, float candidate, int srcIdx) {
        if (dist[to] <= candidate) {
            return;
        }
        dist[to] = candidate;
        nearest[to] = srcIdx;
        queue.add(to);
    }

    private ResourceLocation shapeTexture(ResourceLocation source, NativeImage src, int color, boolean reduce, boolean mix, int frame, boolean binaryAlpha, int starfieldFrame, int upscale) {
        int rgb = color & 0xFFFFFF;
        // 烘白路径(顶点色乘色,如虹灯/cycle/星空亮度图)绝不压暗:白 × 压暗系数 = 灰,
        // 顶点色再乘一次 → 颜色被二次衰减(2026-12-13 回归修复)。
        // 注意:本归一化必须与 shapeTextureForLocation 的外层键同一口径,否则外层缓存永命中不了。
        reduce = reduce && rgb != 0xFFFFFF;
        // 量化读取(2026-12-06 滑条化):mixQ=0 时等价纯色路径(与 mix=false 同缓存语义);
        // opacityQ=0 = 实心(非半透明包,贴图原 alpha)或硬切(alpha 先二值化,不消费不透明度),
        // 两者靠 ShapeKey 的 binaryAlpha 维区分。
        int mixQ = mix ? mixStrengthQuantized() : 0;
        int opacityQ = binaryAlpha ? 0 : opacityQuantized();
        ShapeKey key = new ShapeKey(source, rgb, reduce, mixQ, frame, binaryAlpha, opacityQ, starfieldFrame, upscale);
        ResourceLocation loc = this.shapeTextures.get(key);
        if (loc != null) {
            return loc;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        // 距离场：
        // ① 混色（色相衰减/最近轮廓像素）：沿用 computeEdgeField（a>0 播种，已验证的光影混色口径）；
        // ② alpha 渐隐：独立的「轮廓边缘向内」距离场（computeInteriorEdgeField）——
        //    旧实现两者共用 a>0 播种场 → 不透明像素 dist 恒 0，渐隐退化成统一乘系数；
        //    拆开后不改变混色/精细度观感。
        float mixRange = Math.max(1.5f, Math.max(w, h) / 8f);
        int[] nearestEdge = mix ? new int[w * h] : null;
        float[] distanceField = mix ? computeEdgeField(src, w, h, nearestEdge)[0] : null;
        float[] fadeField = !binaryAlpha && opacityQ > 0 ? computeInteriorEdgeField(src, w, h) : null;
        // 关闭混色时描边为纯色，emissive 全亮下亮色会过曝刺眼 → 按源贴图平均感知亮度
        // 压暗（色相不变）；亮度按 source 缓存，同一贴图不同描边色不重复遍历。
        float scale = reduce ? exposureScale(lumaOf(source, src)) : 1.0f;
        ShapeTexSpec spec = new ShapeTexSpec(rgb, scale, mixQ / 10f, opacityQ / 10f, mixRange,
                binaryAlpha, starfieldFrame, distanceField, fadeField, nearestEdge);
        NativeImage img;
        try {
            img = bakeShapeTexture(src, spec);
        } catch (Exception e) {
            // 源贴图格式不支持像素读取(如 RGB 无 alpha)→ 无形状信息,回退纯色矩形。
            // 2026-11-08:补节流诊断 —— 此回退此前完全静默,"方形轮廓"报障无从定位。
            logShapeFallback(source, "shape-bake-exception:" + e.getClass().getSimpleName());
            return null;
        }
        if (upscale > 1) {
            NativeImage big = upsampleNearest(img, upscale);
            img.close();
            img = big;
        }
        loc = ResourceLocation.fromNamespaceAndPath("enchanted_outlines",
                "shape/" + source.getNamespace() + "/"
                        + source.getPath().replace('/', '_') + "_"
                        + Integer.toHexString(rgb) + (mixQ > 0 ? "_s" + mixQ : "") + "_f" + frame
                        + (binaryAlpha ? "_bin" : "") + "_o" + opacityQ
                        + (upscale > 1 ? "_u" + upscale : ""));
        Minecraft.getInstance().getTextureManager().register(loc, new DynamicTexture(img));
        this.shapeTextures.put(key, loc);
        enforceShapeTextureLimit();
        return loc;
    }

    /**
     * 形状纹理烘焙规格(2026-12-13 从 {@link #shapeTexture} 拆出,满足 MethodLength 门禁)。
     *
     * @param rgb            描边色 RGB(烘白路径为 0xFFFFFF)
     * @param colorScale     纯色描边的曝光系数(1 = 不压暗)
     * @param mixScale       色相混合强度(0 = 纯色)
     * @param opacityInner   「描边不透明度」外沿系数(0.1..1;0 = 实心,不渐隐)
     * @param mixRange       距离场影响半径(像素;混合衰减与渐隐共用)
     * @param binaryAlpha    true = alpha 二值化(展示框硬切)
     * @param starfieldFrame 星空亮度图帧号(-1 = 非星空)
     * @param distanceField  混色距离场（computeEdgeField；null = 不混色）
     * @param fadeField      alpha 渐隐距离场（computeInteriorEdgeField；null = 硬切或实心路径）
     * @param nearestEdge    最近轮廓像素索引（null = 不做色相投影）
     */
    private record ShapeTexSpec(int rgb, float colorScale, float mixScale, float opacityInner,
                                float mixRange, boolean binaryAlpha, int starfieldFrame,
                                float[] distanceField, float[] fadeField, int[] nearestEdge) {
    }

    /**
     * 形状纹理逐像素烘焙(星空亮度图 / 色相混合 + 渐隐 / 纯描边色三条规则)。
     *
     * @param src  源贴图像素
     * @param spec 烘焙规格
     * @return 新图(与源同尺寸)
     */
    private static NativeImage bakeShapeTexture(NativeImage src, ShapeTexSpec spec) {
        int w = src.getWidth();
        int h = src.getHeight();
        NativeImage img = new NativeImage(w, h, false);
        float opacityOuter = spec.opacityInner() * 0.4f;
        float[] distanceField = spec.distanceField();
        float[] fadeField = spec.fadeField();
        int rgb = spec.rgb();
        int baseR = (rgb >> 16) & 0xFF;
        int baseG = (rgb >> 8) & 0xFF;
        int baseB = rgb & 0xFF;
        int r = (int) (baseR * spec.colorScale());
        int g = (int) (baseG * spec.colorScale());
        int b = (int) (baseB * spec.colorScale());
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                // ⚠️ NativeImage RGBA 内存小端:getPixelRGBA 返回 ABGR 打包,
                // alpha 在最高字节,R/G/B 依次在低 3 字节;setPixelRGBA 写入
                // (alpha<<24)|(b<<16)|(g<<8)|r。通道顺序写错会弄乱形状/颜色。
                int abgr = src.getPixelRGBA(x, y);
                int a = (abgr >>> 24) & 0xFF;
                float dist = distanceField != null ? distanceField[y * w + x] : 0f;
                float fadeDist = fadeField != null ? fadeField[y * w + x] : 0f;
                // alpha 二值化(2026-11-01,展示框不透明 v2):光影 fallback 的内置 emissive
                // 不认 OutlineCutout,边缘渐变像素在 translucent 混合下半透明;cutout 变体
                // 在 Iris 下不可见 → a>0 顶满,视觉等效硬切(与 fsh 的 a>0.05 切法一致)。
                if (spec.binaryAlpha()) {
                    a = a >= BINARY_ALPHA_MIN ? 0xFF : 0;
                } else if (a > 0 && fadeField != null && spec.opacityInner() > 0f) {
                    // 整体半透明 + 外缘渐隐（2026-12-05 用户决策）：轮廓边缘 = 滑条%,
                    // 向物品内部渐隐到 滑条%×0.4（fadeField：轮廓边缘=0，向内递增）。
                    float fade = Math.min(1f, fadeDist / spec.mixRange());
                    float k = spec.opacityInner() + (opacityOuter - spec.opacityInner()) * fade;
                    a = Math.round(a * k);
                }
                if (spec.starfieldFrame() >= 0) {
                    OutlineEffect effect = OutlinePackMeta.effect();
                    float density = effect != null ? effect.starDensity() : OutlineEffect.DEFAULT_DENSITY;
                    float size = effect != null ? effect.starSize() : OutlineEffect.DEFAULT_STAR_SIZE;
                    float lum = Starfield.brightness((x + 0.5f) / w, (y + 0.5f) / h,
                            spec.starfieldFrame(), density, size);
                    int lum8 = Math.round(lum * 255f);
                    img.setPixelRGBA(x, y, (a << 24) | (lum8 << 16) | (lum8 << 8) | lum8);
                } else if (spec.mixScale() > 0f) {
                    int rgbOut = mixEdgeHue(src, spec, abgr, dist, y * w + x, baseR, baseG, baseB);
                    // ⚠️ setPixelRGBA 收 ABGR 打包:(a<<24)|(b<<16)|(g<<8)|r。
                    // rgbOut 是 0xRRGGBB,故 B 取低字节放 16 位、R 取高字节放 0 位 —— 写反
                    // 会让红蓝互换(钻石长矛青色描边会变橙)。
                    img.setPixelRGBA(x, y, (a << 24) | ((rgbOut & 0xFF) << 16)
                            | (((rgbOut >> 8) & 0xFF) << 8) | ((rgbOut >> 16) & 0xFF));
                } else {
                    img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
        }
        return img;
    }


    /**
     * 硬切不透明(展示框 FIXED)的最低 alpha 门槛(2026-12-13)。
     * <p>
     * 为什么不是 {@code a > 0}:物品贴图常带 <b>alpha=1~8 的抗锯齿残留像素</b>,硬切把这些
     * 肉眼不可见的噪声顶成实心 255 → 描边外侧出现<b>多余的白色小块</b>(实机反馈:
     * 钻石长矛 / 金剑 / 三叉戟)。取 32 只剔除噪声,合法半透明边缘(≥12.5%)仍保留。
     * <p>
     * ⚠️ 不要取 128 这类高阈值:那会把合法半透明边缘一起裁掉,让展示框描边比手持细。
     */
    private static final int BINARY_ALPHA_MIN = 32;

    /**
     * 单像素色相投影(混色烘焙用):色相取<b>最近轮廓像素</b>,亮度/饱和度取描边色,
     * 强度按距离由内到外衰减到 0。
     * <p>
     * 与 alpha 渐隐共用同一次 BFS 的距离与最近源索引 → 外形与颜色严格解耦
     * (2026-12-13 实机:两份独立实现导致钻石长矛手持与世界环境描边不一致)。
     *
     * @param src    源贴图
     * @param spec   烘焙规格(含 nearestEdge / mixRange)
     * @param abgr   当前像素(自身已在轮廓上时作为色相源)
     * @param dist   该像素到最近轮廓的距离
     * @param idx    该像素索引
     * @param baseR  描边色 R
     * @param baseG  描边色 G
     * @param baseB  描边色 B
     * @return 0xRRGGBB
     */
    private static int mixEdgeHue(NativeImage src, ShapeTexSpec spec, int abgr, float dist, int idx,
                                  int baseR, int baseG, int baseB) {
        int w = src.getWidth();
        float strength = spec.mixScale() * (1f - Math.min(1f, dist / spec.mixRange()));
        int huePix = abgr;
        if (spec.nearestEdge() != null) {
            int ni = spec.nearestEdge()[idx];
            if (ni >= 0) {
                huePix = src.getPixelRGBA(ni % w, ni / w);
            }
        }
        int[] mixed = mixHue(baseR, baseG, baseB, huePix & 0xFF, (huePix >> 8) & 0xFF,
                (huePix >> 16) & 0xFF, strength);
        return (mixed[0] << 16) | (mixed[1] << 8) | mixed[2];
    }

    /** 色相混合强度上限(2026-12-05 用户决策:"不需要内部100%",内缘封顶 70%)。 */
    private static final float HUE_MIX_STRENGTH_MAX = 0.70f;

    /**
     * 「混色强度」配置的量化读取(0..10,10% 一档):供 ShapeKey 与烘焙共用。
     * 0 = 纯描边色(等价旧混色开关的 false,替代已废弃的包元数据字段)。
     */
    private static int mixStrengthQuantized() {
        float pct = Config.MIX_STRENGTH.get().floatValue();
        return Math.round(Math.max(0f, Math.min(100f, pct)) / 10f);
    }

    /**
     * 当前描边是否使用半透明渐隐风格(内置轮廓包「半透明轮廓」)。
     * 预览窗口内以 PREVIEW_TRANSLUCENT 覆盖(预览未选中的半透明包也能看到真实观感)。
     *
     * @return true = 描边走半透明渐隐烘焙
     */
    private static boolean translucentStyleActive() {
        Boolean preview = PREVIEW_TRANSLUCENT.get();
        return preview != null ? preview : Config.translucentModeActive();
    }

    /**
     * 「描边不透明度」的量化读取(0..10,10% 一档):仅当半透明渐隐风格生效
     * (内置轮廓包「半透明轮廓」)时返回 1..10(数值 = 剪影外沿不透明度,向物品内侧
     * 渐隐到 值 × 0.4;默认 50 → 外沿 0.5/内侧 0.2,与 1.0.1 渐隐常量逐值等价);
     * 0 = 实心风格(不乘系数不渐隐,alpha = 贴图原值,同 0.3.0 观感)。
     * 硬切路径(binaryAlpha)不消费本值(alpha 在烘培中先于渐隐短路)。
     */
    private static int opacityQuantized() {
        if (!translucentStyleActive()) {
            return 0;
        }
        float pct = Config.OUTLINE_OPACITY.get().floatValue();
        return Math.round(Math.max(10f, Math.min(100f, pct)) / 10f);
    }

    /**
     * 色相混合(烘焙用,纯函数):描边色的 HSL 明度/饱和度 + 物品像素的色相,
     * 强度由 distance-field 衰减系数({@code strength} 0..1)控制。
     * <p>
     * 混色算法:描边色与物品像素色都转 HSL,色相在 HSL 色环上按 strength 插值
     * (走最短弧),S/L 恒取描边色 → 亮度/透明度与纯色路径完全一致。
     * <p>
     * 灰色像素保护:物品像素饱和度过低(&lt;0.15)时色相无意义 → 返回纯描边色。
     *
     * @param br,bg,bb 描边色 RGB(0..255)
     * @param pr,pg,pb 物品像素 RGB(0..255)
     * @param strength 色相混合强度 0..1(0=纯描边色,1=完全物品色相;
     *                 调用方按距离场衰减传入,内部再封顶 {@link #HUE_MIX_STRENGTH_MAX})
     * @return 混合后 {R,G,B}(0..255)
     */
    private static int[] mixHue(int br, int bg, int bb, int pr, int pg, int pb, float strength) {
        float[] outlineHsl = rgbToHsl(br, bg, bb);
        float[] pixelHsl = rgbToHsl(pr, pg, pb);
        // 灰色像素(低饱和)不掺入:保持描边色相,避免无意义色相噪声
        if (pixelHsl[1] < 0.15f || strength <= 0f) {
            return new int[] {br, bg, bb};
        }
        float k = Math.min(strength, HUE_MIX_STRENGTH_MAX);
        // 色相沿 HSL 色环最短弧插值
        float dh = pixelHsl[0] - outlineHsl[0];
        if (dh > 0.5f) {
            dh -= 1f;
        } else if (dh < -0.5f) {
            dh += 1f;
        }
        float h = (outlineHsl[0] + dh * k + 1f) % 1f;
        return hslToRgb(h, outlineHsl[1], outlineHsl[2]);
    }

    /** RGB(0..255) → HSL(H:0..1, S:0..1, L:0..1)。 */
    private static float[] rgbToHsl(int r, int g, int b) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float l = (max + min) / 2f;
        if (max == min) {
            return new float[] {0f, 0f, l};
        }
        float d = max - min;
        float s = l > 0.5f ? d / (2f - max - min) : d / (max + min);
        float h;
        if (max == rf) {
            h = (gf - bf) / d + (gf < bf ? 6f : 0f);
        } else if (max == gf) {
            h = (bf - rf) / d + 2f;
        } else {
            h = (rf - gf) / d + 4f;
        }
        h /= 6f;
        return new float[] {h, s, l};
    }

    /** HSL(H:0..1, S:0..1, L:0..1) → RGB(0..255)。 */
    private static int[] hslToRgb(float h, float s, float l) {
        if (s == 0f) {
            int v = Math.round(l * 255f);
            return new int[] {v, v, v};
        }
        float q = l < 0.5f ? l * (1f + s) : l + s - l * s;
        float p = 2f * l - q;
        return new int[] {
                Math.round(hueToRgb(p, q, h + 1f / 3f) * 255f),
                Math.round(hueToRgb(p, q, h) * 255f),
                Math.round(hueToRgb(p, q, h - 1f / 3f) * 255f)
        };
    }

    /** HSL→RGB 单通道辅助。 */
    private static float hueToRgb(float p, float q, float t) {
        float tt = t;
        if (tt < 0f) {
            tt += 1f;
        }
        if (tt > 1f) {
            tt -= 1f;
        }
        if (tt < 1f / 6f) {
            return p + (q - p) * 6f * tt;
        }
        if (tt < 1f / 2f) {
            return q;
        }
        if (tt < 2f / 3f) {
            return p + (q - p) * (2f / 3f - tt) * 6f;
        }
        return p;
    }

    /**
     * 形状纹理 LRU 容量维持(2026-11-01,「形状纹理缓存上限」配置)。
     * <p>
     * shapeTextures 的键 = (源贴图, 描边色, 混色, 动画帧),多颜色/多动画物品场景下
     * 组合数无界。缓存为 accessOrder LinkedHashMap,超限时驱逐最久未使用的条目并经
     * TextureManager.release 注销动态纹理(不注销会泄漏显存)。仅在渲染线程 put 后
     * 调用(单线程访问,无并发问题)。
     */
    private void enforceShapeTextureLimit() {
        int limit = Config.SHAPE_TEXTURE_CACHE_LIMIT.get();
        while (this.shapeTextures.size() > limit) {
            Iterator<Map.Entry<ShapeKey, ResourceLocation>> it = this.shapeTextures.entrySet().iterator();
            if (!it.hasNext()) {
                return;
            }
            Map.Entry<ShapeKey, ResourceLocation> eldest = it.next();
            it.remove();
            Minecraft.getInstance().getTextureManager().release(eldest.getValue());
        }
    }

    /**
     * 扁平物品版形状纹理:从 atlas 精灵取原图像素后走统一入口 {@link #shapeTexture}。
     * <p>
     * <b>帧感知(2026-10-25)</b>:序列纹理按 {@link #spriteFrameTracker} 记录的当前
     * 帧格索引烘焙形状,描边随本体动画换帧;缓存键含帧号,帧切换时重烘(每精灵帧数
     * 有界)。未 tick 过/单帧纹理 = 帧 0,与旧行为一致。
     *
     * @param sprite  物品贴图(atlas 精灵)
     * @param color   ARGB 描边色
     * @param reduce  true = 按源贴图亮度压暗纯色描边(见 {@link #shapeTexture})
     * @param mix     true = 烘焙"描边色 × 贴图像素色"(GUI 外混物体贴图色)
     * @return 已注册的纹理 location;拿不到像素时回退纯白矩形
     */
    private ResourceLocation shapeTextureFor(TextureAtlasSprite sprite, int color, boolean reduce, boolean mix,
                                             boolean binaryAlpha, int starfieldFrame) {
        NativeImage src = spriteOriginalImage(sprite);
        if (src == null) {
            // spriteOriginalImage 反射 originalImage 失败 → 回退 WHITE_TEXTURE(1×1 不透明)
            // → 8 方向平移画出整块矩形。本体直接渲染贴图(不依赖 originalImage)所以正常。
            // 2026-11-08:补节流诊断 —— 此回退此前完全静默,"方形轮廓"报障无从定位。
            logShapeFallback(sprite.contents().name(), "sprite-original-image-null");
            return null;
        }
        int frame = this.spriteFrameTracker.getOrDefault(sprite.contents(), 0);
        return shapeTexture(sprite.contents().name(),
                cropToFrame(src, sprite.contents().width(), sprite.contents().height(), frame),
                color, reduce, mix, frame, binaryAlpha, starfieldFrame, FLAT_SHAPE_UPSCALE);
    }

    /**
     * mcmeta 感知的独立纹理读取(BUG1 修复,2026-09-25)。
     * <p>
     * <b>事故</b>:带 {@code .png.mcmeta} 动画声明的"序列图"贴图(一张图纵向平铺全部帧,
     * 如 Hazen 火山拳 64×320 = 5 帧,geo 模型的 UV 空间只有单帧 64×64)—— 本体渲染时
     * GPU 采样的是逐帧轮换的活纹理/模组自管帧,而 CPU 端 {@code ImageIO} 读文件读到的是
     * <b>整张 sheet</b>,直接做形状会把全部帧的 alpha 并集烘焙进去 → "描边渲染了整张
     * 序列图"。本方法统一入口:ImageIO 读取(铁律 1,palette+tRNS 展开)+ 序列图裁首帧。
     *
     * @param texture 独立纹理 location
     * @return 首帧图像;资源缺失/读取失败返回 null(调用方自行降级,禁止退 WHITE)。
     *         失败原因经 {@link #logTextureReadFailure} 节流留痕(2026-10-10 Hazen
     *         平面描边根因排查引入:此前静默吞掉,无法定位根因)
     */
    private static java.awt.image.BufferedImage readTextureFrame(ResourceLocation texture) {
        try {
            var resource = Minecraft.getInstance().getResourceManager().getResource(texture);
            if (resource.isEmpty()) {
                logTextureReadFailure(texture, "resource-missing");
                return null;
            }
            java.awt.image.BufferedImage bi;
            try (InputStream in = resource.get().open()) {
                // ⚠️ 铁律 1:必须用 ImageIO 而非 NativeImage.read —— palette(索引色)+
                // tRNS 透明 PNG 被 NativeImage.read 读取会丢 alpha → 描边变实心(2026-08-08 事故)。
                bi = javax.imageio.ImageIO.read(in);
            }
            if (bi == null) {
                logTextureReadFailure(texture, "imageio-null(格式不被 JDK ImageIO 识别)");
                return null;
            }
            return cropAnimationFrame0(bi, texture);
        } catch (Exception e) {
            logTextureReadFailure(texture, "exception:" + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? "(" + e.getMessage() + ")" : ""));
            return null;
        }
    }

    /** 纹理读取失败节流日志时间戳(常驻诊断,非渲染缓存,不参与 invalidateCaches)。 */
    private static final Map<String, Long> TEX_READ_FAIL_LOG_THROTTLE = new HashMap<>();

    /** 节流日志表容量兜底上限(键为 原因#物品/纹理,超限清空防无界增长,2026-11-01)。 */
    static final int LOG_THROTTLE_MAX_ENTRIES = 256;

    /**
     * 纹理读取失败的节流诊断日志(常驻诊断,同 {@code BewlrCapture.logCaptureReject}
     * 模式:10 秒/原因#纹理 一次,info 级,低频不刷屏 —— 铁律 6 的合法例外)。
     * <p>
     * 用户报障直接附 latest.log 即可定位是哪个纹理、哪种失败原因
     * (资源缺失/ImageIO 不识别/异常),再做精准根修。
     *
     * @param texture 读取失败的纹理 location
     * @param reason  失败原因描述
     */
    private static void logTextureReadFailure(ResourceLocation texture, String reason) {
        String key = reason + "#" + texture;
        long now = System.currentTimeMillis();
        if (TEX_READ_FAIL_LOG_THROTTLE.size() > LOG_THROTTLE_MAX_ENTRIES) {
            TEX_READ_FAIL_LOG_THROTTLE.clear(); // 容量兜底:仅丢"上次打印时刻",节流窗口重来
        }
        Long last = TEX_READ_FAIL_LOG_THROTTLE.put(key, now);
        if (last != null && now - last < 10_000L) {
            return; // 10 秒窗口内同原因同纹理只打印一次
        }
        EnchantedOutlines.LOGGER.info(
                "[Enchanted Outlines] 纹理读取失败(描边降级为 GPU 采样原纹理): 原因={} 纹理={}",
                reason, texture);
    }

    /**
     * 形状纹理不可用(描边回退纯白矩形)的节流诊断日志。
     * <p>
     * 纯白矩形 = 描边退化为整片实心块(既有的"方形轮廓"症状)。2026-11-08 之前
     * {@link #shapeTextureFor} 的反射失败与 {@link #shapeTexture} 的像素读取异常
     * 两条回退完全静默,用户报障时日志零线索。10 秒/原因#纹理 一次,info 级
     * —— 与 {@link #logTextureReadFailure} 同一节流表、同一"低频常驻诊断"定位
     * (铁律 6 的合法例外)。
     *
     * @param texture 形状来源纹理(通常为 atlas 精灵名)
     * @param reason  失败原因描述
     */
    private static void logShapeFallback(ResourceLocation texture, String reason) {
        String key = reason + "#" + texture;
        long now = System.currentTimeMillis();
        if (TEX_READ_FAIL_LOG_THROTTLE.size() > LOG_THROTTLE_MAX_ENTRIES) {
            TEX_READ_FAIL_LOG_THROTTLE.clear(); // 容量兜底:仅丢"上次打印时刻",节流窗口重来
        }
        Long last = TEX_READ_FAIL_LOG_THROTTLE.put(key, now);
        if (last != null && now - last < 10_000L) {
            return; // 10 秒窗口内同原因同纹理只打印一次
        }
        EnchantedOutlines.LOGGER.info(
                "[Enchanted Outlines] 形状纹理不可用(描边退化为纯白矩形): 原因={} 纹理={}",
                reason, texture);
    }

    /**
     * 若纹理带 mcmeta {@code animation} 声明,裁出首帧区域;否则原样返回。
     * <p>
     * 帧尺寸:mcmeta 可显式声明 {@code width}/{@code height},缺省为"方帧"(帧高=图宽,
     * vanilla 规则);帧序取 {@code frames[0]}(整数或 {index,time} 对象),缺省顺序首帧行 0。
     * 解析失败一律原样返回(行为与修复前一致,保守)。
     *
     * @param bi      ImageIO 读出的原始图像(可能为整张序列图)
     * @param texture 纹理 location(用于查同名 .png.mcmeta)
     * @return 首帧子图;非动画/解析失败返回原图
     */
    private static java.awt.image.BufferedImage cropAnimationFrame0(java.awt.image.BufferedImage bi, ResourceLocation texture) {
        try {
            var meta = Minecraft.getInstance().getResourceManager().getResource(
                    ResourceLocation.fromNamespaceAndPath(texture.getNamespace(), texture.getPath() + ".mcmeta"));
            if (meta.isEmpty()) {
                return bi; // 无动画声明:普通贴图,原样
            }
            String json;
            try (InputStream in = meta.get().open()) {
                json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("animation")) {
                return bi;
            }
            com.google.gson.JsonObject anim = root.getAsJsonObject("animation");
            int fw = anim.has("width") ? anim.get("width").getAsInt() : bi.getWidth();
            int fh = anim.has("height") ? anim.get("height").getAsInt() : bi.getWidth();
            if (fw <= 0 || fh <= 0 || fw > bi.getWidth() || fh > bi.getHeight()) {
                return bi; // 声明异常:保守原样
            }
            int frameIndex = 0; // frames[0](缺省顺序帧 0)
            if (anim.has("frames") && anim.get("frames").isJsonArray()
                    && !anim.get("frames").getAsJsonArray().isEmpty()) {
                com.google.gson.JsonElement f0 = anim.get("frames").getAsJsonArray().get(0);
                if (f0.isJsonObject() && f0.getAsJsonObject().has("index")) {
                    frameIndex = f0.getAsJsonObject().get("index").getAsInt();
                } else if (f0.isJsonPrimitive()) {
                    frameIndex = f0.getAsInt();
                }
            }
            int y0 = frameIndex * fh;
            if (y0 + fh > bi.getHeight()) {
                y0 = 0; // 越界回退首行
            }
            return bi.getSubimage(0, y0, fw, fh);
        } catch (Exception ignored) {
            return bi;
        }
    }

    /**
     * 序列图描边采样统一入口(BUG1 修复,2026-09-26 修订为"按活性分流")。
     * <p>
     * mcmeta 动画纹理(一张图平铺全部帧)的模型 UV 空间只有单帧。两种注册形态:
     * <ul>
     *   <li><b>AzureLib AnimatableTexture(活动画)</b>:渲染管线每帧
     *       {@code setAndUpdate} 推进 GPU 帧内容 → <b>绑原 location</b>,描边采样
     *       当前帧,形状/颜色与本体动画<b>同步</b>(2026-09-26 用户实测:一律烘帧 0
     *       会让描边静止、与本体动画脱节);本判定调用 getTexture 还会触发
     *       AzureLib TextureManagerMixin 建立动画纹理,顺带治愈本体注册;</li>
     *   <li><b>普通注册(无 mixin 推帧的 SimpleTexture = 整张 sheet)</b> → 绑本模组
     *       烘焙的<b>首帧纹理</b>(静态近似,形状正确)—— 不绑原 location,否则
     *       采样整张 sheet 画成全帧并集巨块(2026-09-25 BUG1 事故)。</li>
     * </ul>
     * 非序列图原样返回(零开销)。缓存经 {@link #invalidateCaches} 清理。
     *
     * @param texture 原纹理 location
     * @return 序列图:活动画 = 原样(采样实时帧) / 死注册 = 首帧烘焙纹理;非序列图 = 原样
     */
    private ResourceLocation animatedSampleTexture(ResourceLocation texture) {
        if (WHITE_TEXTURE.equals(texture)) {
            return texture;
        }
        ResourceLocation cached = this.animFrameTextures.get(texture);
        if (cached != null) {
            // R2 修复(2026-10-25):缓存的"首帧烘焙"死注册,若注册纹理后来被升级为
            // AnimatableTexture(如模组管线 heal 注册链),改回绑原 location(实时帧,
            // 描边与本体动画同步)。getTexture 为 map 查询,零开销。
            if (cached != texture && isAnimatableTexture(texture)) {
                this.animFrameTextures.remove(texture);
                return texture;
            }
            return cached;
        }
        try {
            var meta = Minecraft.getInstance().getResourceManager().getResource(
                    ResourceLocation.fromNamespaceAndPath(texture.getNamespace(), texture.getPath() + ".mcmeta"));
            if (meta.isEmpty()) {
                this.animFrameTextures.put(texture, texture); // 非序列图:缓存自映射
                return texture;
            }
            // 序列图:按注册纹理活性分流(见方法 javadoc)—— 活动画绑原 location(采样实时帧,
            // 与本体动画同步);死注册(SimpleTexture = 整张 sheet)才走下方首帧烘焙。
            var registered = Minecraft.getInstance().getTextureManager().getTexture(texture);
            if (registered != null
                    && registered.getClass().getName().endsWith("AnimatableTexture")) {
                this.animFrameTextures.put(texture, texture); // 活动画:缓存自映射(绑原 location)
                return texture;
            }
            java.awt.image.BufferedImage frame = readTextureFrame(texture); // ImageIO + 裁首帧
            if (frame == null) {
                return texture; // 读失败:不缓存(资源未就绪等临时失败),下次重试
            }
            int w = frame.getWidth(), h = frame.getHeight();
            NativeImage img = new NativeImage(w, h, false);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = frame.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    int r = (argb >> 16) & 0xFF;
                    int g = (argb >> 8) & 0xFF;
                    int b = argb & 0xFF;
                    // NativeImage 内存小端 ABGR 打包:alpha 在最高字节
                    img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                }
            }
            ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("enchanted_outlines",
                    "animframe/" + texture.getNamespace() + "/" + texture.getPath().replace('/', '_'));
            Minecraft.getInstance().getTextureManager().register(loc, new DynamicTexture(img));
            this.animFrameTextures.put(texture, loc);
            return loc;
        } catch (Exception ignored) {
            return texture; // 异常:保持原行为
        }
    }

    /**
     * 注册纹理是否为 GeckoLib/AzureLib AnimatableTexture(活动画判定,R2 修复用)。
     * <p>
     * 类名后缀判断与既有 {@code animatedSampleTexture} 主路径同款;getTexture 为
     * map 查询(缺失时触发懒注册,AzureLib/GeckoLib mixin 顺带建立动画纹理,即
     * "治愈注册链"),异常一律返回 false(按死注册处理,调用方走烘焙路径)。
     *
     * @param texture 纹理 location
     * @return true = 注册纹理为 AnimatableTexture(活动画)
     */
    private static boolean isAnimatableTexture(ResourceLocation texture) {
        try {
            var registered = Minecraft.getInstance().getTextureManager().getTexture(texture);
            return registered != null
                    && registered.getClass().getName().endsWith("AnimatableTexture");
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 把序列图 NativeImage 裁成指定帧格(atlas 精灵版,BUG1 同源修复 + 帧感知 2026-10-25):
     * 动画精灵的 contents 宽高 = 帧尺寸,originalImage = 整张 sheet,帧格按
     * 纵向单列排布(y 偏移 = 帧格索引 × 帧高,与 {@link #cropAnimationFrame0} 同一假设)。
     * 帧格越界回退首行(防御,与 cropAnimationFrame0 一致)。
     * 尺寸吻合(非动画)原样返回同一实例(调用方据此跳过 close)。
     *
     * @param src        原始图像(可能是整张 sheet)
     * @param fw         帧宽(精灵 contents 宽)
     * @param fh         帧高(精灵 contents 高)
     * @param frameIndex 帧格索引(tracker miss/非动画传 0 = 首帧,与旧行为一致)
     * @return 指定帧图像;非动画返回原实例
     */
    private static NativeImage cropToFrame(NativeImage src, int fw, int fh, int frameIndex) {
        int w = src.getWidth(), h = src.getHeight();
        if (fw <= 0 || fh <= 0 || fw > w || fh > h || (w == fw && h == fh)) {
            return src;
        }
        int y0 = frameIndex * fh;
        if (y0 < 0 || y0 + fh > h) {
            y0 = 0; // 帧格越界回退首行(防御)
        }
        NativeImage frame = new NativeImage(fw, fh, false);
        for (int y = 0; y < fh; y++) {
            for (int x = 0; x < fw; x++) {
                frame.setPixelRGBA(x, y, src.getPixelRGBA(x, y + y0));
            }
        }
        return frame;
    }

    /**
     * 独立纹理(盔甲/鞘翅/投掷物实体)版形状纹理:读取纹理 PNG,走统一入口 {@link #shapeTexture}。
     * <p>
     * <b>关键</b>:不能用 {@code NativeImage.read(InputStream)} 直接读 —— 它对
     * <b>palette(索引色)+ tRNS 透明</b> 的 PNG(原版盔甲/鞘翅/多数物品贴图都是)会
     * <b>丢失透明信息</b>,解码后全像素 alpha=255 → 形状纹理 100% 实心 → 描边变成
     * 实心立方体。改用 JDK {@code ImageIO}(正确展开 palette 的 tRNS 为 alpha)读取
     * ARGB,再逐像素拷贝到 NativeImage。
     * <p>
     * <b>性能</b>:本方法每帧每实体每槽位都会被调用(armorOutlineRenderType),先在
     * {@link #shapeTextures} 缓存里查键(source, rgb, reduce),命中直接返回,不再读文件
     * (首次才读)。
     *
     * @param texture 独立纹理 location(如 armor / elytra / trident 材质)
     * @param color   ARGB 描边色
     * @return 已注册的纹理 location;<b>读取失败返回 null</b>(2026-10-10 Hazen 平面
     *         描边事故:白矩形兜底会让放大壳整体不透明 = 实心平面"方形背景",与
     *         铁律 6.9"贴图提取失败禁止退 WHITE"同源 —— 调用方必须处理 null 并
     *         自行降级,禁止回退 WHITE_TEXTURE)
     */
    private ResourceLocation shapeTextureForLocation(ResourceLocation texture, int color, int starfieldFrame,
                                                     boolean mix) {
        int rgb = color & 0xFFFFFF;
        // 星空模式下曝光压暗不参与(rgb 固定 0xFFFFFF 入键,亮度由 Starfield 生成);
        // 普通模式沿用配置。烘白(0xFFFFFF)同理不压暗(见 shapeTexture 归一化)。
        boolean reduce = starfieldFrame < 0 && rgb != 0xFFFFFF && OutlinePackMeta.exposureReduce();
        // key 须与 shapeTexture() 内部 key 完全一致(否则外层缓存永命中不了 →
        // 每帧重读 PNG):frame=0;binaryAlpha=false→opacityQ=量化值。
        int mixQ = mix ? mixStrengthQuantized() : 0;
        ShapeKey key = new ShapeKey(texture, rgb, reduce, mixQ, 0, false, opacityQuantized(), starfieldFrame, 1);
        ResourceLocation cached = this.shapeTextures.get(key);
        if (cached != null) {
            return cached; // 已生成过:直接复用,不再读 PNG
        }
        try {
            // BUG1(2026-09-25):改经 mcmeta 感知的 readTextureFrame —— ImageIO 读取
            // (铁律 1:palette+tRNS 展开)+ 序列图裁首帧,防"全帧并集"烘焙进形状纹理。
            java.awt.image.BufferedImage bi = readTextureFrame(texture);
            if (bi == null) {
                // 读取失败:返回 null 交调用方降级(禁止退 WHITE —— alpha 全 1 = 实心平面,
                // 2026-10-10 Hazen 平面描边根因);失败原因已由 readTextureFrame 节流留痕
                return null;
            }
            {
                int w = bi.getWidth(), h = bi.getHeight();
                NativeImage src = new NativeImage(w, h, false);
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        // ⚠️ NativeImage RGBA 内存小端:getPixelRGBA 返回 ABGR 打包,
                        // alpha 在最高字节;setPixelRGBA 写入 (a<<24)|(b<<16)|(g<<8)|r。
                        // 通道顺序写错会导致形状/颜色错乱,改动前务必确认打包方向。
                        int argb = bi.getRGB(x, y); // ARGB
                        int a = (argb >>> 24) & 0xFF;
                        int r = (argb >> 16) & 0xFF;
                        int g = (argb >> 8) & 0xFF;
                        int b = argb & 0xFF;
                        // NativeImage 内存小端 ABGR 打包:alpha 在最高字节
                        src.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
                    }
                }
                ResourceLocation loc = shapeTexture(texture, src, color, reduce, mix, 0, false, starfieldFrame, 1);
                src.close();
                return loc;
            }
        } catch (Exception ignored) {
            // 读取异常:同上返回 null 交调用方降级(失败原因已节流留痕,见 readTextureFrame)
            return null;
        }
    }

    /**
     * 读取贴图精灵的原始图像(NativeImage,CPU 内存像素,非 GPU 回读)。
     * <p>
     * 1.21.1 的 {@code SpriteContents.originalImage} 是私有字段且无公开 getter,
     * 用反射读取(mojmap 字段名运行期稳定;失败返回 null 由调用方回退)。
     * <p>
     * ⚠️ 按 sprite contents 的<b>类</b>缓存 Field(静态,避免每次 getDeclaredField);
     * 查找必须用 {@link #findOriginalImageField} <b>沿父类链递归</b> —— SpriteContents
     * 子类不直接声明该字段,直接 getDeclaredField 会 NoSuchFieldException → 若因此
     * 返回 null,扁平物品形状纹理回退纯白矩形(描边变成方块)。
     */
    private static final Map<Class<?>, java.lang.reflect.Field> ORIGINAL_IMAGE_FIELDS = new HashMap<>();

    private static NativeImage spriteOriginalImage(TextureAtlasSprite sprite) {
        try {
            Class<?> clazz = sprite.contents().getClass();
            java.lang.reflect.Field field = ORIGINAL_IMAGE_FIELDS.get(clazz);
            if (field == null) {
                field = findOriginalImageField(clazz);
                if (field == null) {
                    return null; // 找不到(异常类):本次失败,不缓存失败标记,下次重试
                }
                field.setAccessible(true);
                ORIGINAL_IMAGE_FIELDS.put(clazz, field);
            }
            return (NativeImage) field.get(sprite.contents());
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 沿类链向上查找 originalImage 字段(父类声明的私有字段对子类实例同样可读)。 */
    private static java.lang.reflect.Field findOriginalImageField(Class<?> clazz) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField("originalImage");
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /**
     * 单个 quad 以"形状纹理"模式写入:UV 从 atlas 绝对坐标重映射为该 sprite 的相对坐标
     * (0..1,独立纹理全图)。
     *
     * @param sprite      形状纹理对应的 atlas 精灵(用于 UV 重映射)
     * @param quad        要输出的 quad
     * @param normal      该 quad 的法线(已由 {@link ModelGeometry} 缓存,避免每方向重复计算)
     * @param poseMatrix  顶点变换矩阵
     * @param consumer    顶点写入目标
     * @param tmp         复用的矩阵变换结果缓冲
     * @param argb        顶点颜色:静态路径传白色(描边色已烘焙进纹理),资源包动画路径
     *                    传当前帧描边色(纹理烘焙为纯白,色由顶点色携带)
     */
    /**
     * 扁平描边的 quad 发射(2026-12-13:回归"精灵相对 UV + 不平移顶点")。
     * <p>
     * UV 输出 {@code 0..1} 的精灵内部坐标(外形由调用方的对角平移决定,纹理投影
     * 只影响采样到的 RGB);坐标<b>钳制</b>到 [0,1]:模组扁平模型常把 UV 写成 [0,1]
     * 全图,不钳制会采到图集里相邻精灵(2026-08-16 事故防线)。
     *
     * @param sprite      精灵(提供 u0/u1/v0/v1 反算内部坐标)
     * @param quad        模型 quad
     * @param normal      面法线
     * @param poseMatrix  当前 PoseStack 矩阵(含对角平移)
     * @param consumer    顶点消费者
     * @param tmp         复用的临时向量
     * @param argb        顶点色(静态路径白;动画路径当前帧描边色)
     */
    private static void emitQuadShape(TextureAtlasSprite sprite, BakedQuad quad, Vec3i normal,
                                      Matrix4f poseMatrix, VertexConsumer consumer, Vector3f tmp, int argb) {
        int[] vertices = quad.getVertices();
        float u0 = sprite.getU0(), u1 = sprite.getU1();
        float v0 = sprite.getV0(), v1 = sprite.getV1();
        float uw = u1 - u0, vh = v1 - v0;
        for (int i = 0; i + 8 <= vertices.length; i += 8) {
            float x = Float.intBitsToFloat(vertices[i]);
            float y = Float.intBitsToFloat(vertices[i + 1]);
            float z = Float.intBitsToFloat(vertices[i + 2]);
            float u = Float.intBitsToFloat(vertices[i + 4]);
            float v = Float.intBitsToFloat(vertices[i + 5]);
            float ru = uw > 1e-6f ? clamp01((u - u0) / uw) : 0.0f;
            float rv = vh > 1e-6f ? clamp01((v - v0) / vh) : 0.0f;
            Vector3f p = poseMatrix.transformPosition(x, y, z, tmp);
            consumer.addVertex(p.x(), p.y(), p.z(), argb, ru, rv,
                    OverlayTexture.NO_OVERLAY, FULL_BRIGHT,
                    normal.getX(), normal.getY(), normal.getZ());
        }
    }

    /** 标量钳制到 [0,1](UV 归一化用)。 */
    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /**
     * 手持描边专用 RenderType:与 GUI 版同着色器/图集/半透明,但<b>只写颜色不写深度</b>
     * (壳先画,本体随后覆盖中心;若壳写深度会挡住本体)。
     */
    private RenderType handOutlineRenderType() {
        RenderType type = this.handOutlineRenderType;
        if (type == null) {
            type = RenderType.create("enchanted_outlines_hand_outline",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(RenderStateShard.BLOCK_SHEET)
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            this.handOutlineRenderType = type;
        }
        return type;
    }

    /** 动画色物品(虹灯/资源包 cycle)3D 描边专用:采样 WHITE(纯描边色,不混物品贴图)。 */
    private RenderType handOutlinePureRenderType;
    private RenderType handOutlinePureRenderType() {
        RenderType type = this.handOutlinePureRenderType;
        if (type == null) {
            type = RenderType.create("enchanted_outlines_hand_outline_pure",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(WHITE_TEXTURE, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            this.handOutlinePureRenderType = type;
        }
        return type;
    }

    /**
     * 世界版 3D 手持描边 RenderType(自定义 shader 分支,2026-12-19 写深度修复)。
     * <p>
     * 与 GUI 版 {@link #handOutlineRenderType()} 同着色器/图集/半透明,但写深度
     * ({@code COLOR_DEPTH_WRITE})且顶点经 {@link DepthPushConsumer} 沿相机视线后推:
     * 描边先画且深度略晚于壳 → 本体后画仍盖住中心;而之后绘制的展示框背板(展示框
     * 物品本体先画描边后 flush)、半透明水面、光影天空/云合成不再盖住描边。
     * 旧轮廓包覆盖的 outline.fsh 缺 OutlineDepthWrite uniform 时退回 COLOR_WRITE。
     */
    private RenderType worldHandOutlineRenderType() {
        RenderType type = this.worldHandOutlineRenderType;
        if (type == null) {
            boolean depth = this.outlineDepthWriteUniform != null;
            type = RenderType.create("enchanted_outlines_world_hand_outline",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(RenderStateShard.BLOCK_SHEET)
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(depth ? RenderStateShard.COLOR_DEPTH_WRITE
                                    : RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            if (depth) {
                this.worldDepthWriteTypes.add(type);
            }
            this.worldHandOutlineRenderType = type;
        }
        return type;
    }

    /** 世界版 3D 纯色手持描边 RenderType(动画色物品,写深度 + 视线后推)。 */
    private RenderType worldHandOutlinePureRenderType() {
        RenderType type = this.worldHandOutlinePureRenderType;
        if (type == null) {
            boolean depth = this.outlineDepthWriteUniform != null;
            type = RenderType.create("enchanted_outlines_world_hand_outline_pure",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(WHITE_TEXTURE, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(depth ? RenderStateShard.COLOR_DEPTH_WRITE
                                    : RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            if (depth) {
                this.worldDepthWriteTypes.add(type);
            }
            this.worldHandOutlinePureRenderType = type;
        }
        return type;
    }

    /**
     * 光影兼容:世界渲染描边 RenderType(BLOCK_SHEET,扁平物品专用)。
     * <p>
     * <b>为什么需要内置 shader:</b>Iris 默认 {@code allowUnknownShaders=false} 且光影激活时,
     * 自定义 core shader(如 {@code enchanted_outlines:outline})的绘制被 Iris 直接跳过
     * (见 {@link #needVanillaShaderFallback()})→ 描边透明。
     * <p>
     * <b>为什么是 {@code entity_translucent} 而不是 {@code entity_translucent_emissive}</b>
     * (2026-12-18 修复):emissive 变体在 Iris 里被覆盖到
     * {@code ShaderKey.ENTITIES_EYES_TRANS} → 光影包的 {@code gbuffers_spidereyes}
     * 程序,多个包(Complementary/Euphoria 等)只写 albedo/emissive 两个 gbuffer、
     * 其余 gbuffer 留脏数据 → composite 打光不稳定 → 手持描边时隐时现闪烁。
     * {@code entity_translucent} 映射到光影包的 entities/hand 程序(写完整 gbuffer),
     * 顶点 lightmap 传 FULL_BRIGHT → 仍为全亮观感。
     * <p>
     * <b>扁平物品为何仍用 BLOCK_SHEET:</b>剑/工具等扁平物品是整张 16×16 平面 quad,
     * 形状全靠物品贴图的 alpha 遮罩(8 方向平移裁出轮廓)。改用纯白纹理会变成实心
     * 方块。
     */
    private RenderType worldEmissiveOutlineRenderType() {
        boolean emissive = Config.IRIS_EMISSIVE_FALLBACK.get();
        Map<ResourceLocation, RenderType> cache = emissive
                ? this.worldEmissiveGlowRenderTypes : this.worldOutlineRenderTypes;
        ResourceLocation key = TextureAtlas.LOCATION_BLOCKS;
        RenderType type = cache.get(key);
        if (type == null) {
            type = RenderType.create(emissive ? "enchanted_outlines_world_outline_glow" : "enchanted_outlines_world_outline",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(emissive
                                    ? RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER
                                    : RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(RenderStateShard.BLOCK_SHEET)
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            // 2026-12-19:写深度(顶点经 DepthPushConsumer 后推),修复光影/云朵、
                            // 水面、展示框背板盖住描边(不写深度时 Iris 判为天空/背板后画盖住)。
                            .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                            .setLightmapState(RenderStateShard.LIGHTMAP)
                            .setOverlayState(RenderStateShard.OVERLAY)
                            .createCompositeState(false));
            cache.put(key, type);
            this.worldDepthWriteTypes.add(type);
        }
        return type;
    }

    /**
     * 光影兼容:世界渲染描边 RenderType(独立纹理)。
     * <p>
     * 供<b>非方块图集的独立纹理路径</b>使用(盔甲/鞘翅/三叉戟投掷物实体的原纹理,
     * 形状纹理,或 {@link #WHITE_TEXTURE} 纯白):独立纹理不触发 Iris 的方块材质反查,
     * 消除"盾/三叉戟反射四周方块纹理"的 gbuffer 污染。
     * <p>
     * 用原纹理(盔甲等):形状由纹理 alpha 遮罩贴合(与无光影算法相同),颜色 =
     * 纹理 RGB × 描边色(内置 fsh 的 {@code texel × vertexColor},混合不可避免,
     * 但盔甲纹理多为中性色,混合后偏色轻)。用纯白纹理:输出纯描边色(形状由几何决定)。
     * <p>
     * ⚠️ shader 用 {@code entity_translucent}(不是 emissive,2026-12-18 修复:
     * emissive 在 Iris 被映射到 gbuffers_spidereyes,写不完整 gbuffer → 闪烁),
     * 详见 {@link #needVanillaShaderFallback()}。
     *
     * @param texture 采样纹理(盔甲基础材质 / elytra / trident 实体纹理 / 纯白)
     */
    private RenderType worldEmissiveOutlineRenderType(ResourceLocation texture) {
        boolean emissive = Config.IRIS_EMISSIVE_FALLBACK.get();
        Map<ResourceLocation, RenderType> cache = emissive
                ? this.worldEmissiveGlowRenderTypes : this.worldOutlineRenderTypes;
        RenderType type = cache.get(texture);
        if (type == null) {
            type = RenderType.create(emissive
                            ? "enchanted_outlines_world_entity_outline_glow"
                            : "enchanted_outlines_world_entity_outline",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(emissive
                                    ? RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER
                                    : RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            // 2026-12-19:写深度(顶点经 DepthPushConsumer 后推),同 BLOCK_SHEET 版说明。
                            .setWriteMaskState(RenderStateShard.COLOR_DEPTH_WRITE)
                            .setLightmapState(RenderStateShard.LIGHTMAP)
                            .setOverlayState(RenderStateShard.OVERLAY)
                            .createCompositeState(false));
            cache.put(texture, type);
            this.worldDepthWriteTypes.add(type);
        }
        return type;
    }

    /**
     * 盾牌近似描边模型。
     * <p>
     * 盾牌是 BEWLR 物品:占位模型(builtin/entity)无几何、本体由 BEWLR 程序化渲染。
     * <b>关键坐标系推导</b>(GUI/手持同构):
     * <pre>本体 = T(display) · T(-0.5) · S(1,-1,-1) · plate局部      (BEWLR 内 scale(1,-1,-1))
     * 描边 = T(display) · T(-0.5) · Q                              (描边路径应用 display transform + translate(-0.5))
     * 要重合 → Q = S(1,-1,-1) · plate</pre>
     * 所以盒顶点直接用 plate 局部坐标经 Y/Z 翻转:<b>不能 +0.5</b>——+0.5 在 T(-0.5) 的另一侧,
     * 会留下 T(display)·0 = display 平移量(如 GUI translation [2,3,0] ×16 → 32px/48px)的固定偏移。
     * <p>
     * plate:addBox(-6,-11,-2,12,22,1) → x -0.375..0.375、y -0.6875..0.6875、z -0.125..-0.0625;
     * S(1,-1,-1) 翻转后 x -0.375..0.375、y -0.6875..0.6875、z 0.0625..0.125。
     * <b>transforms 必须取当前解析出的盾牌模型的 display</b>(不能固定用普通盾牌):
     * 盾牌有 blocking override → blocking 时 resolve 到 shield_blocking,display 不同
     * (如 firstperson trans 普通 [-10,2,-10] vs blocking [-15,5,-11]),否则举盾错位。
     * 调用方把 {@code ItemRenderer.render} / GUI 已解析的 model.getTransforms() 传进来。
     * UV 取 block atlas 的 stone(全不透明,只为 alpha 遮罩)。
     */
    public BakedModel shieldModel(ItemTransforms transforms) {
        BakedModel model = this.shieldModel;
        if (model == null || this.shieldTransforms != transforms) {
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                    .apply(ResourceLocation.withDefaultNamespace("block/stone"));
            List<BakedQuad> quads = new ArrayList<>();
            // S(1,-1,-1)·plate 局部坐标,不加 0.5(见方法注释推导)
            addBox(quads, sprite, -0.375f, -0.6875f, 0.0625f, 0.375f, 0.6875f, 0.125f);
            // 所有方向给空列表(可变容器,见 newEmptyCulledFaces 的说明):
            // SimpleBakedModel 对非 null direction 返回 culledFaces.get(dir),
            // 缺方向会返回 null → collectQuads 的 addAll(null) 崩溃
            Map<Direction, List<BakedQuad>> emptyByDir = newEmptyCulledFaces();
            // isGui3d=true:GUI 下盾牌本体是 3D 旋转薄板,走 renderGui3dInflate 的
            // "绕包围盒中心均匀放大壳"(与手持同一算法),对旋转薄板得到完整轮廓。
            model = new SimpleBakedModel(quads, emptyByDir,
                    false, false, true, sprite, transforms, ItemOverrides.EMPTY);
            this.shieldModel = model;
            this.shieldTransforms = transforms;
        }
        return model;
    }

    /**
     * 三叉戟手持/投掷描边模型。
     * <p>
     * 三叉戟在手持时是 BEWLR 物品(trident_in_hand/trident_throwing 都是 builtin/entity
     * 占位,无几何),本体由 BEWLR 渲染 TridentModel(LayerDefinition 实体模型):
     * <pre>本体 = T(display) · T(-0.5) · S(1,-1,-1) · tridentLocal</pre>
     * 描边盒几何 = S(1,-1,-1) · tridentLocal,顶点坐标经 Y/Z 翻转。
     * <p>
     * TridentModel.createLayer 几何(像素单位,root 无偏移):
     * pole(-0.5,2,-0.5, 1,25,1)、base(-1.5,0,-0.5, 3,2,1)、
     * left_spike(-2.5,-3,-0.5, 1,4,1)、middle_spike(-0.5,-4,-0.5, 1,4,1)、
     * right_spike(1.5,-3,-0.5, 1,4,1)。S(1,-1,-1) 翻转后 y→-y、z→-z(z 对称不变)。
     * <b>transforms 必须取当前解析的占位模型</b>(throwing 与普通 display 不同),
     * 否则投掷时描边与本体错位。
     */
    public BakedModel tridentModel(ItemTransforms transforms) {
        BakedModel model = this.tridentModel;
        if (model == null || this.tridentTransforms != transforms) {
            TextureAtlasSprite sprite = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                    .apply(ResourceLocation.withDefaultNamespace("block/stone"));
            List<BakedQuad> quads = new ArrayList<>();
            float f = 1.0f / 16.0f;
            // pole: y 2..27 → -27..-2
            addBox(quads, sprite, -0.5f * f, -27f * f, -0.5f * f, 0.5f * f, -2f * f, 0.5f * f);
            // base: y 0..2 → -2..0
            addBox(quads, sprite, -1.5f * f, -2f * f, -0.5f * f, 1.5f * f, 0f, 0.5f * f);
            // left_spike: y -3..1 → -1..3
            addBox(quads, sprite, -2.5f * f, -1f * f, -0.5f * f, -1.5f * f, 3f * f, 0.5f * f);
            // middle_spike: y -4..0 → 0..4
            addBox(quads, sprite, -0.5f * f, 0f, -0.5f * f, 0.5f * f, 4f * f, 0.5f * f);
            // right_spike: y -3..1 → -1..3
            addBox(quads, sprite, 1.5f * f, -1f * f, -0.5f * f, 2.5f * f, 3f * f, 0.5f * f);
            // 所有方向给空列表(可变容器,见 newEmptyCulledFaces 的说明)
            Map<Direction, List<BakedQuad>> emptyByDir = newEmptyCulledFaces();
            model = new SimpleBakedModel(quads, emptyByDir,
                    false, false, true, sprite, transforms, ItemOverrides.EMPTY);
            this.tridentModel = model;
            this.tridentTransforms = transforms;
        }
        return model;
    }

    /**
     * 构造 SimpleBakedModel 用的 culledFaces:6 个方向全部映射到空列表,容器可变。
     * <p>
     * 不能用 {@code Map.of()}/{@code List.of()} 的不可变容器:FerriteCore 的
     * {@code minimizeCulled} 在模型构造时会对传入的 culledFaces 调用 {@code put()}
     * (把空列表替换为紧凑共享实例),不可变 Map 会抛 {@link UnsupportedOperationException}
     * (崩溃栈:SimpleBakedModel.&lt;init&gt; → ferritecore$minimizeFaceLists →
     * ModelSidesImpl.minimizeCulled → ImmutableCollections$AbstractImmutableMap.put)。
     *
     * @return 6 个方向均为可变空 ArrayList 的可变 HashMap
     */
    private static Map<Direction, List<BakedQuad>> newEmptyCulledFaces() {
        Map<Direction, List<BakedQuad>> map = new HashMap<>();
        for (Direction dir : Direction.values()) {
            map.put(dir, new ArrayList<>());
        }
        return map;
    }

    /**
     * BEWLR 物品(模型 parent 为 builtin/entity,{@code isCustomRenderer()==true})的
     * <b>GUI/GROUND/FIXED</b> 描边模型解析。
     * <p>
     * 这类物品的占位模型没有几何,本体在这些上下文由模组或原版在
     * {@code ItemRenderer.render} 内替换成<b>平面模型</b>渲染 —— 描边必须用同一个模型
     * 才能与本体对齐。实测(2026-08-09,永恒星光 0.8.1)本体实际使用的 MRL 变体:
     * <ol>
     *   <li>{@code <ns>:item/<id>#standalone}(永恒星光 style:getSpecialModel 对
     *       MRL.id().withPrefix("item/") + variant standalone,如
     *       eternal_starlight:item/crescent_spear_inventory#standalone 是平面模型);</li>
     *   <li>{@code <ns>:item/<id>#inventory};</li>
     *   <li>{@code <ns>:<id>#standalone};</li>
     *   <li>{@code <ns>:<id>_inventory#inventory}(部分模组的约定);</li>
     *   <li>{@code <ns>:<id>#inventory}(原版风格,钓鱼竿 fishing_rod#inventory 就是
     *       handheld 平面)。</li>
     * </ol>
     * 只接受<b>存在、非 missing、非 custom renderer</b> 的模型 —— builtin/entity 占位
     * 模型会被拒绝,无可用平面变体时返回 null 由调用方跳过描边。
     *
     * @param stack 物品;仅当原模型 {@code isCustomRenderer()} 时调用
     * @return 可描边的平面模型;无可用平面变体时返回 null
     */
    public static BakedModel inventoryModelFor(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String ns = id.getNamespace();
        String path = id.getPath();
        ModelManager manager = Minecraft.getInstance().getItemRenderer().getItemModelShaper().getModelManager();
        List<ModelResourceLocation> candidates = List.of(
                // 永恒星光 style:item/<id>_inventory#standalone(本体 GUI 实际渲染用的模型,
                // getSpecialModel 把 <id>_inventory MRL 的 id withPrefix("item/") + standalone)
                new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(ns, "item/" + path + "_inventory"), "standalone"),
                new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(ns, "item/" + path + "_inventory"), "inventory"),
                new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(ns, path + "_inventory"), "standalone"),
                // 通用约定:<id>_inventory#inventory / <id>#standalone / <id>#inventory
                ModelResourceLocation.inventory(ResourceLocation.fromNamespaceAndPath(ns, path + "_inventory")),
                new ModelResourceLocation(ResourceLocation.fromNamespaceAndPath(ns, path), "standalone"),
                ModelResourceLocation.inventory(id));
        for (ModelResourceLocation mrl : candidates) {
            BakedModel model = manager.getModel(mrl);
            if (isUsableInventoryModel(manager, model)) {
                return model;
            }
        }
        return null;
    }

    /**
     * inventory 模型是否可描边:存在、非 missing 占位、且本身不是 builtin/entity。
     * missing 模型(紫黑方块)没有物品形状,直接用会把描边画成整块 16×16 实心方块。
     */
    private static boolean isUsableInventoryModel(ModelManager manager, BakedModel model) {
        return model != null
                && model != manager.getMissingModel()
                && !model.isCustomRenderer();
    }

    // ==================== BEWLR 手持物品 3D 描边 ====================

    /**
     * BEWLR 手持物品 3D 描边放大系数(每厚度增量)。
     * <p>
     * 3D 描边是几何放大壳(scale = 1 + thickness×0.5×系数),外扩量 =
     * (scale-1)×点到中心距离 → 细长武器多数面离中心近、外扩小,需要比扁平物品
     * (像素偏移)更大的基础系数。旧硬编码 0.12 太弱,现读配置 {@link Config#BEWLR_3D_SCALE}
     * (默认 0.3),玩家可调。
     */
    /** BEWLR 家族子模块实例(拆分自本类,构造时互相持有引用):Lionfish / 通用捕获 / Geo;TACZ 判定为纯静态(TaczOutline)。 */
    private final LionfishOutline lionfishOutline = new LionfishOutline(this);
    private final BewlrCapture bewlrCapture = new BewlrCapture(this);
    private final GeoOutline geoOutline = new GeoOutline(this);
    /**
     * TaCZ 枪械走查描边子模块(2026-10-18 TaCZ 兼容重做)。
     * <b>懒构造</b>:仅 {@code TaczGunModelMixin}(TaCZ 存在时才应用的 mixin)经
     * {@link #taczOutline()} 首次触发加载 —— TaCZ 缺席时本类不加载,任何 TaCZ
     * 类型引用都不会被解析(可选依赖安全模式)。
     */
    private TaczGunOutline taczGunOutline;

    /**
     * TaCZ 枪械走查描边子模块访问器(懒构造,见字段注释)。
     *
     * @return TaCZ 枪械走查子模块(单例内复用)
     */
    TaczGunOutline taczOutline() {
        if (taczGunOutline == null) {
            taczGunOutline = new TaczGunOutline(this);
        }
        return taczGunOutline;
    }

    /**
     * BEWLR 手持物品 3D 描边放大系数(每厚度增量),读配置 {@link Config#BEWLR_3D_SCALE}
     * (默认 0.1,玩家可调)。
     * <p>
     * 3D 描边是几何放大壳(scale = 1 + thickness×0.5×系数),外扩量 =
     * (scale-1)×点到中心距离 → 细长武器多数面离中心近、外扩小,需要比扁平物品
     * (像素偏移)更大的基础系数。旧硬编码 0.12 太弱,后改为配置读取。
     *
     * @return 每厚度放大增量(配置值)
     */
    static float bewlrInflatePerThickness() {
        return Config.BEWLR_3D_SCALE.get().floatValue();
    }

    /**
     * BEWLR 手持物品 3D 描边(月弧长枪/灾变武器等):
     * 本体手持由模组 BEWLR 渲染自定义实体模型,这里反射其持有的模型对象做放大壳。
     * <ul>
     *   <li>标准 Mojang {@link Model} 子类(root 是 {@link ModelPart},如永恒星光
     *       CrescentSpearModel)→ 复用 {@link #renderEntityModelOutline} 逐 cube 放大壳;</li>
     *   <li>LionfishAPI 骨骼(root 是 AdvancedModelBox,如灾变)→ 整体包围盒放大壳
     *       ({@link LionfishOutline#renderInflated})。</li>
     * </ul>
     * 无可用模型时返回 false,调用方跳过描边(与修复前行为一致)。
     *
     * @param stack     物品(BEWLR)
     * @param pose      已复刻 display transform 的 PoseStack(与本体同变换)
     * @param color     描边 ARGB
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     * @return true = 已绘制描边
     */
    public boolean renderBewlrEntityOutline(ItemStack stack, PoseStack pose, int color, float thickness) {
        return renderBewlrEntityOutline(stack, pose, ItemDisplayContext.NONE, color, thickness);
    }

    /**
     * BEWLR 手持物品 3D 描边(月弧长枪/灾变武器等):带显示上下文版本。
     * <p>
     * 与 {@link #renderBewlrEntityOutline(ItemStack, PoseStack, int, float)} 相同,
     * 额外接收 {@link ItemDisplayContext}。捕获({@link BewlrCapture#renderCaptured})为
     * <b>首选</b>(2026-10-02,描边随动画):它先调用模组
     * {@code IClientItemExtensions.getCustomRenderer().renderByItem},让动画状态机
     * (GeckoLib/AzureLib tickAnimation)先应用当帧姿态,再读几何画描边 → 轮廓与本体动画
     * 同步;捕获为空/守卫拒绝时回退反射/Geo 路径(旧行为)。
     *
     * @param stack     物品(BEWLR)
     * @param pose      已复刻 display transform 的 PoseStack(与本体同变换)
     * @param context   当前显示上下文(GUI/手持/GROUND/FIXED;捕获需与本体同 context)
     * @param color     描边 ARGB
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     * @return true = 已绘制描边
     */
    public boolean renderBewlrEntityOutline(ItemStack stack, PoseStack pose, ItemDisplayContext context,
                                            int color, float thickness) {
        if (thickness <= 0f || this.outlineShader == null) {
            return false;
        }
        // ⚠️ TACZ 专项兼容与 Hazen 全武器兼容(2026-09-06 重启用):命中的命名空间按各自
        // enable*Compat 总开关(粗粒度)控制;若关闭则全局跳过,不再经下方注册表判断。
        // 新模组的 namespace 级控制走 bewlrNamespaceAdapters 注册表(细粒度)。
        boolean hazen = TaczOutline.isHazenNamespace(stack);
        boolean tacz = TaczOutline.isTaczNamespace(stack);
        if ((tacz && !Config.ENABLE_TACZ_COMPAT.get())
                || (hazen && !Config.ENABLE_HAZEN_COMPAT.get())) {
            return false;
        }
        // ⚠️ TACZ 兼容重做(2026-10-18):第一/第三人称/GROUND/FIXED 的 TaCZ 枪械描边由
        // BedrockGunModel.render 六参重载 TAIL 的走查 mixin(TaczGunModelMixin +
        // TaczGunOutline)全权接管 —— 该注入点在 TaCZ 渲染器内部,pose 天然对齐
        // (simplebedrockmodel IFP 取消原版第一人称渲染 + LOD/附件/改枪变换全部由本体
        // 自带)。旧"第一人称跳过"(渲染器读相机,HEAD 注入必错位)随之作废:重做后
        // 第一人称已可描边。本派发链对这些 context 直接返回 false,避免与走查
        // mixin 双描边;GUI(背包 slot 2D 平面)不经走查 mixin(本体走 SlotModel
        // 独立路径),仍走下方 v2.1 平坦捕获(用户决策保留)。
        if (tacz && context != ItemDisplayContext.GUI) {
            return false;
        }

        // ⚠️ namespace → adapter 注册表(2026-10-02,② 通用化收官):按配置指定适配器优先级,
        // 新模组出问题改配置即可换路径/关闭,不再改代码。未配置的命名空间(TACZ/Hazen 已有
        // 粗粒度开关的亦在内)走默认 capture 优先链。与 enableTaczCompat/enableHazenCompat
        // 叠加生效 —— 此处之前已检查总开关,注册表只能进一步限制/重排,不复活已关闭的。
        String preferred = null;
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId != null) {
            preferred = Config.namespaceAdapter(itemId.getNamespace());
        }
        if ("off".equals(preferred)) {
            return false;
        }
        if ("legacy".equals(preferred)) {
            // 反射/Geo 直取优先(旧行为,2026-10-02 之前模式);失败仍回退捕获保证有描边
            if (renderResolverFallback(stack, pose, color, thickness)) {
                return true;
            }
            return bewlrCapture.renderCaptured(stack, pose, context, color, thickness);
        }
        // 默认(未配置 / "capture"):捕获优先(2026-10-02 描边随动画)→ 反射/Geo 回退
        if (bewlrCapture.renderCaptured(stack, pose, context, color, thickness)) {
            return true;
        }
        return renderResolverFallback(stack, pose, color, thickness);
    }

    /**
     * 反射/Geo 回退单元(从派发链提取的行为保持分支,2026-10-02 namespace 注册表共用)。
     * <p>
     * 静态字段解析(永恒星光/灾变映射表)→ 命中走标准 Mojang Model 逐 cube 放大壳或
     * LionfishAPI 逐 cube 顶点法线外扩;未命中走 Geo 贴图取样(GeckoLib/AzureLib 物品)。
     * 供派发链的默认回退步骤与 namespace 注册表的 {@code legacy} 优先步骤共用。
     *
     * @param stack     物品(BEWLR)
     * @param pose      已复刻 display transform 的 PoseStack(与本体同变换)
     * @param color     描边 ARGB
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     * @return true = 已绘制描边;false = 无法解析(捕获已在调用方先尝试,不重复)
     */
    private boolean renderResolverFallback(ItemStack stack, PoseStack pose,
                                           int color, float thickness) {
        BewlrModelResolver.BewlrModel found = BewlrModelResolver.find(stack);
        if (found == null || found.model() == null) {
            // 无静态字段适配(GeckoLib 武器、Hazen 星怒等):Geo 贴图取样
            return geoOutline.renderItem(stack, pose, color, thickness);
        }
        Object model = found.model();
        ResourceLocation tex = found.texture() != null ? found.texture() : WHITE_TEXTURE;
        // 复刻 BEWLR 渲染器内部的模组级预变换(本体在 display 后 pushPose→translate→scale)
        pose.pushPose();
        try {
            BewlrModelResolver.applyBewlrPreTransform(pose, found.preTransform());
            if (model instanceof Model mojang) {
                ModelPart root = BewlrModelResolver.modelRootOf(mojang);
                if (root != null) {
                    renderEntityModelOutline(pose, new ModelPart[]{root}, tex,
                            bewlrInflatePerThickness(), color, thickness);
                    return true;
                }
            }
            if (Config.BEWLR_3D_PER_CUBE.get()) {
                if (lionfishOutline.renderPerCube(pose, model, tex, color, thickness)) {
                    return true;
                }
            }
            if (lionfishOutline.renderInflated(pose, model, tex, color, thickness)) {
                return true;
            }
        } finally {
            pose.popPose();
        }
        return false;
    }

    /** 沿类链向上查找字段(父类声明的私有字段对子类实例同样可读)。 */
    static Field findField(Class<?> clazz, String name) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    /** 查找参数匹配的方法(参数为 null 的位不参与匹配)。 */
    static Method findMethod(Class<?> clazz, String name, Class<?>... paramTypes) {
        for (Class<?> c = clazz; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name)) {
                    continue;
                }
                Class<?>[] pts = m.getParameterTypes();
                boolean match = paramTypes.length == pts.length;
                if (match) {
                    for (int i = 0; i < pts.length; i++) {
                        if (paramTypes[i] != null && !paramTypes[i].isAssignableFrom(pts[i])) {
                            match = false;
                            break;
                        }
                    }
                }
                if (match) {
                    return m;
                }
            }
        }
        return null;
    }

    /** 构造一个轴对齐盒的 6 个面 quad(全部进 unculled 列表)。 */
    private static void addBox(List<BakedQuad> out, TextureAtlasSprite sprite,
                               float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        float u0 = sprite.getU0(), u1 = sprite.getU1();
        float v0 = sprite.getV0(), v1 = sprite.getV1();
        addFace(out, sprite, Direction.SOUTH, u0, v0, u1, v1, minX, minY, maxZ, maxX, maxY, maxZ);
        addFace(out, sprite, Direction.NORTH, u0, v0, u1, v1, minX, minY, minZ, maxX, maxY, minZ);
        addFace(out, sprite, Direction.UP, u0, v0, u1, v1, minX, maxY, minZ, maxX, maxY, maxZ);
        addFace(out, sprite, Direction.DOWN, u0, v0, u1, v1, minX, minY, minZ, maxX, minY, maxZ);
        addFace(out, sprite, Direction.EAST, u0, v0, u1, v1, maxX, minY, minZ, maxX, maxY, maxZ);
        addFace(out, sprite, Direction.WEST, u0, v0, u1, v1, minX, minY, minZ, minX, maxY, maxZ);
    }

    /** 构造单个面 quad(逆时针、面向外部),顶点布局 [x,y,z,bgra,u,v,0,0]。 */
    private static void addFace(List<BakedQuad> out, TextureAtlasSprite sprite, Direction dir,
                                float u0, float v0, float u1, float v1,
                                float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        float[][] p = switch (dir) {
            case SOUTH -> new float[][]{{minX, minY, maxZ}, {maxX, minY, maxZ}, {maxX, maxY, maxZ}, {minX, maxY, maxZ}};
            case NORTH -> new float[][]{{minX, minY, minZ}, {minX, maxY, minZ}, {maxX, maxY, minZ}, {maxX, minY, minZ}};
            case UP -> new float[][]{{minX, maxY, minZ}, {maxX, maxY, minZ}, {maxX, maxY, maxZ}, {minX, maxY, maxZ}};
            case DOWN -> new float[][]{{minX, minY, maxZ}, {maxX, minY, maxZ}, {maxX, minY, minZ}, {minX, minY, minZ}};
            case EAST -> new float[][]{{maxX, minY, minZ}, {maxX, minY, maxZ}, {maxX, maxY, maxZ}, {maxX, maxY, minZ}};
            default -> new float[][]{{minX, minY, maxZ}, {minX, minY, minZ}, {minX, maxY, minZ}, {minX, maxY, maxZ}}; // WEST
        };
        float[][] uv = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
        int[] verts = new int[32];
        for (int i = 0; i < 4; i++) {
            int o = i * 8;
            verts[o] = Float.floatToRawIntBits(p[i][0]);
            verts[o + 1] = Float.floatToRawIntBits(p[i][1]);
            verts[o + 2] = Float.floatToRawIntBits(p[i][2]);
            verts[o + 3] = 0xFFFFFFFF;
            verts[o + 4] = Float.floatToRawIntBits(uv[i][0]);
            verts[o + 5] = Float.floatToRawIntBits(uv[i][1]);
        }
        out.add(new BakedQuad(verts, 0, dir, sprite, false));
    }

    /**
     * 盔甲穿戴描边(穿在玩家身上的盔甲部件)。
     * <p>
     * 由 {@code HumanoidArmorLayer} 的 renderArmorPiece 注入调用。用<b>逐部件绕各自
     * 包围盒中心放大壳</b>渲染描边色,本体随后覆盖,露出外扩环:每个 3D 盒子
     * (头/身/臂/腿)独立膨胀,位移 = (scale-1)×盒半对角线 → 各部件描边均匀;
     * 整体绕人形中心放大会让头/手/脚等离中心远的部件描边异常粗、躯干处薄。
     * 材质用该部件的基础 armor 材质(独立纹理,非 atlas)→ 描边着色器采样其 alpha。
     *
     * @param pose      实体渲染的 PoseStack(已含实体变换)
     * @param model     该槽位的 HumanoidModel(inner 或 outer)
     * @param texture   盔甲基础材质(layer.texture)
     * @param color     ARGB 描边颜色
     * @param thickness 描边厚度(像素语义,可浮点)
     * @param slot      盔甲槽位(决定渲染哪些部件)
     */
    public void renderArmorOutline(PoseStack pose, HumanoidModel<?> model, ResourceLocation texture,
                                   int color, float thickness, EquipmentSlot slot) {
        if (thickness <= 0f || this.outlineShader == null) {
            return;
        }
        // 盔甲在场景背景下,描边需实心
        setOutlineAlphaBoost(2.0f);
        // 顶点色乘光影发光强度（烘焙形状纹理用的 color 不变）
        int packedColor = glowTinted(0xFF000000 | (color & 0xFFFFFF));

        // 复刻 HumanoidArmorLayer.setPartVisibility:只渲染该槽位部件
        setArmorSlotVisible(model, slot);

        float scale = 1.0f + thickness * THICKNESS_SCALE * ARMOR_INFLATE_PER_THICKNESS;
        ArmorSample sample = resolveArmorOutlineSample(texture, color);
        // 世界描边两遍法(2027-01-02):第一遍只写颜色不写深度 → 本体后画覆盖所有内部
        // 薄板接缝(3D Armor 等由大量零厚度薄板拼成的模型,逐薄板壳的细边不再成网格);
        // 第二遍由 mixin RETURN 调 sealArmorOutlineDepth 只写深度,供水面/云层/光影
        // 合成正确遮挡。旧轮廓包 shader 无 OutlineDepthWrite(无 alpha 丢弃)时退回单遍。
        boolean twoPass = !isInGuiRender()
                && (sample.fallback() || this.outlineDepthWriteUniform != null);
        RenderType colorRt;
        ArmorSealRecorder recorder = null;
        if (twoPass) {
            this.armorSealRenderType = armorDepthPassRenderType(sample);
            colorRt = armorColorPassRenderType(sample);
            recorder = this.armorSealRecorder;
            recorder.reset();
        } else {
            colorRt = armorOutlineRenderType(texture, color);
        }
        VertexConsumer base = outlineBuffers.getBuffer(colorRt);
        // 3D 描边壳面剔除(2027-01-02):只发射朝向相机的壳面(背面与内部面丢弃);
        // 世界按相机空间判据、GUI 预览按正交空间判据,统一走 FrontFaceCullConsumer。
        FrontFaceCullConsumer cull = new FrontFaceCullConsumer(base, recorder, isInGuiRender());
        renderArmorShells(pose, model, cull, packedColor, scale);
        cull.finish();
        if (twoPass && recorder.count() > 0) {
            this.armorSealDepthPush = Math.max(DEFAULT_WORLD_DEPTH_PUSH, this.worldDepthPush);
            this.armorSealPending = true;
        }
        outlineBuffers.endBatch();
    }

    /**
     * 复刻 {@code HumanoidArmorLayer.setPartVisibility}:只显示该装备槽对应的盔甲部件。
     *
     * @param model 盔甲模型
     * @param slot  装备槽
     */
    private static void setArmorSlotVisible(HumanoidModel<?> model, EquipmentSlot slot) {
        model.setAllVisible(false);
        switch (slot) {
            case HEAD:
                model.head.visible = true;
                model.hat.visible = true;
                break;
            case CHEST:
                model.body.visible = true;
                model.rightArm.visible = true;
                model.leftArm.visible = true;
                break;
            case LEGS:
                model.body.visible = true;
                model.rightLeg.visible = true;
                model.leftLeg.visible = true;
                break;
            case FEET:
                model.rightLeg.visible = true;
                model.leftLeg.visible = true;
                break;
            default:
                break;
        }
    }

    /**
     * 渲染该盔甲槽位全部部件的描边壳(7 个标准 HumanoidModel 部件)。
     *
     * @param pose        实体渲染 PoseStack(已含实体变换)
     * @param model       盔甲模型
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param scale       基础放大系数
     */
    private void renderArmorShells(PoseStack pose, HumanoidModel<?> model, VertexConsumer consumer,
                                   int packedColor, float scale) {
        // 逐部件绕各自包围盒中心放大:每个 3D 盒子(头/身/臂/腿)独立膨胀,
        // 位移 = (scale-1)×盒半对角线 → 各部件描边均匀。整体绕人形中心放大会让
        // 头/手/脚等离中心远的部件描边异常粗、躯干处薄,且整块实心壳臃肿。
        // 用 part.visit 遍历:自动处理部件间的父子变换(如 head→hat)。
        boolean uniform = Config.ARMOR_UNIFORM_EXPAND.get();
        pose.pushPose();
        try {
            renderPartInflated(pose, model.head, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.hat, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.body, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.rightArm, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.leftArm, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.rightLeg, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
            renderPartInflated(pose, model.leftLeg, consumer, packedColor, scale, uniform, ARMOR_REF_DIAG);
        } finally {
            pose.popPose();
        }
    }

    /**
     * 对单个盔甲部件渲染描边壳:遍历该部件的全部 cube,每个 cube 绕<b>自身包围盒中心</b>
     * 均匀放大。这样描边贴合每个 3D 盒子的形状,单层纹理盔甲各部件轮廓清晰。
     * <p>
     * {@code part.visit} 会应用部件自身的 translateAndRotate 并递归子部件(如 head→hat),
     * 回调里拿到的是已含完整变换的 Pose。对每个 cube:把 pose 矩阵右乘
     * T(c)·S·T(-c)(c 为该 cube 包围盒中心,局部单位),再编译,随后还原矩阵。
     * <p>
     * <b>性能</b>:visit 回调是每帧每 cube 调用的热路径,复用局部 Matrix4f 临时对象
     * (而非每 cube 新建 3 个),JOML 的矩阵变换是纯计算,不保留引用 → 复用安全。
     * <p>
     * <b>固定厚度 uniform=true</b>(盔甲/鞘翅启用,{@link Config#ARMOR_UNIFORM_EXPAND}):
     * 放大壳外扩量 = (scale-1)×cube 半对角线,大 cube 描边厚、模组细分模型
     * (如永恒星光热泉石盔甲/鞘翅翼尖)小 cube 描边明显偏薄。开启后每个 cube 的
     * scale 改为<b>按自身尺寸自适应</b>:perCubeScale = 1+(scale-1)×refDiag/自身
     * 半对角线,使所有部件的表面外扩量一致(参考半对角线 refDiag 由调用方指定,
     * 取该模型主 cube 的半对角线 → 视觉与主 cube 一致,细分部分补足到相同厚度)。
     * <p>
     * <b>自定义 Cube 子类</b>(3D Armor 经 EMF CEM 注入的 EMFCube 等多小 cube 模型):
     * uniform 时改用逐面恒定 δ 外扩(见 {@link #inflateCustomCube}),避免非立方体
     * 薄板/细条自适应放大量随形状比例失衡 → 相邻 cube 外壳错位成锯齿毛刺。原版模型
     * (ModelPart.Cube 本体)行为逐值不变。
     *
     * @param pose        渲染 PoseStack(已含部件变换)
     * @param part        盔甲部件 ModelPart
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param scale       基础放大系数(1 + thickness×THICKNESS_SCALE×inflate)
     * @param uniform     true = 按 cube 尺寸自适应(等厚);false = 固定 scale(旧行为)
     * @param refDiag     均匀外扩的参考半对角线(模型单位,仅 uniform=true 时用)
     */
    private void renderPartInflated(PoseStack pose, ModelPart part, VertexConsumer consumer,
                                    int packedColor, float scale, boolean uniform, float refDiag) {
        if (part == null || !part.visible) {
            return;
        }
        Matrix4f original = new Matrix4f(); // 复用:保存/还原 cube 局部 pose
        Matrix4f transform = new Matrix4f(); // 复用:T(c)·S·T(-c) 临时
        // 自定义 cube 的逐面外扩量 δ:立方体时与通用公式的面位移逐值一致
        float faceDelta = (scale - 1.0f) * refDiag * CUBE_FACE_INFLATE_FACTOR;
        part.visit(pose, (p, path, index, cube) -> {
            if (uniform && cube.getClass() != ModelPart.Cube.class) {
                inflateCustomCube(p, cube, consumer, packedColor, faceDelta, original, transform);
            } else {
                inflateCube(p, cube, consumer, packedColor, scale, uniform, refDiag, original, transform);
            }
        });
    }

    /**
     * 普通 cube(原版/单盒模型)描边壳:绕包围盒中心按比例放大(逐 cube 自适应见
     * {@link #renderPartInflated} javadoc)。
     *
     * @param p           cube 所在 PoseStack.Pose
     * @param cube        模型 cube
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param scale       基础放大系数
     * @param uniform     true = 按 cube 尺寸自适应(等厚)
     * @param refDiag     均匀外扩的参考半对角线(模型单位)
     * @param original    复用:保存/还原 pose 矩阵
     * @param transform   复用:变换临时矩阵
     */
    private void inflateCube(PoseStack.Pose p, ModelPart.Cube cube, VertexConsumer consumer,
                             int packedColor, float scale, boolean uniform, float refDiag,
                             Matrix4f original, Matrix4f transform) {
        // cube 包围盒中心(像素单位 → 模型单位:像素/16)
        float cx = (cube.minX + cube.maxX) / 2.0f / 16.0f;
        float cy = (cube.minY + cube.maxY) / 2.0f / 16.0f;
        float cz = (cube.minZ + cube.maxZ) / 2.0f / 16.0f;
        float dx = (cube.maxX - cube.minX) / 16.0f;
        float dy = (cube.maxY - cube.minY) / 16.0f;
        float dz = (cube.maxZ - cube.minZ) / 16.0f;
        float diag = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float perCubeScale = scale;
        if (uniform && diag > 1e-4f) {
            perCubeScale = 1.0f + (scale - 1.0f) * refDiag / diag;
        }
        // 深度后推量必须盖过外扩壳朝相机方向的实际位移（世界空间，含 pose 缩放
        // 与径向 z 增益）；旧实现直接用局部位移，3D Armor CEM 部件 scale 1.3~1.4 下不够。
        raiseWorldDepthPushForShell(p, cx, cy, cz, Math.abs(dx) * 0.5f, Math.abs(dy) * 0.5f,
                Math.abs(dz) * 0.5f, perCubeScale, perCubeScale, perCubeScale, 0.01f);
        applyCubeShell(p, cube, consumer, packedColor, cx, cy, cz, perCubeScale, perCubeScale,
                perCubeScale, original, transform);
    }

    /**
     * 自定义 cube(3D Armor 经 EMF CEM 注入的 EMFCube 等多小 cube 模型)描边壳:
     * 每个面沿自身法线外扩<b>固定 δ</b>(逐轴不等比放大 sx = 1 + 2δ/extent)。
     * <p>
     * <b>为何(2027-01-01,3D Armor 毛刺)</b>:通用自适应公式让外扩按「角点对角位移 =
     * 常数」分配 —— 对非立方体薄板/细条,长轴方向位移远大于薄轴,相邻不同形状 cube 的
     * 外壳错位 → 肩甲/边缘锯齿流苏。逐面恒定 δ 让相邻共面 cube 的外壳对齐成连续偏移面;
     * 立方体 cube 时 δ = (scale-1)×refDiag/(2√3),与原版大 cube 的面外扩量逐值一致。
     *
     * @param p           cube 所在 PoseStack.Pose
     * @param cube        自定义 cube
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param delta       每面外扩量 δ(模型单位)
     * @param original    复用:保存/还原 pose 矩阵
     * @param transform   复用:变换临时矩阵
     */
    private void inflateCustomCube(PoseStack.Pose p, ModelPart.Cube cube, VertexConsumer consumer,
                                   int packedColor, float delta, Matrix4f original, Matrix4f transform) {
        float cx = (cube.minX + cube.maxX) / 2.0f / 16.0f;
        float cy = (cube.minY + cube.maxY) / 2.0f / 16.0f;
        float cz = (cube.minZ + cube.maxZ) / 2.0f / 16.0f;
        float dx = (cube.maxX - cube.minX) / 16.0f;
        float dy = (cube.maxY - cube.minY) / 16.0f;
        float dz = (cube.maxZ - cube.minZ) / 16.0f;
        float sx = axisDeltaScale(dx, delta);
        float sy = axisDeltaScale(dy, delta);
        float sz = axisDeltaScale(dz, delta);
        // 深度后推量必须盖过外扩壳朝相机方向的实际位移（世界空间，含 pose 缩放
        // 与径向 z 增益）；旧实现用局部 δ 导致 3D Armor CEM 部件 scale 1.3~1.4
        // 时推力不够 → 某些角度描边壳比本体更近，显示在本体之上（2027-01-01）。
        raiseWorldDepthPushForShell(p, cx, cy, cz, Math.abs(dx) * 0.5f, Math.abs(dy) * 0.5f,
                Math.abs(dz) * 0.5f, sx, sy, sz, 0.01f);
        applyCubeShell(p, cube, consumer, packedColor, cx, cy, cz, sx, sy, sz, original, transform);
    }

    /**
     * 按当前 pose 矩阵计算外扩壳所需的世界空间深度后推量（2027-01-01 3D Armor 表层穿帮）。
     * <p>
     * 旧实现把局部模型空间的位移直接当后推量，漏了：
     * <ul>
     *   <li>pose 矩阵缩放：EMF CEM 部件 scale（3D Armor 的 body/arm 为 1.3~1.4，嵌套会相乘）
     *       把外扩壳世界位移放大 30%+；</li>
     *   <li>径向后推的深度增益：{@code p*(1+push/|p|)} 使 z 深度只增加
     *       {@code push×(|z|/|p|)}，屏幕边缘/斜视角 cosθ 变小 → 推力打折。</li>
     * </ul>
     * 两者叠加时外扩壳仍可能比本体更近（玩家转动时角度变化 → 描边时隐时现地盖在本体上）。
     * 逐角点用 pose 变换本体/壳角点，取 {@code (Δz + margin) / cosθ} 最大值保证壳角点
     * 推到本体后方。
     *
     * @param p          cube 所在 pose（已含模型视图矩阵 = 相机相对坐标）
     * @param cx,cy,cz   包围盒中心（模型单位）
     * @param hx,hy,hz   三轴半尺寸（模型单位）
     * @param sx,sy,sz   三轴放大系数（壳 = 中心 + 偏移 × s）
     * @param margin     额外安全边距（模型单位）
     */
    private void raiseWorldDepthPushForShell(PoseStack.Pose p, float cx, float cy, float cz,
                                             float hx, float hy, float hz,
                                             float sx, float sy, float sz, float margin) {
        Matrix4f m = p.pose();
        Vector3f world = new Vector3f();
        Vector3f dir = new Vector3f();
        float required = 0f;
        for (int i = 0; i < 8; i++) {
            float ox = ((i & 1) == 0 ? 1f : -1f) * hx;
            float oy = ((i & 2) == 0 ? 1f : -1f) * hy;
            float oz = ((i & 4) == 0 ? 1f : -1f) * hz;
            // 壳顶点相对本体顶点的局部位移（中心缩放：偏移 × (s-1)）
            float dix = ox * (sx - 1.0f);
            float diy = oy * (sy - 1.0f);
            float diz = oz * (sz - 1.0f);
            // 相机空间 z 位移（看向 -Z：dz > 0 = 朝相机靠近，会挡在本体前）
            m.transformDirection(dix, diy, diz, dir);
            float dz = dir.z();
            if (dz <= 0f) {
                continue;
            }
            // 壳角点相机空间位置 → 径向后推的 z 深度增益系数 cosθ = |z|/|p|
            m.transformPosition(cx + ox + dix, cy + oy + diy, cz + oz + diz, world);
            float len = world.length();
            float cos = len > 1e-4f ? Math.abs(world.z()) / len : 1.0f;
            if (cos < 0.15f) {
                cos = 0.15f; // 极端贴脸/广角夹紧，避免后推量爆表
            }
            required = Math.max(required, (dz + margin) / cos);
        }
        if (required > 0f) {
            raiseWorldDepthPush(required);
        }
    }

    /**
     * 单轴恒定 δ 放大系数:该轴外扩 δ → scale = 1 + 2δ/extent;零厚度轴不放大(返回 1)。
     *
     * @param extent 该轴尺寸(模型单位)
     * @param delta  每面外扩量 δ(模型单位)
     * @return 该轴放大系数
     */
    private static float axisDeltaScale(float extent, float delta) {
        float abs = Math.abs(extent);
        return abs > 1e-4f ? 1.0f + 2.0f * delta / abs : 1.0f;
    }

    /**
     * 应用 T(c)·S(sx,sy,sz)·T(-c) 变换后编译 cube 发射顶点,随后还原 pose 矩阵。
     * <p>
     * 只改 `pose.pose()` 不改 `pose.normal()`：`ModelPart.Cube` 各面法线均为 ±坐标轴,
     * 对角缩放不改变其方向（仅长度,`trustedNormals` 下不重新归一化）；斜法线自定义
     * Cube 不在支持范围。
     *
     * @param p           cube 所在 PoseStack.Pose
     * @param cube        模型 cube
     * @param consumer    顶点写入目标
     * @param packedColor 描边色(ABGR 打包)
     * @param cx,cy,cz    包围盒中心(模型单位)
     * @param sx,sy,sz    逐轴放大系数
     * @param original    复用:保存/还原 pose 矩阵
     * @param transform   复用:变换临时矩阵
     */
    private static void applyCubeShell(PoseStack.Pose p, ModelPart.Cube cube, VertexConsumer consumer,
                                       int packedColor, float cx, float cy, float cz,
                                       float sx, float sy, float sz,
                                       Matrix4f original, Matrix4f transform) {
        original.set(p.pose());
        transform.identity()
                .translate(cx, cy, cz)
                .scale(sx, sy, sz)
                .translate(-cx, -cy, -cz);
        p.pose().mul(transform);
        try {
            cube.compile(p, consumer, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, packedColor);
        } finally {
            p.pose().set(original);
        }
    }

    /**
     * 三叉戟投掷物实体描边(ThrownTrident,由 {@code ThrownTridentRenderer} 直接渲染
     * TridentModel 实体模型,不经 ItemRenderer)。
     * <p>
     * 与盔甲同一套"逐 cube 绕自身包围盒中心放大壳"算法:调用方已复刻 render 的
     * Y/Z 旋转,pose 与世界对齐。材质用三叉戟实体纹理(独立纹理非 atlas)。
     */
    public void renderEntityModelOutline(PoseStack pose, ModelPart model, int color, float thickness) {
        renderEntityModelOutline(pose, model, TRIDENT_ENTITY_TEXTURE, PROJECTILE_INFLATE_PER_THICKNESS, color, thickness);
    }

    /**
     * 实体模型描边通用版(鞘翅/投掷物共用):逐 cube 绕自身包围盒中心放大壳。
     *
     * @param pose              实体渲染 PoseStack(已含实体变换与姿态)
     * @param model             实体模型根(烘焙的 ModelPart)
     * @param texture           独立纹理(非 atlas),描边着色器采样其 alpha 遮罩
     * @param inflatePerThick   每厚度放大增量
     * @param color             描边 ARGB
     * @param thickness         描边厚度(像素语义)
     */
    public void renderEntityModelOutline(PoseStack pose, ModelPart model, ResourceLocation texture,
                                         float inflatePerThick, int color, float thickness) {
        renderEntityModelOutline(pose, new ModelPart[]{model}, texture, inflatePerThick, color, thickness);
    }

    /**
     * 鞘翅穿戴描边:逐翼片绕自身包围盒中心放大壳。
     * <p>
     * <b>与盔甲视觉一致(v0.1.7 修正)</b>:鞘翅复用盔甲的放大系数
     * ({@link #ARMOR_INFLATE_PER_THICKNESS})与参考半对角线
     * ({@link #ARMOR_REF_DIAG}),均匀外扩后两者外扩像素完全相同 —— 同一个
     * armorThickness 配置统一控制盔甲与鞘翅的描边厚度(此前鞘翅独立系数导致
     * 同一配置下鞘翅明显更宽)。
     *
     * @param pose      实体渲染 PoseStack(已含实体变换与姿态)
     * @param wings     左右翼片(已 setupAnim 的 ModelPart)
     * @param color     描边 ARGB
     * @param thickness 描边厚度(像素语义,来自 armorThickness 配置)
     */
    public void renderElytraOutline(PoseStack pose, ModelPart[] wings, int color, float thickness) {
        renderEntityModelOutline(pose, wings, ELYTRA_TEXTURE, ARMOR_INFLATE_PER_THICKNESS, color, thickness,
                true, ARMOR_REF_DIAG);
    }

    /**
     * 实体模型描边通用版:逐 cube 绕自身包围盒中心放大壳(鞘翅/投掷物/BEWLR 长枪共用)。
     * 使用<b>固定放大壳</b>(不按 cube 自适应,向后兼容)。
     *
     * @param pose              实体渲染 PoseStack(已含实体变换与姿态)
     * @param models            实体模型部件(可多个,如鞘翅左右翼)
     * @param texture           独立纹理(非 atlas),描边着色器采样其 alpha 遮罩
     * @param inflatePerThick   每厚度放大增量
     * @param color             描边 ARGB
     * @param thickness         描边厚度(像素语义)
     */
    public void renderEntityModelOutline(PoseStack pose, ModelPart[] models, ResourceLocation texture,
                                         float inflatePerThick, int color, float thickness) {
        renderEntityModelOutline(pose, models, texture, inflatePerThick, color, thickness,
                false, ARMOR_REF_DIAG);
    }

    /**
     * 实体模型描边通用版(内部带均匀外扩开关)。
     *
     * @param pose              实体渲染 PoseStack(已含实体变换与姿态)
     * @param models            实体模型部件(可多个,如鞘翅左右翼)
     * @param texture           独立纹理(非 atlas),描边着色器采样其 alpha 遮罩
     * @param inflatePerThick   每厚度放大增量
     * @param color             描边 ARGB
     * @param thickness         描边厚度(像素语义)
     * @param uniform           true = 每 cube 等厚外扩(参考 refDiag);false = 固定放大壳
     * @param refDiag           均匀外扩参考半对角线(模型单位,仅 uniform=true 用)
     */
    private void renderEntityModelOutline(PoseStack pose, ModelPart[] models, ResourceLocation texture,
                                          float inflatePerThick, int color, float thickness,
                                          boolean uniform, float refDiag) {
        if (thickness <= 0f || this.outlineShader == null || models == null || models.length == 0) {
            return;
        }
        setOutlineAlphaBoost(2.0f);
        int packedColor = glowTinted(0xFF000000 | (color & 0xFFFFFF));
        float scale = 1.0f + thickness * THICKNESS_SCALE * inflatePerThick;
        RenderType diagRt = armorOutlineRenderType(texture, color);
        VertexConsumer base = outlineBuffers.getBuffer(diagRt);
        // 3D 描边壳面剔除:逐 cube 放大壳(cube.compile 提供渲染空间法线)只留朝相机面。
        FrontFaceCullConsumer cull = new FrontFaceCullConsumer(base, isInGuiRender());
        pose.pushPose();
        try {
            for (ModelPart part : models) {
                renderPartInflated(pose, part, cull, packedColor, scale, uniform, refDiag);
            }
        } finally {
            pose.popPose();
        }
        cull.finish();
        outlineBuffers.endBatch();
    }

    /**
     * 盔甲/鞘翅/投掷物描边 RenderType <b>统一入口</b>。
     * <p>
     * 无论混色开关与光影状态如何,<b>外层几何算法(renderPartInflated 逐 cube 放大壳)
     * 都是同一个</b>,本方法只负责选择"采样纹理",让不同模式下的形状保持一致:
     * <ul>
     *   <li>无光影 / 已开启 allowUnknownShaders(自定义 shader)→ 原纹理 + 自定义
     *       描边 shader(alpha boost 抬升,形状贴合纹理镂空);</li>
     *   <li>光影 fallback + 混色开(armorPixelColorGlint=true)→ 原纹理 + emissive
     *       (形状贴合纹理镂空,颜色与纹理混合);</li>
     *   <li>光影 fallback + 混色关(armorPixelColorGlint=false)→ <b>描边色形状纹理</b>
     *       (读取原纹理 alpha 遮罩,RGB=描边色)+ emissive —— 形状与混色开时
     *       <b>完全一致</b>,只是颜色为纯描边色。</li>
     * </ul>
     * 即:三种模式统一调用同一个外层算法,仅颜色来源(纹理 RGB / 纯描边色)不同。
     * <p>
     * ⚠️ <b>统一入口(AGENTS.md #3)</b>:本方法<b>只负责选择采样纹理</b>,外层几何
     * 算法(renderPartInflated 逐 cube 放大壳)恒同。不要在此为某模式单独改几何,
     * 否则各模式形状不一致(如盔甲变实心立方体)。
     *
     * @param texture 盔甲/鞘翅/投掷物基础纹理(原纹理)
     * @param color   描边 ARGB(混色关时用于烘焙形状纹理)
     */
    /** 盔甲描边采样源解析结果。 */
    private record ArmorSample(ResourceLocation texture, boolean fallback) {
    }

    RenderType armorOutlineRenderType(ResourceLocation texture, int color) {
        ArmorSample sample = resolveArmorOutlineSample(texture, color);
        if (sample.fallback()) {
            return worldEmissiveOutlineRenderType(sample.texture());
        }
        boolean worldDepth = !isInGuiRender() && this.outlineDepthWriteUniform != null;
        return armorShaderRenderType(sample.texture(), worldDepth);
    }

    /**
     * 解析盔甲描边最终采样源(单点口径,所有盔甲描边模式共用)。
     *
     * @param texture 盔甲/鞘翅/投掷物基础纹理(原纹理)
     * @param color   描边 ARGB(混色关时用于烘焙形状纹理)
     * @return 采样结果(最终采样纹理 + 是否光影 fallback 通道)
     */
    private ArmorSample resolveArmorOutlineSample(ResourceLocation texture, int color) {
        // ⚠️ 全透明纹理回退(2026-08-31 Spore 盔甲"无描边"根因):真菌感染(Spore)的
        // SporeBaseArmor.getArmorTexture 恒返回 spore:textures/entity/empty.png(全透明
        // 32×32),原版 HumanoidArmorLayer 用它渲染(隐形),Spore 玩家盔甲本体实际由
        // 自定义 CustomArmorLayer(部件渲染)绘制。描边若继续采样 empty 的 alpha → 壳整体
        // 透明不可见。几何(renderPartInflated 逐 cube 放大壳)与纹理无关,只需把采样源
        // 换成不透明的 WHITE_TEXTURE(alpha 全 1)→ 描边变为"纯几何实心壳"绕本体可见。
        // 检测结果按纹理缓存,不重复读 PNG。
        if (isFullyTransparent(texture)) {
            texture = WHITE_TEXTURE;
        }
        if (needVanillaShaderFallback()) {
            // 逐物品覆盖:强制纯色的物品即使全局开混色也走纯色形状纹理;
            // 动画色物品(虹灯/资源包 cycle)同样纯色(2026-12-05,与 3D/扁平对齐)
            // 「混色强度」= 全局混色总开关(2026-12-13):0 时本路径也纯色,
            // 否则玩家把滑条拉到 0 后盔甲/Geo 仍在混色(实机"调了也没用"根因)。
            // 混色开(armorPixelColorGlint 且混色强度>0):采样原纹理(alpha 遮罩 +
            // 颜色混合)。BUG1(2026-09-25):GPU 采样前统一做序列图首帧替换。
            if (mixStrengthQuantized() > 0 && OutlinePackMeta.armorPixelColorGlint()
                    && !ColorResolver.isSolidOutline(currentOutlinedItem())
                    && !isAnimatedColor(currentOutlinedItem())) {
                return new ArmorSample(animatedSampleTexture(texture), true);
            }
            // 混色关:优先采样"描边色形状纹理"(保留原纹理 alpha 遮罩形状,纯描边色)。
            // 动画色物品(fallbackCycle/逐物品 cycle/虹灯):烘焙色入 ShapeKey 缓存键,
            // 逐帧连续变色会按帧重读 PNG + 重烘 + 注册纹理(爆炸)→ 烘白(键恒定),
            // 颜色经顶点色传入(盔甲路径顶点色恒 packedColor,白 texel × 顶点色 =
            // 纯动画色,数学等价;与扁平路径 animated 语义对齐,2026-12-06 修
            // "cosmic 包 fallbackCycle 下盔甲描边呈内置观感")。
            // 双路径转换器(2026-12-06):Path B 收口点 —— 盔甲/鞘翅/三叉戟/投掷物/
            // Geo/BEWLR/TACZ 全部经本函数,统一由转换器决定星空帧;effect 声明时
            // 顶点色时刻流动,纹理只承担亮度图。
            // ⚠️ 动画色(虹灯/资源包 cycle)必须<b>烘白</b>(2026-12-13 回归修复):本路径
            // 顶点色恒等于 color,若把 color 也烘进纹理 → 输出 = color × color
            // (色相错、亮度平方衰减),且 color 逐帧变化 → ShapeKey 每帧不同 →
            // 每帧重读 PNG + 重烘 + 注册纹理(2026-11-08 已修的缓存爆炸回归)。
            boolean animated = isAnimatedColor(currentOutlinedItem());
            boolean starfield = OutlineEffectConverter.starfieldActive(currentOutlinedItem());
            ResourceLocation shapeTex = shapeTextureForLocation(texture,
                    starfield || animated ? 0xFFFFFFFF : color,
                    starfield ? Starfield.frame(System.currentTimeMillis()) : -1, false);
            if (shapeTex != null) {
                return new ArmorSample(shapeTex, true);
            }
            // ⚠️ 读取失败降级(2026-10-10 Hazen 平面描边根因):禁止退 WHITE_TEXTURE ——
            // alpha 全 1 会让放大壳整体不透明 = 实心平面("方形背景"事故,铁律 6.9 捕获
            // 路径已明令禁止,本路径同源加固)→ 降级为 GPU 采样原纹理
            // (animatedSampleTexture 分流:活动画绑原 location / 死注册首帧烘焙):
            // 形状仍由真实贴图 alpha 决定;颜色退化为混色(内置 emissive shader 无法
            // 屏蔽 texel.rgb,纯色语义仅在 CPU 形状纹理可用时保证)。失败原因已经
            // readTextureFrame 节流留痕,根因修复后自动回到纯色形状纹理路径。
            return new ArmorSample(animatedSampleTexture(texture), true);
        }
        // 自定义 shader:原纹理 + 描边 shader(alpha boost)。
        // ⚠️ 不开光影强制纯色(2026-10-02 用户决策,覆盖全部算法):blend 恒 0,
        // 描边 = 纯描边色(贴图只提供 alpha 形状),无视混色开关;混色仅在<b>光影
        // 兼容模式</b>依据 ARMOR_PIXEL_COLOR_GLINT 配置(见上方 fallback 分支)。
        setOutlineBlend(0.0f);
        // BUG1(2026-09-25):自定义 shader 的 GPU 采样同样统一换首帧烘焙纹理(同上)
        return new ArmorSample(animatedSampleTexture(texture), false);
    }

    /**
     * 盔甲自定义 outline 着色器 RenderType(按采样纹理缓存)。
     *
     * @param texture    采样纹理
     * @param worldDepth true = 世界单遍版(COLOR_DEPTH_WRITE + 登记深度后推);
     *                   false = 只写颜色版(GUI 预览与两遍法第一遍共用)
     * @return RenderType
     */
    private RenderType armorShaderRenderType(ResourceLocation texture, boolean worldDepth) {
        Map<ResourceLocation, RenderType> cache = worldDepth
                ? this.armorRenderTypes : this.armorGuiRenderTypes;
        RenderType type = cache.get(texture);
        if (type == null) {
            type = RenderType.create(worldDepth ? "enchanted_outlines_armor" : "enchanted_outlines_armor_gui",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(worldDepth ? RenderStateShard.COLOR_DEPTH_WRITE
                                    : RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            if (worldDepth) {
                this.worldDepthWriteTypes.add(type);
            }
            cache.put(texture, type);
        }
        return type;
    }

    /**
     * 两遍法第一遍:只写颜色(不写深度)的盔甲世界描边 RenderType。
     *
     * @param sample 采样结果
     * @return COLOR_WRITE RenderType
     */
    private RenderType armorColorPassRenderType(ArmorSample sample) {
        if (sample.fallback()) {
            return worldEmissiveColorOnlyRenderType(sample.texture());
        }
        return armorShaderRenderType(sample.texture(), false);
    }

    /**
     * 两遍法第二遍:只写深度的盔甲世界描边 RenderType。
     *
     * @param sample 采样结果
     * @return DEPTH_WRITE RenderType
     */
    private RenderType armorDepthPassRenderType(ArmorSample sample) {
        if (sample.fallback()) {
            return worldEmissiveDepthOnlyRenderType(sample.texture());
        }
        RenderType type = this.armorDepthRenderTypes.get(sample.texture());
        if (type == null) {
            type = RenderType.create("enchanted_outlines_armor_depth_only",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(sample.texture(), false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.DEPTH_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            // 登记入世界深度后推集合:第二遍回放时经 DepthPushConsumer 沿视线后推,
            // 避免与共面薄板本体 z-fighting(深度推到本体后方,本体 flush 后稳胜)。
            this.worldDepthWriteTypes.add(type);
            this.armorDepthRenderTypes.put(sample.texture(), type);
        }
        return type;
    }

    /**
     * 光影 fallback:两遍法第一遍(只写颜色,不写深度)世界描边 RenderType。
     *
     * @param texture 采样纹理
     * @return COLOR_WRITE RenderType(不入 worldDepthWriteTypes)
     */
    private RenderType worldEmissiveColorOnlyRenderType(ResourceLocation texture) {
        boolean emissive = Config.IRIS_EMISSIVE_FALLBACK.get();
        Map<ResourceLocation, RenderType> cache = emissive
                ? this.armorFallbackColorGlowTypes : this.armorFallbackColorTypes;
        RenderType type = cache.get(texture);
        if (type == null) {
            type = RenderType.create(emissive
                            ? "enchanted_outlines_world_armor_color_glow"
                            : "enchanted_outlines_world_armor_color",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(emissive
                                    ? RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_EMISSIVE_SHADER
                                    : RenderStateShard.RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.LIGHTMAP)
                            .setOverlayState(RenderStateShard.OVERLAY)
                            .createCompositeState(false));
            cache.put(texture, type);
        }
        return type;
    }

    /**
     * 光影 fallback:两遍法第二遍(只写深度)世界描边 RenderType。
     * <p>
     * 用原版 cutout 实体程序(alpha 测试丢弃透明像素 → 透明区域不写脏深度)。
     *
     * @param texture 采样纹理
     * @return DEPTH_WRITE RenderType(不入 worldDepthWriteTypes)
     */
    private RenderType worldEmissiveDepthOnlyRenderType(ResourceLocation texture) {
        RenderType type = this.armorFallbackDepthTypes.get(texture);
        if (type == null) {
            type = RenderType.create("enchanted_outlines_world_armor_depth_only",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.RENDERTYPE_ENTITY_CUTOUT_NO_CULL_SHADER)
                            .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                            .setTransparencyState(RenderStateShard.NO_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(RenderStateShard.DEPTH_WRITE)
                            .setLightmapState(RenderStateShard.LIGHTMAP)
                            .setOverlayState(RenderStateShard.OVERLAY)
                            .createCompositeState(false));
            // 同自定义 shader 深度版:登记入世界深度后推集合(避免与共面本体抢深度)。
            this.worldDepthWriteTypes.add(type);
            this.armorFallbackDepthTypes.put(texture, type);
        }
        return type;
    }

    /**
     * 检测纹理是否<b>完全透明</b>(PNG 无任何 alpha&gt;0 像素),结果按纹理缓存。
     * <p>
     * ⚠️ 与 {@link #shapeTextureForLocation} 一样用 JDK ImageIO 读取:palette+tRNS 等
     * 格式交给 JDK 展开,不做像素级 alpha 猜测。读失败按"非透明"处理(宁可描边照旧,
     * 也不因检测失败吞掉整件描边)。white.png(1×1 不透明)直接短路。
     *
     * @param texture 独立纹理(盔甲/鞘翅/投掷物/Geo 的采样源)
     * @return true = 全透明,采样其 alpha 的描边壳不可见,应回退纯几何
     */
    private boolean isFullyTransparent(ResourceLocation texture) {
        if (WHITE_TEXTURE.equals(texture)) {
            return false;
        }
        Boolean cached = this.transparentTextureCache.get(texture);
        if (cached != null) {
            return cached;
        }
        boolean result;
        try {
            // BUG1(2026-09-25):mcmeta 感知读取(ImageIO + 序列图只扫首帧)—— 动画贴图
            // 的模型 UV 空间只有单帧,透明性按首帧判断;首帧全透明而后帧有内容的动画
            // 会被判为全透明(回退纯几何壳,比描边不可见好)。
            java.awt.image.BufferedImage bi = readTextureFrame(texture);
            if (bi == null) {
                result = false; // 读失败按"非透明"处理:宁可描边照旧,不吞整件描边
            } else {
                result = true; // 先假设全透明,发现任一不透明像素即翻转
                outer:
                for (int y = 0; y < bi.getHeight(); y++) {
                    for (int x = 0; x < bi.getWidth(); x++) {
                        if (((bi.getRGB(x, y) >>> 24) & 0xFF) > 0) {
                            result = false;
                            break outer;
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            result = false;
        }
        this.transparentTextureCache.put(texture, result);
        return result;
    }

    /**
     * Geo 骨骼模型(GeckoLib / AzureLib 物品与盔甲)的<b>纯几何描边</b> RenderType。
     * <p>
     * ⚠️ 3D 骨骼模型<b>不能</b>用 2D 贴图 alpha 遮罩做描边形状:模组 3D 模型贴图常带
     * 透明/镂空区域、内部面、特殊 UV(如 2D 精灵图展开在 3D 方块上),采样其 alpha 会让
     * 描边缺块/半透明。因此 Geo 骨骼描边<b>恒为纯描边色、形状纯几何</b>(逐 cube 顶点
     * 法线外扩),采样 WHITE_TEXTURE(alpha 全 1),无视 ARMOR_PIXEL_COLOR_GLINT 混色开关。
     * <ul>
     *   <li>无光影(自定义 shader):WHITE_TEXTURE + 描边 shader,vertexColor=纯描边色;</li>
     *   <li>光影 fallback:烘焙 WHITE_TEXTURE 的"描边色形状纹理"(全 alpha 纯色)+ emissive。</li>
     * </ul>
     */
    RenderType geoOutlineRenderType(int color) {
        if (needVanillaShaderFallback()) {
            // 动画色物品:星空亮度图帧(与盔甲纯色分支同语义,Geo 纯几何壳上星图铺满)
            // ⚠️ 动画色(虹灯/cycle)同样烘白:顶点色已携带 color,再烘进纹理即
            // color × color 且逐帧爆形状纹理缓存(同 armorOutlineRenderType 注释)。
            boolean animated = isAnimatedColor(currentOutlinedItem());
            boolean starfield = OutlineEffectConverter.starfieldActive(currentOutlinedItem());
            ResourceLocation shapeTex = shapeTextureForLocation(WHITE_TEXTURE,
                    starfield || animated ? 0xFFFFFFFF : color,
                    starfield ? Starfield.frame(System.currentTimeMillis()) : -1, false);
            // 防御(2026-10-10 契约变更:读失败返回 null):WHITE 是自有 1×1 资源,
            // 读取理论不可达;真失败时原样 WHITE 恰是纯几何壳的正确语义(alpha 全 1)
            return worldEmissiveOutlineRenderType(shapeTex != null ? shapeTex : WHITE_TEXTURE);
        }
        // 2026-12-19:世界描边写深度 + 视线后推(GUI preview 保持 COLOR_WRITE)。
        boolean worldDepth = !isInGuiRender() && this.outlineDepthWriteUniform != null;
        Map<ResourceLocation, RenderType> cache = worldDepth
                ? this.geoRenderTypes : this.geoGuiRenderTypes;
        RenderType type = cache.get(WHITE_TEXTURE);
        if (type == null) {
            type = RenderType.create(worldDepth ? "enchanted_outlines_geo" : "enchanted_outlines_geo_gui",
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 1024, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(new RenderStateShard.ShaderStateShard(() -> this.activeGuiShader()))
                            .setTextureState(new RenderStateShard.TextureStateShard(WHITE_TEXTURE, false, false))
                            .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                            .setCullState(RenderStateShard.NO_CULL)
                            .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                            .setWriteMaskState(worldDepth ? RenderStateShard.COLOR_DEPTH_WRITE
                                    : RenderStateShard.COLOR_WRITE)
                            .setLightmapState(RenderStateShard.NO_LIGHTMAP)
                            .createCompositeState(false));
            if (worldDepth) {
                this.worldDepthWriteTypes.add(type);
            }
            cache.put(WHITE_TEXTURE, type);
        }
        return type;
    }


    // ==================== Geo 盔甲门面(GeoOutline 委托,mixin 接口不变) ====================

    /**
     * 检测是否 AzureLib 盔甲(门面:委托 {@link GeoOutline},HumanoidArmorLayerMixin 调用点不变)。
     *
     * @param stack 盔甲物品
     * @return true = AzureLib 盔甲(走 Geo 骨骼描边,不走原版盔甲路径)
     */
    public boolean isAzureLibArmor(ItemStack stack) {
        return this.geoOutline.isAzureLibArmor(stack);
    }

    /**
     * AzureLib 盔甲描边(门面:委托 {@link GeoOutline#renderAzureLibArmor},实现与拆分前一致)。
     *
     * @param pose      盔甲层 PoseStack
     * @param stack     盔甲物品
     * @param entity    穿戴实体
     * @param slot      盔甲槽位
     * @param color     描边 ARGB
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     * @param baseModel 父级人形模型(骨骼姿势对齐源)
     * @return true = 已绘制描边
     */
    public boolean renderAzureLibArmorOutline(PoseStack pose, ItemStack stack, LivingEntity entity,
                                              EquipmentSlot slot, int color, float thickness,
                                              HumanoidModel<?> baseModel) {
        return this.geoOutline.renderAzureLibArmor(pose, stack, entity, slot, color, thickness, baseModel);
    }

    /**
     * 检测是否 GeckoLib 盔甲(门面:委托 {@link GeoOutline},HumanoidArmorLayerMixin 调用点不变)。
     *
     * @param stack 盔甲物品
     * @return true = GeckoLib 盔甲(GeoRenderProvider.getGeoArmorRenderer 非空)
     */
    public boolean isGeckoLibArmor(ItemStack stack) {
        return this.geoOutline.isGeckoLibArmor(stack);
    }

    /**
     * GeckoLib 盔甲描边(门面:委托 {@link GeoOutline#renderGeckoLibArmor},实现与拆分前一致)。
     *
     * @param pose      盔甲层 PoseStack
     * @param stack     盔甲物品
     * @param entity    穿戴实体
     * @param slot      盔甲槽位
     * @param color     描边 ARGB
     * @param thickness 描边厚度(相对物品宽度;见 {@link Config#THICKNESS})
     * @param baseModel 父级人形模型(骨骼姿势对齐源)
     * @return true = 已绘制描边
     */
    public boolean renderGeckoLibArmorOutline(PoseStack pose, ItemStack stack, LivingEntity entity,
                                              EquipmentSlot slot, int color, float thickness,
                                              HumanoidModel<?> baseModel) {
        return this.geoOutline.renderGeckoLibArmor(pose, stack, entity, slot, color, thickness, baseModel);
    }
}
