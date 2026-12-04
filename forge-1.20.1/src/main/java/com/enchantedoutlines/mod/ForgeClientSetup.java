package com.enchantedoutlines.mod;

import java.io.IOException;

import com.enchantedoutlines.mod.config.EnchantedConfigScreen;
import com.enchantedoutlines.mod.outline.OutlineColorEvent;
import com.enchantedoutlines.mod.outline.OutlineRenderer;
import com.enchantedoutlines.mod.outline.OutlineResources;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * 1.20.1 Forge 客户端专属注册。
 * <p>
 * Forge 1.20.1 没有 {@code @Mod(dist = Dist.CLIENT)}，客户端注册拆到本类，
 * 并由 {@link Mod.EventBusSubscriber} 的 {@code value = Dist.CLIENT} 限定：
 * 专用服务端不会加载本类，也不会解析其引用的客户端类型。
 */
@Mod.EventBusSubscriber(modid = EnchantedOutlines.MODID,
        bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ForgeClientSetup {

    private ForgeClientSetup() {
    }

    /**
     * 把自定义配置界面挂到 Mod 列表的「配置」按钮上。
     * <p>
     * 必须在模组构造阶段调用；本方法由主类在确认物理客户端后触发。
     */
    public static void registerConfigScreen() {
        ModLoadingContext.get().registerExtensionPoint(
                ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory(
                        (minecraft, parent) -> new EnchantedConfigScreen(parent)));
    }

    /**
     * 客户端启动：触发扩展注册事件（供其他模组注册描边规则）。
     *
     * @param event Forge 客户端初始化事件
     */
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        OutlineColorEvent.fire();
        MinecraftForge.EVENT_BUS.addListener(ForgeClientSetup::onLevelLoad);
        MinecraftForge.EVENT_BUS.addListener(ForgeClientSetup::onLoggingOut);
    }

    /**
     * 注册描边核心着色器（1.20.1 的 {@link ShaderInstance} 第二参是字符串 id）。
     *
     * @param event Forge 着色器注册事件（MOD 总线）
     */
    @SubscribeEvent
    public static void onRegisterShaders(RegisterShadersEvent event) {
        try {
            ShaderInstance shader = new ShaderInstance(
                    event.getResourceProvider(),
                    EnchantedOutlines.MODID + ":outline",
                    DefaultVertexFormat.NEW_ENTITY);
            event.registerShader(shader, OutlineRenderer.INSTANCE::setOutlineShader);
        } catch (IOException e) {
            EnchantedOutlines.LOGGER.error("Failed to load the outline shader; outlines are disabled.", e);
        }
    }

    /**
     * 进入世界时清空渲染缓存，避免跨会话残留旧资源引用。
     *
     * @param event 世界加载事件（游戏总线）
     */
    private static void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel().isClientSide()) {
            OutlineRenderer.INSTANCE.invalidateCaches();
        }
    }

    /**
     * 离开服务器回主菜单时清空渲染缓存。
     *
     * @param event 客户端断开事件（游戏总线）
     */
    private static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        OutlineRenderer.INSTANCE.invalidateCaches();
    }

    /**
     * 注册资源包轮廓定义加载器。
     *
     * @param event 客户端 reload listener 注册事件（MOD 总线）
     */
    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(OutlineResources.create());
    }
}
