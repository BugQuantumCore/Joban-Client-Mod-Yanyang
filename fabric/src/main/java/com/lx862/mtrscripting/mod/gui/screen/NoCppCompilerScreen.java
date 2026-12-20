package com.lx862.mtrscripting.mod.gui.screen;

import com.lx862.amberui.gui.GuiHelper;
import com.lx862.amberui.gui.screen.TitledScreen;
import com.lx862.jcm.mod.render.RenderHelper;
import com.lx862.jcm.mod.util.TextUtil;
import org.mtr.mapping.holder.ClickableWidget;
import org.mtr.mapping.holder.MutableText;
import org.mtr.mapping.holder.TextFormatting;
import org.mtr.mapping.mapper.ButtonWidgetExtension;
import org.mtr.mapping.mapper.GraphicsHolder;

/**
 * One-shot "no C++ compiler" notice shown after startup, in the same style
 * as the ANTE-era script restriction warning. Text is supplied by
 * {@link com.lx862.jcm.nativeapi.CppCompilerNotice} in the game's language
 * (English (US) when the mod has no such language).
 */
public class NoCppCompilerScreen extends TitledScreen implements RenderHelper, GuiHelper {
    private final String title;
    private final String button;
    private final String[] lines;

    public NoCppCompilerScreen(String title, String[] lines, String button) {
        super(false);
        this.title = title;
        this.lines = lines;
        this.button = button;
    }

    @Override
    public MutableText getScreenTitle() {
        return TextUtil.literal(title).formatted(TextFormatting.YELLOW);
    }

    @Override
    public MutableText getScreenSubtitle() {
        return TextUtil.literal(" ");
    }

    @Override
    protected void init2() {
        super.init2();
        ButtonWidgetExtension okButton = new ButtonWidgetExtension(0, height - 30, 150, 20,
                TextUtil.literal(button), b -> onClose2());
        okButton.setX2((getWidthMapped() / 2) - 75);
        addChild(new ClickableWidget(okButton));
    }

    @Override
    public void drawBackground(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float tickDelta) {
        super.drawBackground(graphicsHolder, mouseX, mouseY, tickDelta);
        graphicsHolder.push();
        graphicsHolder.translate(width / 2.0, height / 2.0, 0);
        graphicsHolder.translate(0, -(lines.length * lineHeight) / 2.0, 0);
        for (int i = 0; i < lines.length; i++) {
            final MutableText text = TextUtil.literal(lines[i]);
            graphicsHolder.push();
            RenderHelper.scaleToFit(graphicsHolder, GraphicsHolder.getTextWidth(text), width - 40, true);
            RenderHelper.drawCenteredText(graphicsHolder, text, 0, i * (lineHeight + 2), ARGB_WHITE);
            graphicsHolder.pop();
        }
        graphicsHolder.pop();
    }

    @Override
    public boolean isPauseScreen2() {
        return false;
    }
}
