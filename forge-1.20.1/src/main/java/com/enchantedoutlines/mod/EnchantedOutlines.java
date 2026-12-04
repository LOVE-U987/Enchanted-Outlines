package com.enchantedoutlines.mod;

import org.slf4j.Logger;

import com.enchantedoutlines.mod.config.Config;
import com.enchantedoutlines.mod.platform.ForgePlatformSupport;
import com.enchantedoutlines.mod.platform.Platform;
import com.mojang.logging.LogUtils;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;

/**
 * 1.20.1 Forge 主入口。
 * <p>
 * Forge 1.20.1 不支持 {@code @Mod(dist=...)} 与构造参数注入,因此这里只做
 * 与端无关的工作(平台门面、配置注册);客户端专属注册在
 * {@link ForgeClientSetup} 中按 {@link Dist#CLIENT} 自动分流。
 * <p>
 * P3a 阶段尚未迁入渲染管线:着色器注册、缓存清理与描边入口在 P3b 接入。
 */
@Mod(EnchantedOutlines.MODID)
public class EnchantedOutlines {

    /** 模组 id，与 mods.toml / 资源目录保持一致。 */
    public static final String MODID = "enchanted_outlines";

    /** 全局日志器。 */
    public static final Logger LOGGER = LogUtils.getLogger();

    /**
     * Forge 模组构造器（无参：Forge 1.20.1 不支持构造参数注入）。
     */
    public EnchantedOutlines() {
        // 平台门面必须最先安装：共享源码中的资源位置构造/模组查询都依赖它。
        Platform.install(new ForgePlatformSupport());
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        FMLJavaModLoadingContext.get().getModEventBus().addListener(this::onModConfig);
        // 客户端专属注册（配置界面工厂）只在物理客户端执行；
        // ForgeClientSetup 的类加载也因此被限制在客户端。
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ForgeClientSetup.registerConfigScreen();
        }
        LOGGER.info("Enchanted Outlines (Forge 1.20.1) initialized");
    }

    /**
     * 配置加载/重载时捕获 ModConfig 引用。
     *
     * @param event Forge 配置事件
     */
    private void onModConfig(ModConfigEvent event) {
        if (event.getConfig().getSpec() == Config.SPEC) {
            Config.MOD_CONFIG = event.getConfig();
            Config.invalidateCache();
        }
    }
}
