package dev.raidstormfall;

import java.util.function.DoubleSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

class FieldButton extends Button {
    static final int AMBER = 0xFFE6B86D;
    private final int accent;
    private boolean selected;
    private DoubleSupplier openingProgress;

    FieldButton(int x, int y, int width, int height, String label, int accent, boolean selected, Runnable action) {
        super(x, y, width, height, Component.literal(label), ignored -> action.run(), DEFAULT_NARRATION);
        this.accent = accent;
        this.selected = selected;
    }

    void selected(boolean value) { selected = value; }

    FieldButton withProgress(DoubleSupplier progress) {
        openingProgress = progress;
        return this;
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int x = getX(), y = getY(), right = x + getWidth(), bottom = y + getHeight();
        double progress = openingProgress == null ? -1 : openingProgress.getAsDouble();
        boolean highlight = active && (isHoveredOrFocused() || selected || progress >= 0);
        var style=BunkerPanelScreen.style();
        boolean custom=BunkerPanelScreen.styledScreen();
        int accent=custom&&style.contains("color")?0xFF000000|style.getInt("color"):this.accent;
        int edge = highlight ? accent : 0xB8829389;
        int surface = highlight ? 0xAA374039 : 0x79121C1E;
        g.fill(x + 1, y + 1, right - 1, bottom - 1, surface);
        g.fill(x, y, x + 8, y + 1, edge);
        g.fill(x, y + 1, x + 1, y + 5, edge);
        g.fill(right - 8, bottom - 1, right, bottom, edge);
        g.fill(right - 1, bottom - 5, right, bottom - 1, edge);
        g.fill(x + 1, bottom - 1, right - 9, bottom, highlight ? accent : 0x665E6D64);
        if (highlight) g.fill(x + 2, y + 4, x + 4, bottom - 4, accent);
        if (progress >= 0) {
            int pixels = (int) Math.round(Math.clamp(progress, 0, 1) * (getWidth() - 8));
            g.fill(x + 4, bottom - 3, x + 4 + pixels, bottom - 1, accent);
        }
        var font = Minecraft.getInstance().font;
        String caption = getMessage().getString();
        float scale=custom&&style.contains("text")?style.getInt("text")/100f:1;
        String visible=font.plainSubstrByWidth(caption,Math.max(1,(int)((getWidth()-10)/scale)));
        g.pose().pushPose();
        g.pose().translate(x+getWidth()/2f,y+(getHeight()-font.lineHeight*scale)/2f,0);
        g.pose().scale(scale,scale,1);
        int labelColor=active?(highlight?0xFFFFF0D0:0xFFE1E8DF):0xFF9AA49D;
        if(custom&&style.getString("align").equals("left"))
            g.drawString(font,visible,(int)((7-getWidth()/2f)/scale),0,labelColor,false);
        else g.drawCenteredString(font,visible,0,0,labelColor);
        g.pose().popPose();
    }
}
