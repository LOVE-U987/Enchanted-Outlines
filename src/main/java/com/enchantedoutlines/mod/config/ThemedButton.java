package com.enchantedoutlines.mod.config;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * 主题化按钮(2026-12-06 round 2「统一按钮配色」):深海暗底 + 琥珀金统一四态,
 * 替换配置相关界面的原版灰按钮。
 * <ul>
 *   <li>常规:暗底 + 灰字 + 暗边;</li>
 *   <li>悬停:边框与文字转琥珀金;</li>
 *   <li>primary(主操作):恒金边金字(应用/完成等);</li>
 *   <li>禁用:文字与边框降灰。</li>
 * </ul>
 * 用法:{@code addRenderableWidget(ThemedButton.themed(text, onPress).bounds(x, y, w, h));}
 */
public class ThemedButton extends Button {

    private static final int BG = 0xFF10141A;
    private static final int BG_HOVER = 0xFF171D26;
    private static final int BORDER = 0xFF35424E;
    private static final int BORDER_DISABLED = 0xFF1F262E;
    private static final int TEXT = 0xFF9AA7B4;
    private static final int TEXT_DISABLED = 0xFF57606B;
    private static final int ACCENT = 0xFFE0A54F;

    /** true = 主操作样式(恒金边金字,如 应用/完成)。 */
    private final boolean primary;

    private ThemedButton(int x, int y, int w, int h, Component message, OnPress onPress, boolean primary) {
        super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        this.primary = primary;
    }

    /** 常规按钮(悬停转金)。 */
    public static ThemedButton themed(Component message, OnPress onPress) {
        return new ThemedButton(0, 0, 150, 20, message, onPress, false);
    }

    /** 主操作按钮(恒金边金字)。 */
    public static ThemedButton primary(Component message, OnPress onPress) {
        return new ThemedButton(0, 0, 150, 20, message, onPress, true);
    }

    /** 链式定位(模拟 Button.builder(...).bounds(...))。 */
    public ThemedButton bounds(int x, int y, int w, int h) {
        setX(x);
        setY(y);
        setWidth(w);
        setHeight(h);
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        boolean hover = this.isHovered() && this.active;
        gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(),
                hover ? BG_HOVER : BG);
        gui.renderOutline(getX(), getY(), getWidth(), getHeight(),
                !this.active ? BORDER_DISABLED : (this.primary || hover ? ACCENT : BORDER));
        int text = !this.active ? TEXT_DISABLED : (this.primary || hover ? ACCENT : TEXT);
        gui.drawCenteredString(Minecraft.getInstance().font, getMessage(),
                getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, text);
    }

    @Override
    public void updateWidgetNarration(NarrationElementOutput narration) {
        narration.add(NarratedElementType.TITLE, this.createNarrationMessage());
    }
}
