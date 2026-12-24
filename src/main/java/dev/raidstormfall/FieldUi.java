package dev.raidstormfall;

import net.minecraft.client.gui.GuiGraphics;

final class FieldUi {
    private FieldUi() {}

    static void shade(GuiGraphics graphics, int width, int height) {
        var style=BunkerPanelScreen.style();
        int dim=BunkerPanelScreen.styledScreen()&&style.contains("dimming")?Math.clamp(style.getInt("dimming"),0,100)*255/100:0x52;
        graphics.fill(0,0,width,height,(dim<<24)|0x101818);
    }

    static void panel(GuiGraphics graphics, int x, int y, int width, int height, int tint) {
        graphics.fill(x, y, x + width, y + height, tint);
        graphics.fill(x, y, x + width, y + 1, 0xBA84988D);
        graphics.fill(x, y + height - 1, x + width, y + height, 0x8051635E);
    }

    static void terminalPanel(GuiGraphics graphics, int x, int y, int width, int height) {
        var style=BunkerPanelScreen.style();
        boolean custom=BunkerPanelScreen.styledScreen();
        int opacity=custom&&style.contains("contrast")?128+style.getInt("contrast")*127/100:0xB8;
        int accent=custom&&style.contains("color")?0xFF000000|style.getInt("color"):0xFF7CBAB1;
        int tone=custom?switch(style.getString("tone")){
            case "forest"->0x202F29;case "bronze"->0x302720;case "neutral"->0x27292B;default->0x20282B;
        }:0x20282B;
        graphics.fill(x,y,x+width,y+height,(opacity<<24)|tone);
        graphics.fill(x,y+height-1,x+width,y+height,0x8051635E);
        String frame=custom?style.getString("frame"):"";
        if(frame.equals("outline"))graphics.renderOutline(x,y,width,height,accent);
        else graphics.fill(x,y,x+width,y+(frame.equals("line")?1:2),accent);
    }

    static void slot(GuiGraphics graphics, int x, int y) {
        graphics.fill(x - 1, y - 1, x + 17, y + 17, 0x8063736A);
        graphics.fill(x, y, x + 16, y + 16, 0x9C131D1A);
    }
}
