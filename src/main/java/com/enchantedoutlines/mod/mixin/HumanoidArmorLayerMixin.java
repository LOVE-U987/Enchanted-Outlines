package com.enchantedoutlines.mod.mixin;

import com.enchantedoutlines.mod.config.Config;
import com.enchantedoutlines.mod.outline.ColorResolver;
import com.enchantedoutlines.mod.outline.OutlineRenderer;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;

import net.neoforged.neoforge.client.ClientHooks;

import com.mojang.blaze3d.vertex.PoseStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 盔甲穿戴描边钩子(穿在玩家身上的盔甲)。
 * <p>
 * 注入 {@link HumanoidArmorLayer#renderArmorPiece} 的 HEAD(每个盔甲槽位渲染一次):
 * 在本体渲染前,用同一盔甲模型的<b>绕人形几何中心放大壳</b>以描边色渲染,
 * 本体随后覆盖中心,露出外扩环。只描带附魔的盔甲部件。
 */
@Mixin(HumanoidArmorLayer.class)
public abstract class HumanoidArmorLayerMixin {

    /** render 方法遍历的盔甲槽位顺序(与原版 render 方法一致)。 */
    private static final EquipmentSlot[] ARMOR_SLOTS =
            {EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.HEAD};

    /**
     * GeckoLib 盔甲描边钩子(render 方法 HEAD)。
     * <p>
     * GeckoLib 的 HumanoidArmorLayerMixin 用 {@code @WrapWithCondition} 拦截 render 里的
     * {@code renderArmorPiece} 调用并 cancel → 12 参 renderArmorPiece HEAD 对 GeckoLib 盔甲
     * 不触发。GeckoLib 盔甲(如 Iron's Spells GenericCustomArmorRenderer)必须在这里
     * (render HEAD,本体渲染之前)遍历 4 槽位画描边:baseModel 用 getParentModel()
     * (setupAnim 后姿势正确),与 GeckoLib 本体用 copyPropertiesTo 得到的 armorModel 姿势一致。
     */
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/LivingEntity;FFFFFF)V",
            at = @At("HEAD"))
    private void enchantedoutlines$geckoLibArmorOutline(PoseStack pose, MultiBufferSource buffers, int light,
                                                        LivingEntity entity,
                                                        float limbSwing, float limbSwingAmount, float partialTick,
                                                        float ageInTicks, float netHeadYaw, float headPitch,
                                                        CallbackInfo ci) {
        if (!Config.ENABLE.get()) {
            return;
        }
        @SuppressWarnings({"rawtypes", "unchecked"})
        HumanoidModel baseModel = (HumanoidModel) ((HumanoidArmorLayer<?, ?, ?>) (Object) this).getParentModel();
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = entity.getItemBySlot(slot);
            if (stack.isEmpty() || !(stack.getItem() instanceof ArmorItem armorItem)) {
                continue;
            }
            // 与下方 12 参 renderArmorPiece HEAD 分支同款守卫:错槽(命令强穿)时不按错误槽位画壳
            if (armorItem.getEquipmentSlot() != slot) {
                continue;
            }
            if (!OutlineRenderer.INSTANCE.isGeckoLibArmor(stack)) {
                continue;
            }
            // 预览覆盖(round 2,轮廓包预览屏盔甲架):非预览 = 原路径(逐值不变)
            int color = OutlineRenderer.previewColorOrResolve(stack);
            if (color == -1) {
                continue;
            }
            float thickness = ColorResolver.armorThickness(stack);
            if (thickness <= 0f) {
                continue;
            }
            // 逐物品覆盖标记:深层混色决策经此查询 solidColorItems(每槽位更新)
            OutlineRenderer.markOutlinedItem(stack);
            try {
                OutlineRenderer.INSTANCE.renderGeckoLibArmorOutline(
                        pose, stack, entity, slot, color, thickness, baseModel);
            } catch (Throwable ignored) {
                // 描边是附加效果,失败不影响本体渲染
            } finally {
                // ⚠️ 批次闭合铁律(2026-09-25,"头顶巨大模型"根因之一):描边中途异常会把
                // 半写脏批留在共享缓冲里,下一次 endBatch 会在错误的渲染阶段/坐标系画出。
                // finally 强制 flush(空批 no-op),保证描边批次绝不跨渲染阶段滞留。
                OutlineRenderer.INSTANCE.flushOutlineBatch();
                OutlineRenderer.clearOutlinedItem();
            }
        }
    }

    /**
     * NeoForge 把 render 改为直接调用 12 参 renderArmorPiece(6 参旧重载已 @Deprecated
     * 且运行时不再被调用)。必须注入 12 参版本,否则永远不会触发:
     * (PoseStack, MultiBufferSource, LivingEntity, EquipmentSlot, int, HumanoidModel, float×6)
     */
    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;FFFFFF)V",
            at = @At("HEAD"))
    private void enchantedoutlines$armorOutline(PoseStack pose, MultiBufferSource buffers,
                                                LivingEntity entity, EquipmentSlot slot, int light,
                                                HumanoidModel<?> armorModel,
                                                float limbSwing, float limbSwingAmount, float partialTick,
                                                float ageInTicks, float netHeadYaw, float headPitch,
                                                CallbackInfo ci) {
        // 重置两遍法状态(上一次异常中途退出时不能残留待补写记录)
        OutlineRenderer.INSTANCE.cancelArmorSeal();
        if (!Config.ENABLE.get()) {
            return;
        }
        ItemStack stack = entity.getItemBySlot(slot);
        if (!(stack.getItem() instanceof ArmorItem armorItem)) {
            return;
        }
        if (armorItem.getEquipmentSlot() != slot) {
            return;
        }
        // 预览覆盖(round 2,轮廓包预览屏盔甲架):非预览 = 原路径(逐值不变)
        int color = OutlineRenderer.previewColorOrResolve(stack);
        if (color == -1) {
            return;
        }
        float thickness = ColorResolver.armorThickness(stack);
        if (thickness <= 0f) {
            return;
        }
        // ⚠️ GeckoLib 盔甲:GeckoLib 的 HumanoidArmorLayerMixin(WrapWithCondition on render)
        // 会拦截 renderArmorPiece 调用并 cancel → 正常情况下本 12 参 HEAD 不会触发;GeckoLib
        // 盔甲描边由 render 方法 HEAD 注入(enchantedoutlines$geckoLibArmorOutline)处理。这里
        // 检测并跳过,防止 GeckoLib wrap 未生效等边界情况走原版 renderArmorOutline(错位)。
        // ⚠️ markOutlinedItem 必须放在所有 early-return 之后(2027-01-01):先 mark 再
        // return 会让 CURRENT_OUTLINED_ITEM 残留到后续查询。
        if (OutlineRenderer.INSTANCE.isGeckoLibArmor(stack)) {
            return;
        }
        // ⚠️ AzureLib 盔甲:本体走 AzArmorRenderer 的 AzBone 骨骼(不走 HumanoidModel
        // 的 ModelPart),纹理也不在 ArmorMaterial.Layer 标准路径。必须走 Geo 骨骼
        // 描边,否则 renderArmorOutline 遍历 AzArmorModel 的原版 ModelPart → 画成
        // 原版盔甲轮廓,与本体错位。
        if (OutlineRenderer.INSTANCE.isAzureLibArmor(stack)) {
            // HEAD 注入发生在方法体 copyPropertiesTo 之前,armorModel 仍是默认姿势;
            // 先复制姿势,否则 renderAzureLibArmorOutline 里反射调用的 applyBaseTransformations
            // 读到 head/body 默认旋转,描边与本体错位。
            @SuppressWarnings({"rawtypes", "unchecked"})
            HumanoidModel parent = (HumanoidModel) ((HumanoidArmorLayer<?, ?, ?>) (Object) this).getParentModel();
            parent.copyPropertiesTo(armorModel);
            OutlineRenderer.markOutlinedItem(stack);
            try {
                OutlineRenderer.INSTANCE.renderAzureLibArmorOutline(
                        pose, stack, entity, slot, color, thickness, armorModel);
            } catch (Throwable ignored) {
                // 描边是附加效果:失败不影响本体渲染(原实现无 catch,异常会上抛崩溃,
                // 与其他入口统一为静默)
            } finally {
                // ⚠️ 批次闭合铁律(2026-09-25):finally 强制 flush(空批 no-op),
                // 描边批次绝不跨渲染阶段滞留
                OutlineRenderer.INSTANCE.flushOutlineBatch();
                OutlineRenderer.clearOutlinedItem();
            }
            return;
        }
        ArmorMaterial material = armorItem.getMaterial().value();
        var layers = material.layers();
        if (layers.isEmpty()) {
            return;
        }
        // ⚠️ 本体在 renderArmorPiece 方法体内(HEAD 之后)通过 NeoForge hook 替换模型与纹理,
        // 必须调用同一 hook 才能与本体 100% 一致(见 AGENTS.md 统一轮廓语义):
        //   - 模型:ClientHooks.getArmorModel → IClientItemExtensions.getGenericArmorModel
        //     → getHumanoidArmorModel。永恒星光热泉石盔甲返回带角的 ThermalSpringStoneArmorModel,
        //     直接用 HEAD 参数的原版 HumanoidArmorModel 描边会缺角/轮廓与本体不符;
        //   - 纹理:ClientHooks.getArmorTexture → Item.getArmorTexture。热泉石盔甲自定义
        //     纹理路径 textures/armor/...(非标准 textures/models/armor/),直接用
        //     layer.texture(legs) 生成不存在的路径 → 形状纹理读取失败 → 描边变实心错误轮廓。
        Model hookModel = ClientHooks.getArmorModel(entity, stack, slot, armorModel);
        HumanoidModel<?> outlineModel = hookModel instanceof HumanoidModel<?> humanoid ? humanoid : armorModel;
        // 内层 = 腿部槽(与本体 usesInnerModel 一致)
        boolean inner = slot == EquipmentSlot.LEGS;
        // 基础材质即可(描边只取 alpha 遮罩;染色 layer 形状相同);null 时回退标准路径
        ResourceLocation texture = ClientHooks.getArmorTexture(entity, stack, layers.get(0), inner, slot);
        if (texture == null) {
            texture = layers.get(0).texture(inner);
        }

        // HEAD 注入发生在方法体的 copyPropertiesTo(把父模型姿势复制到盔甲模型)之前,
        // 先手动复制姿势,否则描边壳会沿用默认姿势而与本体错位。
        // 泛型捕获问题用 raw 类型绕过(copyPropertiesTo 擦除后参数即 HumanoidModel)。
        @SuppressWarnings({"rawtypes", "unchecked"})
        HumanoidModel parent = (HumanoidModel) ((HumanoidArmorLayer<?, ?, ?>) (Object) this).getParentModel();
        parent.copyPropertiesTo(outlineModel);

        OutlineRenderer.markOutlinedItem(stack);
        try {
            OutlineRenderer.INSTANCE.renderArmorOutline(pose, outlineModel, texture, color, thickness, slot);
        } catch (Throwable t) {
            // 常驻节流诊断(2026-12-06):静默吞异常曾让"盔甲描边消失"无从定位
            OutlineRenderer.logOutlineFailure("armor", stack.getItem(), t);
            // 描边是附加效果:失败不影响本体渲染(原实现无 catch,异常会上抛崩溃,
            // 与其他入口统一为静默)
        } finally {
            // ⚠️ 批次闭合铁律(2026-09-25,"头顶巨大模型"根因之一):描边中途异常会把
            // 半写脏批留在共享缓冲里,下一次 endBatch 会在错误的渲染阶段/坐标系画出。
            // finally 强制 flush(空批 no-op),保证描边批次绝不跨渲染阶段滞留。
            OutlineRenderer.INSTANCE.flushOutlineBatch();
            OutlineRenderer.clearOutlinedItem();
        }
    }

    /**
     * 盔甲描边第二遍:本体渲染完成后只写深度(两遍法,2027-01-02)。
     * <p>
     * 第一遍(HEAD)只写颜色不写深度 → 本体后画直接把内部零厚度薄板的缝合边全部
     * 覆盖掉(只剩整体 2D 剪影);本遍(RETURN)把第一遍记录的背面壳顶点回放给
     * 只写深度的 RenderType → 只给可见的外轮廓环补深度,供后续水面/云层/光影
     * 合成正确遮挡。未走两遍法或早退时 pending=false,本方法空操作。
     */
    @Inject(method = "renderArmorPiece(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;ILnet/minecraft/client/model/HumanoidModel;FFFFFF)V",
            at = @At("RETURN"))
    private void enchantedoutlines$armorOutlineDepthSeal(PoseStack pose, MultiBufferSource buffers,
                                                         LivingEntity entity, EquipmentSlot slot, int light,
                                                         HumanoidModel<?> armorModel,
                                                         float limbSwing, float limbSwingAmount,
                                                         float partialTick, float ageInTicks,
                                                         float netHeadYaw, float headPitch, CallbackInfo ci) {
        try {
            OutlineRenderer.INSTANCE.sealArmorOutlineDepth(buffers);
        } catch (Throwable ignored) {
            // 深度补写是附加效果,失败不影响本体渲染
        }
    }

    /**
     * 原版盔甲紫光总开关(renderGlint HEAD,2026-11-01)。
     * <p>
     * 盔甲的紫光<b>不经</b> ItemRenderer 的三个 foil buffer 静态中枢:
     * vanilla {@code HumanoidArmorLayer.renderGlint} 直接
     * {@code getBuffer(RenderType.armorEntityGlint())} 第二遍渲染模型。
     * {@link Config#DISABLE_VANILLA_GLINT} 开启时整体取消该方法(盔甲本体已由
     * renderArmorPiece 正常渲染,无紫光);彩色描边由本类描边注入独立绘制,不受影响。
     * <p>
     * 覆盖边界:GeckoLib/AzureLib 盔甲的本体渲染被各自管线接管(renderArmorPiece
     * 被 cancel),其紫光不在本注入范围;注入目标只写方法名(无描述符),对给
     * renderGlint 加参的上游 patch 免疫。
     *
     * @param pose     本体 PoseStack
     * @param buffers  本体顶点缓冲源
     * @param light    本体光照
     * @param ci       注入回调(命中开关时取消原方法)
     */
    @SuppressWarnings("rawtypes")
    @Inject(method = "renderGlint", at = @At("HEAD"), cancellable = true)
    private void enchantedoutlines$noVanillaGlint(PoseStack pose, MultiBufferSource buffers, int light,
                                                  HumanoidModel armorModel, CallbackInfo ci) {
        if (Config.DISABLE_VANILLA_GLINT.get()) {
            ci.cancel();
        }
    }
}
