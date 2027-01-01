package com.enchantedoutlines.mod;

import java.io.IOException;

import com.enchantedoutlines.mod.config.EnchantedConfigScreen;
import com.enchantedoutlines.mod.outline.OutlineColorEvent;
import com.enchantedoutlines.mod.outline.OutlinePackManager;
import com.enchantedoutlines.mod.outline.OutlineRenderer;
import com.enchantedoutlines.mod.outline.OutlineResources;
import com.enchantedoutlines.mod.platform.Platform;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;

import net.minecraft.client.renderer.ShaderInstance;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.level.LevelEvent;



/**
 * 客户端入口:把自定义配置界面挂到 Mod 列表的「配置」按钮上,
 * 注册描边核心着色器,并在客户端启动时触发扩展注册事件。
 */
@Mod(value = EnchantedOutlines.MODID, dist = Dist.CLIENT)
public class EnchantedOutlinesClient {

    /** 描边着色器资源路径（命名空间由 {@link EnchantedOutlines#MODID} 提供）。 */
    private static final String OUTLINE_SHADER_PATH = "outline";

    public EnchantedOutlinesClient(IEventBus modEventBus, ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class,
                (modContainer, parentScreen) -> new EnchantedConfigScreen(parentScreen));
        modEventBus.addListener(this::onRegisterShaders);
        modEventBus.addListener(this::onClientSetup);
        modEventBus.addListener(this::onRegisterReloadListeners);
        // 轮廓包(v0.3.1):outlinepacks/ 目录注入为隐藏 vanilla 资源包,
        // 选中状态由 OutlinePackManager.syncSelection 管理
        modEventBus.addListener(this::onAddPackFinders);
        // 进出服务器/世界时清空渲染缓存(issue #1:多人"退出后重进渲染错误"根因是缓存
        // 引用已失效资源;单人世界靠资源重载才清缓存,服务器直连无重载 → 事件兜底)。
        // LevelEvent/ClientPlayerNetworkEvent 都是 NeoForge 游戏总线事件,不能挂 MOD 总线。
        NeoForge.EVENT_BUS.addListener(this::onLevelLoad);
        // 轮廓包选中状态启动首帧同步(见 OutlinePackManager#syncSelection)
        NeoForge.EVENT_BUS.addListener(this::onClientTick);
        // 整个 Screen 渲染窗口标记为 GUI(2027-01-01):背包角色小人预览等 GUI 实体渲染
        // 不经 GuiGraphics.renderItem,没有标记时 1.0.0 会走世界描边写深度(GUI 坐标下
        // 深度后推≈0)→ 外扩壳挡住盔甲本体成实心色块。Pre/Post 成对出现,计数式嵌套。
        NeoForge.EVENT_BUS.addListener(true, ScreenEvent.Render.Pre.class, this::onScreenRenderPre);
        NeoForge.EVENT_BUS.addListener(this::onScreenRenderPost);
    }

    /**
     * Screen 渲染开始(GUI 屏幕空间渲染):置 GUI 标记。
     *
     * @param event NeoForge ScreenEvent.Render.Pre(含容器屏/普通屏/GUI 层)
     */
    private void onScreenRenderPre(ScreenEvent.Render.Pre event) {
        OutlineRenderer.markGuiRender(true);
    }

    /**
     * Screen 渲染结束:恢复 GUI 标记(嵌套计数 -1)。
     *
     * @param event NeoForge ScreenEvent.Render.Post
     */
    private void onScreenRenderPost(ScreenEvent.Render.Post event) {
        OutlineRenderer.markGuiRender(false);
    }

    /**
     * 核心着色器注册。F3+T 资源重载时会重新触发,onLoaded 回调把新实例写回渲染器
     * (自定义 RenderType 用 Supplier 引用着色器,自动跟随新实例,无需重建)。
     */
    private void onRegisterShaders(RegisterShadersEvent event) {
        try {
            ShaderInstance shader = new ShaderInstance(
                    event.getResourceProvider(),
                    Platform.id(EnchantedOutlines.MODID, OUTLINE_SHADER_PATH),
                    DefaultVertexFormat.NEW_ENTITY);
            event.registerShader(shader, OutlineRenderer.INSTANCE::setOutlineShader);
        } catch (IOException e) {
            EnchantedOutlines.LOGGER.error("Failed to load the outline shader; outlines are disabled.", e);
        }
        // 预览着色器热加载槽位:资源重载会 close 全部静态 Program(评审 #2),
        // 预览屏下次打开时重新热编译,避免引用已释放的 GL 程序。
        OutlineRenderer.INSTANCE.closePreviewShader();
    }

    /** 客户端启动:触发扩展注册事件(供其他模组注册描边规则)。 */
    private void onClientSetup(FMLClientSetupEvent event) {
        OutlineColorEvent.fire();
    }

    /**
     * 注册资源包轮廓定义加载器。
     * <p>
     * 资源包加载/切换(F3+T、服务器推送资源包)时自动重扫
     * {@code assets/enchanted_outlines/outlines/} 下的逐物品定义,供
     * ColorResolver 查询(资源包定义优先级见 OutlineResources/ColorResolver)。
     *
     * @param event 客户端 reload listener 注册事件(MOD 总线,Minecraft 构造期间触发)
     */
    private void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(OutlineResources.create());
    }

    /**
     * 客户端世界加载(进单人/服务器)时清空渲染缓存。
     * <p>
     * 服务器推送资源包时的资源重载已由 {@link #onRegisterShaders} 清理;但<b>无资源包</b>
     * 的服务器直连不触发重载,此前会话残留的缓存(形状纹理/RenderType)可能引用旧资源 →
     * 进入新世界前统一清空,保证每次进世界都是干净状态。
     */
    private void onLevelLoad(LevelEvent.Load event) {
        if (event.getLevel().isClientSide()) {
            OutlineRenderer.INSTANCE.invalidateCaches();
        }
    }

    /** 启动首帧一次性同步:把配置里的轮廓包选中状态注入仓库(仅实际变更时才重载)。 */
    private boolean initialPackSyncDone = false;

    private void onClientTick(ClientTickEvent.Post event) {
        if (!initialPackSyncDone) {
            initialPackSyncDone = true;
            OutlinePackManager.syncSelection();
        }
    }

    /**
     * 轮廓包发现(v0.3.1):outlinepacks/ 子目录注入为隐藏 vanilla 资源包。
     * <p>
     * 事件在客户端资源仓库每次 reload 时触发(启动、reloadResourcePacks);
     * 只处理客户端资源类型。
     *
     * @param event 资源包发现事件(MOD 总线)
     */
    private void onAddPackFinders(AddPackFindersEvent event) {
        OutlinePackManager.onAddPackFinders(event);
    }

    /**
     * NeoForge 游戏事件(非 MOD 总线):离开服务器时清空渲染缓存。
     * <p>
     * 与 {@link #onLevelLoad} 互补:从服务器断开回主菜单时立刻清理,避免缓存跨越
     * 会话残留(尤其服务器资源包在退出后仍缓存于客户端)。
     */
    @EventBusSubscriber(modid = EnchantedOutlines.MODID, value = Dist.CLIENT)
    public static final class ClientEvents {

        @SubscribeEvent
        public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
            OutlineRenderer.INSTANCE.invalidateCaches();
        }
    }
}
