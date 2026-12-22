package com.lx862.mtrscripting.mod.gui.screen;

import com.lx862.amberui.gui.GuiHelper;
import com.lx862.amberui.gui.screen.TitledScreen;
import com.lx862.amberui.gui.widget.Button;
import com.lx862.jcm.mod.render.GraphicsHolder;
import com.lx862.jcm.mod.render.RenderHelper;
import com.lx862.jcm.mod.util.TextUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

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
    public MutableComponent getScreenTitle() {
        return TextUtil.literal(title).withStyle(ChatFormatting.YELLOW);
    }

    @Override
    public MutableComponent getScreenSubtitle() {
        return TextUtil.literal(" ");
    }

    @Override
    protected void init() {
        super.init();
        Button okButton = new Button(0, height - 30, 150, 20, TextUtil.literal(button), b -> onClose());
        okButton.setX((width / 2) - 75);
        addRenderableWidget(okButton);
    }

    @Override
    public void drawBackground(GraphicsHolder graphicsHolder, int mouseX, int mouseY, float tickDelta) {
        super.drawBackground(graphicsHolder, mouseX, mouseY, tickDelta);
        /* Wrap long lines to the screen width at the normal font size instead
           of shrinking them with scaleToFit: shrunk text turned unreadable
           and differed in sharpness from the widgets (review D). */
        final int maxWidth = Math.max(80, width - 40);
        final List<FormattedCharSequence> wrapped = new ArrayList<>();
        for (String line : lines) {
            wrapped.addAll(GraphicsHolder.wrapLines(TextUtil.literal(line), maxWidth));
        }
        final int step = lineHeight + 2;
        graphicsHolder.push();
        graphicsHolder.translate(width / 2.0, height / 2.0, 0);
        graphicsHolder.translate(0, -(wrapped.size() * step) / 2.0, 0);
        for (int i = 0; i < wrapped.size(); i++) {
            final FormattedCharSequence text = wrapped.get(i);
            graphicsHolder.drawText(text, -(GraphicsHolder.getTextWidth(text) / 2), i * step, ARGB_WHITE, false, MAX_RENDER_LIGHT);
        }
        graphicsHolder.pop();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
