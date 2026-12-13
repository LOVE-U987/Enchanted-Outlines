package com.enchantedoutlines.mod.config;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

/**
 * 主题化循环选择按钮(2026-12-06 round 2「统一按钮配色」):替代原版 CycleButton
 * 的开关/枚举行控件 —— 深海暗底 + 琥珀金,点击循环取值,当前值居中显示,
 * 两侧箭头提示可循环。布尔开关(开启/关闭)与多附魔取色(最高等级优先/列表首个
 * 优先)使用。
 *
 * @param <T> 取值类型(Boolean 开关 / String 枚举)
 */
public class ThemedCycleButton<T> extends AbstractWidget {

    private static final int BG = 0xFF10141A;
    private static final int BG_HOVER = 0xFF171D26;
    private static final int BORDER = 0xFF35424E;
    private static final int TEXT = 0xFF9AA7B4;
    private static final int ACCENT = 0xFFE0A54F;

    private final List<T> values;
    private final Function<T, Component> formatter;
    private final Consumer<T> onChange;
    private int index;

    /**
     * @param values       可选值(顺序 = 循环顺序)
     * @param initialIndex 初始下标
     * @param formatter    值 → 显示文案
     * @param onChange     值变更回调(点击循环时触发)
     */
    public ThemedCycleButton(int x, int y, int w, int h, List<T> values, int initialIndex,
                             Function<T, Component> formatter, Consumer<T> onChange) {
        super(x, y, w, h, Component.empty());
        this.values = List.copyOf(values);
        this.index = Math.max(0, Math.min(initialIndex, this.values.size() - 1));
        this.formatter = formatter;
        this.onChange = onChange;
    }

    /** 当前值。 */
    public T getValue() {
        return this.values.get(this.index);
    }

    @Override
    protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        boolean hover = this.isHovered() && this.active;
        gui.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), hover ? BG_HOVER : BG);
        gui.renderOutline(getX(), getY(), getWidth(), getHeight(), hover ? ACCENT : BORDER);
        int textY = getY() + (getHeight() - 8) / 2;
        gui.drawCenteredString(Minecraft.getInstance().font, "<", getX() + 8, textY, hover ? ACCENT : TEXT);
        gui.drawCenteredString(Minecraft.getInstance().font, ">", getX() + getWidth() - 8, textY,
                hover ? ACCENT : TEXT);
        gui.drawCenteredString(Minecraft.getInstance().font, this.formatter.apply(this.values.get(this.index)),
                getX() + getWidth() / 2, textY, hover ? ACCENT : TEXT);
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        this.index = (this.index + 1) % this.values.size();
        this.onChange.accept(this.values.get(this.index));
    }

    @Override
    public void updateWidgetNarration(NarrationElementOutput narration) {
        narration.add(NarratedElementType.TITLE, this.createNarrationMessage());
    }
}
