package com.enchantedoutlines.mod.config;

import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * 主题化拨动开关(布尔配置行专用):左侧「开启/关闭」文案 + 右侧拨动轨道与滑块。
 * <p>
 * 相对 {@link ThemedCycleButton} 的循环按钮,开关状态由颜色与滑块位置双重区分:
 * 开启 = 琥珀金边框/文字/轨道,滑块在右;关闭 = 暗灰边框/文字/轨道,滑块在左;
 * 禁用(依赖项未满足)时整体降灰。
 */
public class ThemedToggle extends AbstractWidget {

    private static final int BG = 0xFF10141A;
    private static final int BG_HOVER = 0xFF171D26;
    private static final int BORDER = 0xFF35424E;
    private static final int BORDER_DISABLED = 0xFF1F262E;
    private static final int TEXT_OFF = 0xFF9AA7B4;
    private static final int TEXT_DISABLED = 0xFF57606B;
    private static final int ACCENT = 0xFFE0A54F;
    private static final int TRACK_ON = 0xFFE0A54F;
    private static final int TRACK_OFF = 0xFF232A33;
    private static final int KNOB_ON = 0xFF10141A;
    private static final int KNOB_OFF = 0xFF6E7682;
    /** 轨道尺寸(像素)。 */
    private static final int TRACK_W = 32;
    private static final int TRACK_H = 12;
    /** 滑块边长(像素)。 */
    private static final int KNOB = 8;

    private boolean value;
    private final Component labelOn;
    private final Component labelOff;
    private final Consumer<Boolean> onChange;

    /**
     * @param x       控件左上角 x
     * @param y       控件左上角 y
     * @param w       控件宽度
     * @param h       控件高度
     * @param value   初始状态(true = 开启)
     * @param labelOn 开启态文案
     * @param labelOff 关闭态文案
     * @param onChange 状态切换回调(点击后触发,接收新状态)
     */
    public ThemedToggle(int x, int y, int w, int h, boolean value,
                        Component labelOn, Component labelOff, Consumer<Boolean> onChange) {
        super(x, y, w, h, Component.empty());
        this.value = value;
        this.labelOn = labelOn;
        this.labelOff = labelOff;
        this.onChange = onChange;
    }

    /** 当前状态。 */
    public boolean getValue() {
        return this.value;
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        boolean enabled = this.active;
        boolean hover = this.isHovered() && enabled;
        int border = !enabled ? BORDER_DISABLED : (this.value || hover ? ACCENT : BORDER);
        gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), hover ? BG_HOVER : BG);
        gui.renderOutline(getX(), getY(), getWidth(), getHeight(), border);
        int textColor = !enabled ? TEXT_DISABLED : (this.value ? ACCENT : TEXT_OFF);
        int textY = getY() + (getHeight() - 8) / 2;
        gui.drawString(Minecraft.getInstance().font, this.value ? this.labelOn : this.labelOff,
                getX() + 8, textY, textColor);
        // 拨动轨道(右侧) + 滑块(开启靠右、关闭靠左)
        int trackX = getX() + getWidth() - TRACK_W - 8;
        int trackY = getY() + (getHeight() - TRACK_H) / 2;
        int track = !enabled ? BORDER_DISABLED : (this.value ? TRACK_ON : TRACK_OFF);
        gui.fill(trackX, trackY, trackX + TRACK_W, trackY + TRACK_H, track);
        int knobX = this.value ? trackX + TRACK_W - KNOB - 2 : trackX + 2;
        int knobY = trackY + (TRACK_H - KNOB) / 2;
        int knob = !enabled ? TEXT_DISABLED : (this.value ? KNOB_ON : KNOB_OFF);
        gui.fill(knobX, knobY, knobX + KNOB, knobY + KNOB, knob);
    }

    @Override
    public void onClick(double mouseX, double mouseY, int button) {
        this.value = !this.value;
        this.onChange.accept(this.value);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narration) {
        narration.add(NarratedElementType.TITLE, this.value ? this.labelOn : this.labelOff);
    }
}
