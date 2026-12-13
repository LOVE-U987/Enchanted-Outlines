package com.enchantedoutlines.mod.mixin;

import com.enchantedoutlines.mod.config.Config;
import com.enchantedoutlines.mod.outline.ColorResolver;
import com.enchantedoutlines.mod.outline.OutlineRenderer;
import com.enchantedoutlines.mod.outline.PlatformCompat;
import com.enchantedoutlines.mod.outline.SodiumCompat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * GUI 物品描边钩子。
 * <p>
 * 注入 {@link GuiGraphics} 私有 7 参 {@code renderItem} 的 HEAD——这是所有公开
 * renderItem 重载(含快捷栏 HUD、背包、容器界面)的唯一漏斗。描边 pass 在物品本体
 * 之前写入同一个 BufferSource,flush 时先绘制 → 描边垫底、物品覆盖中心,露出外扩环。
 * <p>
 * 跳过:总开关关闭、物品为空、无附魔、entity == null(renderFakeItem / JEI 幽灵)、
 * BEWLR 自定义渲染物品(盾牌、钓鱼竿等,占位模型无形状)。
 */
@Mixin(GuiGraphics.class)
public abstract class GuiGraphicsMixin {

    /** 复刻 ItemRenderer.render 在 GUI 下对特殊物品的模型替换(与 ItemRenderer 同源)。 */
    private static final ModelResourceLocation TRIDENT_MODEL =
            ModelResourceLocation.inventory(ResourceLocation.withDefaultNamespace("trident"));
    private static final ModelResourceLocation SPYGLASS_MODEL =
            ModelResourceLocation.inventory(ResourceLocation.withDefaultNamespace("spyglass"));

    @Inject(method = "renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;IIII)V",
            at = @At("HEAD"))
    private void enchantedoutlines$renderOutline(LivingEntity entity, Level level, ItemStack stack,
                                                 int x, int y, int seed, int quadSize, CallbackInfo ci) {
        // 空物品直接跳过:方法体 if(!isEmpty) 不会执行本体渲染,标记若在此设立将无人恢复
        // (WrapOperation 恢复点不触发 → 异常滞留)。
        if (stack.isEmpty()) {
            return;
        }
        // 预览窗口放行(round 2 修复:主菜单 player/level 为 null 时预览无轮廓):
        // 轮廓包预览屏的 renderItem 无实体上下文,与 JEI 幽灵同款 entity==null;
        // 预览标记在位时放行(getModel 对 null entity/level 与 renderFakeItem 同路径)。
        // 非预览的 entity==null(JEI 幽灵等)仍跳过,行为不变。
        if (entity == null && !OutlineRenderer.isPreviewRender()) {
            return;
        }
        // Sodium 动画纹理兼容(2026-10-25):附魔物品精灵标记 active,防"仅动画可见纹理"
        // 优化冻结附魔物品动画。独立于描边总开关(冻结与描边无关),内部自行做门禁。
        SodiumCompat.markStackSprites(stack, level, entity, seed);
        // ⚠️ GUI 屏幕空间渲染标记(HEAD 设 true / 下方 WrapOperation 的 finally 恢复):
        // 背包/容器/快捷栏等物品图标是 2D 屏幕绘制,不经 Iris 光影 —— 期间
        // needVanillaShaderFallback() 必须恒 false(自定义 shader),否则开光影时扁平/Geo/
        // BEWLR 物品轮廓会错误 fallback 到世界专用 emissive RenderType → 颜色变淡灰
        // (2026-08-31 事故,方块走 handOutlineRenderType 恒自定义不受影响,所以"物品灰、方块正常")。
        OutlineRenderer.markGuiRender(true);
        // 逐物品覆盖标记:深层混色决策(mix/纯白判定)经此查询 solidColorItems
        OutlineRenderer.markOutlinedItem(stack);
        try {
            GuiGraphics self = (GuiGraphics) (Object) this;
            renderOutlineInner(self, entity, level, stack, x, y, seed, quadSize);
        } catch (Throwable ignored) {
            // 描边是附加效果,任何异常都静默忽略(同时保证不打断方法体 → RETURN 恢复 GUI 标记)
        } finally {
            // ⚠️ 批次闭合铁律(2026-09-25,"头顶巨大模型"根因之一):描边中途异常会把
            // 半写脏批留在共享缓冲里,下一次 endBatch 会在错误的渲染阶段/坐标系画出。
            // finally 强制 flush(空批 no-op),保证描边批次绝不跨渲染阶段滞留。
            OutlineRenderer.INSTANCE.flushOutlineBatch();
            OutlineRenderer.clearOutlinedItem();
        }
    }

    /**
     * GUI 下特殊物品的模型替换(与 ItemRenderer.render 同源):三叉戟/望远镜用完整
     * 模型,盾牌是 BEWLR 用近似盒模型(2026-12-06 拆出自 renderOutlineInner,方法长度门禁)。
     */
    private static BakedModel specialGuiModel(ItemStack stack, BakedModel model, ItemRenderer itemRenderer) {
        if (stack.is(Items.TRIDENT)) {
            return itemRenderer.getItemModelShaper().getModelManager().getModel(TRIDENT_MODEL);
        }
        if (stack.is(Items.SPYGLASS)) {
            return itemRenderer.getItemModelShaper().getModelManager().getModel(SPYGLASS_MODEL);
        }
        if (stack.is(Items.SHIELD)) {
            // 传当前解析出的模型 transforms(GUI 下 blocking/non-blocking 同用 gui display,无差异)
            return OutlineRenderer.INSTANCE.shieldModel(model.getTransforms());
        }
        return model;
    }

    /** GUI 描边主体(异常由调用方兜底;entity 门禁已由 HEAD 注入判定,此处不再重复)。 */
    private static void renderOutlineInner(GuiGraphics self, LivingEntity entity, Level level, ItemStack stack,
                                           int x, int y, int seed, int quadSize) {
        if (stack.isEmpty() || !Config.ENABLE.get()) {
            return;
        }
        // 预览覆盖(2026-12-06,轮廓包内置卡实时预览):预览窗口内用覆盖色
        // (预览物品未附魔,正常取色会返回 -1);非预览 = 原路径。
        int color = OutlineRenderer.previewColorOrResolve(stack);
        if (color == -1) {
            return;
        }
        ItemRenderer itemRenderer = Minecraft.getInstance().getItemRenderer();
        BakedModel model = itemRenderer.getModel(stack, level, entity, seed);
        // 平台全自定义渲染物品(2026-11-08, issue #4):GUI 本体同样由平台 cancel 后自绘,
        // 占位模型无几何意义 → 跳过描边(宁可无描边,不画错位描边)。
        if (PlatformCompat.hasDynamicRenderer(stack)) {
            return;
        }
        // 平台渲染期模型替换探测(2026-11-08, issue #4):镜像本体 ItemRenderer.render 的
        // @ModifyVariable 解析 —— GUI 下平台通常 pass(无变化);若有模组对 GUI 提交专用
        // 模型,描边与本体保持一致。
        model = PlatformCompat.resolveRenderModel(stack, ItemDisplayContext.GUI, model);
        float thickness = ColorResolver.thickness(stack);
        if (thickness <= 0f) {
            return;
        }
        model = specialGuiModel(stack, model, itemRenderer);
        // ⚠️ 先取 GUI 视角子模型(2026-08-09 XIM 资源包兼容):资源包可用
        // neoforge:separate_transforms loader 把物品拆成多视角子模型(灾变武器 GUI = 2D
        // 平面 item/generated,手持 = 3D builtin/entity base)。本体 GuiGraphics.renderItem
        // → ItemRenderer.render 渲染前就是 model.applyTransform(GUI) 按视角选子模型,描边
        // 必须拿同一子模型:否则 getQuads() 取到 base(空几何)无描边、isCustomRenderer()
        // 恒 false 不走 BEWLR 分支。用临时 PoseStack 只取子模型(display 变换由
        // renderOutline 内部基于子模型 getTransforms() 应用,与本体 applyTransform 一致);
        // 对普通 BakedModel applyTransform 默认返回 this,行为不变。
        {
            BakedModel guiSub = model.applyTransform(ItemDisplayContext.GUI, new PoseStack(), false);
            model = guiSub;
        }
        if (model.isCustomRenderer()) {
            // BEWLR 物品(GUI,如永恒星光月弧长枪):本体在 ItemRenderer.render 内被替换成
            // 平面 inventory 模型渲染,描边用同一模型才能与物品图标本体对齐
            // (见 OutlineRenderer.inventoryModelFor)。无平面变体(如灾变武器,本体 GUI
            // 由 BEWLR 3D 渲染)→ 用 renderBewlrEntityOutline 反射模型做放大壳。
            // ⚠️ 有平面变体时必须用平面描边(bewlr3dPrefer 已废弃):本体 GUI 是平面
            // 模型,3D 放大壳套上去必然错位(2026-08-09 长枪背包错位根因)。
            BakedModel inventoryModel = OutlineRenderer.INSTANCE.inventoryModelFor(stack);
            if (inventoryModel == null) {
                PoseStack pose = self.pose();
                pose.pushPose();
                try {
                    // 复刻 renderOutline 的 GUI 3D 变换链(x/y 格中心 + scale + GUI display)
                    pose.translate(x + 8, y + 8, 150 + quadSize);
                    pose.scale(16.0F, -16.0F, 16.0F);
                    model.getTransforms().getTransform(ItemDisplayContext.GUI).apply(false, pose);
                    pose.translate(-0.5F, -0.5F, -0.5F);
                    if (!OutlineRenderer.INSTANCE.renderBewlrEntityOutline(
                            stack, pose, ItemDisplayContext.GUI, color, thickness)) {
                        return;
                    }
                } finally {
                    pose.popPose();
                }
                return; // 已画完放大壳
            }
            model = inventoryModel;
        }

        OutlineRenderer.INSTANCE.renderOutline(
                self.pose(), model, x, y, quadSize, color, thickness);
    }

    /**
     * 恢复 GUI 渲染标记(包住方法体内的 {@code ItemRenderer.render} 调用)。
     * <p>
     * 旧实现用 RETURN 注入恢复标记,但 {@code GuiGraphics.renderItem} 方法体自带
     * try/catch(Throwable) → 包装 ReportedException 重抛:本体渲染一旦异常,RETURN
     * 不执行,IN_GUI_RENDER 永久滞留 true → 之后 needVanillaShaderFallback() 恒 false,
     * 开光影用户的世界描边整体失效(直到下次 GUI 正常渲染)。改用 MixinExtras
     * WrapOperation 包住本体渲染调用,finally 恢复对异常路径全覆盖。
     */
    @WrapOperation(method = "renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;IIII)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;render(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;ZLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IILnet/minecraft/client/resources/model/BakedModel;)V"))
    private void enchantedoutlines$restoreGuiFlag(ItemRenderer instance, ItemStack stack, ItemDisplayContext context,
                                                  boolean leftHand, PoseStack pose, MultiBufferSource buffers,
                                                  int light, int overlay, BakedModel model,
                                                  Operation<Void> original) {
        try {
            original.call(instance, stack, context, leftHand, pose, buffers, light, overlay, model);
        } finally {
            OutlineRenderer.markGuiRender(false);
        }
    }
}
