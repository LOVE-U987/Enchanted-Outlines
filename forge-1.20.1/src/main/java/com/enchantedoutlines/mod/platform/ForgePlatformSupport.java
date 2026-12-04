package com.enchantedoutlines.mod.platform;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.ModList;

/**
 * 1.20.1 Forge 平台实现：用 1.20.1 的资源位置构造器与 Forge 的模组列表。
 * <p>
 * 与 1.21.1 的 {@code NeoForgePlatformSupport} 实现同一契约，差异仅在被委托的 API。
 */
public final class ForgePlatformSupport implements Platform.Support {

    /**
     * 构造带命名空间的资源位置（1.20.1 只有公开构造器，没有 {@code tryBuild} 静态工厂）。
     * <p>
     * ⚠️ 1.20.1 的 {@code ResourceLocation} 构造器不校验命名空间/路径合法性
     * （非法字符会在后续资源访问时报错而非此处），与 1.21.1 {@code tryBuild}
     * 返回 null 的语义不同；调用方均为本模组自有常量路径，无非法输入风险。
     *
     * @param namespace 命名空间
     * @param path 路径
     * @return 资源位置
     */
    @Override
    public ResourceLocation id(String namespace, String path) {
        return new ResourceLocation(namespace, path);
    }

    /**
     * 构造 {@code minecraft} 命名空间下的资源位置。
     *
     * @param path 路径
     * @return 资源位置
     */
    @Override
    public ResourceLocation vanilla(String path) {
        return new ResourceLocation("minecraft", path);
    }

    /**
     * 解析字符串形式的资源位置。
     *
     * @param value 待解析字符串
     * @return 解析结果；非法输入返回 null
     */
    @Override
    public ResourceLocation tryParse(String value) {
        return ResourceLocation.tryParse(value);
    }

    /**
     * 查询模组是否已加载。
     *
     * @param modId 模组 id
     * @return true = 已加载
     */
    @Override
    public boolean isModLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }
}
