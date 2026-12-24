package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.neoforged.neoforge.network.PacketDistributor;

final class SatellitesScreen extends Screen {
    private static final int COLUMNS = Satellites.COLUMNS, ROWS = Satellites.ROWS;
    private static final int ACCENT = 0xFF65B4FF, TEXT = 0xFFE1E8DF;
    private static final String[] FIELDS = {"azimuth", "elevation", "speed", "spacing", "size", "color"};
    private static Satellites.Formation[] sky = Satellites.defaults();

    private final Draft[] drafts = new Draft[Satellites.SLOTS];
    private final List<EditBox> inputs = new ArrayList<>();
    private int revision, slot, left, top, panel, gridX, gridY, cell = 1, gridWidth, gridHeight;
    private double panX, panY;
    private boolean panning;
    private String status = "";
    private boolean waiting;
    private char brush;
    private int lastCell = -1;

    private static final class Draft {
        boolean enabled, dome;
        char[] stars;
        final String[] params;

        Draft(Satellites.Formation value) {
            enabled = value.enabled();
            dome = value.dome();
            stars = value.stars().toCharArray();
            params = new String[] {Double.toString(value.azimuth()), Double.toString(value.elevation()),
                    Double.toString(value.speed()), Double.toString(value.spacing()), Double.isInfinite(value.size()) ? "∞" : Double.toString(value.size()),
                    "%06X".formatted(value.color())};
        }

        Satellites.Formation formation() {
            return new Satellites.Formation(enabled, new String(stars), number(0), number(1), number(2),
                    number(3), number(4), Integer.parseInt(params[5].strip().replaceFirst("^#", ""), 16), 0, dome);
        }

        private double number(int i) {
            String text = params[i].strip().replace(',', '.');
            if (i == 4 && text.equals("∞")) return Double.POSITIVE_INFINITY;
            return Double.parseDouble(text);
        }
    }

    private SatellitesScreen(int revision) {
        super(UiText.component("satellites.title"));
        this.revision = revision;
        for (int i = 0; i < drafts.length; i++) drafts[i] = new Draft(sky[i]);
    }

    static Satellites.Formation[] formations() { return sky; }

    static void receive(CompoundTag data) {
        var next = Satellites.defaults();
        Satellites.readSlots(data, next);
        sky = next;
        var client = Minecraft.getInstance();
        if (data.getBoolean("Open")) {
            client.setScreen(new SatellitesScreen(data.getInt("Revision")));
        } else if (client.screen instanceof SatellitesScreen screen && !data.getString("Status").isEmpty()) {
            screen.waiting = false;
            screen.status = data.getString("Status");
            screen.revision = data.getInt("Revision");
        }
    }

    @Override protected void init() {
        panel = Math.min(406, width - 12);
        left = (width - panel) / 2;
        gridWidth = Math.min(panel - 20, COLUMNS * 2);
        gridHeight = Math.min(ROWS * 2, Math.max(21, height - 177));
        top = Math.max(3, (height - (171 + gridHeight)) / 2);
        gridX = left + (panel - gridWidth) / 2;
        gridY = top + 50;
        clampPan();
        int available = panel - 20;
        int tab = (available - 6) / 4;
        for (int i = 0; i < drafts.length; i++) {
            int target = i;
            addRenderableWidget(new FieldButton(left + 10 + i * (tab + 2), top + 23, tab, 16,
                    UiText.text("satellites.slot", i + 1), ACCENT, i == slot, () -> {
                if (waiting) return;
                slot = target;
                status = "";
                rebuildWidgets();
            }));
        }
        button(draft().enabled ? "enabled" : "disabled", left + 10 + 3 * (tab + 2), top + 23, tab, () -> {
            draft().enabled = !draft().enabled;
            rebuildWidgets();
        });

        int controls = gridY + gridHeight + 4;
        String[] presets = {"train", "vee", "diamond", "clear"};
        for (int i = 0; i < presets.length; i++) {
            int shape = i;
            button(presets[i], left + 10 + i * (tab + 2), controls, tab, () -> preset(shape));
        }

        int shortButton = (available - 6) / 4;
        button(draft().dome ? "full_sky" : "local_shape", left + 10, controls + 18, shortButton, () -> {
            draft().dome = !draft().dome;
            rebuildWidgets();
        });
        button("fill", left + 12 + shortButton, controls + 18, shortButton, () -> {
            java.util.Arrays.fill(draft().stars, '1');
            draft().dome = true;
            rebuildWidgets();
        });
        button("overview", left + 14 + 2 * shortButton, controls + 18, shortButton, () -> zoom(1, gridX, gridY));
        button("infinite", left + 16 + 3 * shortButton, controls + 18, shortButton, () -> {
            draft().params[4] = "∞";
            inputs.get(4).setValue("∞");
        });
        inputs.clear();
        int column = available / 3;
        for (int i = 0; i < FIELDS.length; i++) {
            int index = i;
            int x = left + 10 + i % 3 * column, y = controls + 45 + i / 3 * 24;
            var input = new EditBox(font, x, y, column - 4, 15, UiText.component("satellites." + FIELDS[i]));
            input.setMaxLength(24);
            input.setValue(draft().params[i]);
            input.setResponder(value -> draft().params[index] = value);
            inputs.add(addRenderableWidget(input));
        }
        button("save", left + 10, controls + 88, tab + 22, this::save);
        button("close", left + panel - tab - 10, controls + 88, tab, this::onClose);
    }

    private Draft draft() { return drafts[slot]; }

    private void button(String key, int x, int y, int width, Runnable action) {
        addRenderableWidget(new FieldButton(x, y, width, 16, UiText.text("satellites." + key), ACCENT, false, action));
    }

    private void preset(int shape) {
        String pattern = shape == 0 ? Satellites.TRAIN : Satellites.EMPTY;
        var stars = pattern.toCharArray();
        if (shape == 1 || shape == 2) {
            int cx = COLUMNS / 2, cy = ROWS / 2;
            for (int dx = -7; dx <= 7; dx++) {
                int dy = 7 - Math.abs(dx);
                if (shape == 1) stars[(cy + dy) * COLUMNS + cx + dx] = '1';
                else {
                    stars[(cy - dy) * COLUMNS + cx + dx] = '1';
                    stars[(cy + dy) * COLUMNS + cx + dx] = '1';
                }
            }
        }
        draft().stars = stars;
    }

    private void save() {
        if (waiting) return;
        try {
            var data = draft().formation().tag();
            Satellites.Formation.read(data);
            PacketDistributor.sendToServer(new Satellites.Edit(slot, revision, data));
            waiting = true;
            status = "sending";
        } catch (IllegalArgumentException invalid) {
            status = "invalid";
        }
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == 2 && onGrid(x, y)) {
            panning = true;
            return true;
        }
        int index = gridCell(x, y);
        if (!waiting && index >= 0 && (button == 0 || button == 1)) {
            brush = button == 1 || draft().stars[index] == '1' ? '0' : '1';
            draft().stars[index] = brush;
            lastCell = index;
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (panning && button == 2) {
            panX -= dx;
            panY -= dy;
            clampPan();
            return true;
        }
        if (waiting || lastCell < 0) return super.mouseDragged(x, y, button, dx, dy);
        int next = gridCell(x, y);
        if (next < 0) return true;
        int ax = lastCell % COLUMNS, ay = lastCell / COLUMNS, bx = next % COLUMNS, by = next / COLUMNS;
        int length = Math.max(1, Math.max(Math.abs(ax - bx), Math.abs(ay - by)));
        for (int i = 0; i <= length; i++) {
            int col = ax + Math.round((bx - ax) * i / (float) length);
            int row = ay + Math.round((by - ay) * i / (float) length);
            draft().stars[row * COLUMNS + col] = brush;
        }
        lastCell = next;
        return true;
    }

    @Override public boolean mouseReleased(double x, double y, int button) {
        if (button == 2 && panning) {
            panning = false;
            return true;
        }
        if (lastCell >= 0) {
            lastCell = -1;
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    private boolean onGrid(double x, double y) {
        return x >= gridX && x < gridX + gridWidth && y >= gridY && y < gridY + gridHeight;
    }

    private int gridCell(double x, double y) {
        if (!onGrid(x, y)) return -1;
        int column = (int) Math.floor((x - gridX + panX) / cell);
        int row = (int) Math.floor((y - gridY + panY) / cell);
        return column >= 0 && column < COLUMNS && row >= 0 && row < ROWS ? row * COLUMNS + column : -1;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!onGrid(x, y) || vertical == 0) return super.mouseScrolled(x, y, horizontal, vertical);
        zoom(Math.clamp(cell + (vertical > 0 ? 1 : -1), 1, 14), x, y);
        return true;
    }

    private void zoom(int size, double x, double y) {
        double anchorX = x - gridX, anchorY = y - gridY;
        panX = (panX + anchorX) * size / cell - anchorX;
        panY = (panY + anchorY) * size / cell - anchorY;
        cell = size;
        clampPan();
    }

    private void clampPan() {
        panX = clampAxis(panX, COLUMNS * cell, gridWidth);
        panY = clampAxis(panY, ROWS * cell, gridHeight);
    }

    private static double clampAxis(double pan, int content, int viewport) {
        return content > viewport ? Math.clamp(pan, 0, content - viewport) : (content - viewport) / 2.0;
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partialTick) {}

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(left, top, left + panel, gridY + gridHeight + 121, 0xE6101B23);
        g.fill(left, top, left + panel, top + 2, ACCENT);
        g.drawString(font, title, left + 10, top + 9, TEXT, false);
        g.drawString(font, "192 × 96  ·  " + UiText.text("satellites.controls"),
                gridX, gridY - 9, 0xFFA3B6C5, false);
        int color = ACCENT;
        try {
            color = 0xFF000000 | Integer.parseInt(draft().params[5].strip().replaceFirst("^#", ""), 16);
        } catch (IllegalArgumentException ignored) {}
        g.fill(gridX, gridY, gridX + gridWidth, gridY + gridHeight, 0xFF14232D);
        int x0 = gridX - (int) Math.round(panX), y0 = gridY - (int) Math.round(panY);
        int firstCol = Math.max(0, (gridX - x0) / cell), firstRow = Math.max(0, (gridY - y0) / cell);
        int lastCol = Math.min(COLUMNS, firstCol + gridWidth / cell + 2);
        int lastRow = Math.min(ROWS, firstRow + gridHeight / cell + 2);
        g.enableScissor(gridX, gridY, gridX + gridWidth, gridY + gridHeight);
        g.fill(x0, y0, x0 + COLUMNS * cell, y0 + ROWS * cell, 0xFF233746);
        int gridStep = cell >= 4 ? 1 : 8;
        for (int col = firstCol / gridStep * gridStep; col <= lastCol; col += gridStep)
            g.vLine(x0 + col * cell, y0, y0 + ROWS * cell - 1, 0xFF394D57);
        for (int row = firstRow / gridStep * gridStep; row <= lastRow; row += gridStep)
            g.hLine(x0, x0 + COLUMNS * cell - 1, y0 + row * cell, 0xFF394D57);
        for (int row = firstRow; row < lastRow; row++) {
            for (int col = firstCol; col < lastCol;) {
                if (draft().stars[row * COLUMNS + col] != '1') { col++; continue; }
                int start = col++;
                while (cell <= 2 && col < lastCol && draft().stars[row * COLUMNS + col] == '1') col++;
                int inset = cell >= 4 ? 1 : 0;
                g.fill(x0 + start * cell + inset, y0 + row * cell + inset,
                        x0 + col * cell - inset, y0 + (row + 1) * cell - inset, color);
            }
        }
        int hovered = gridCell(mouseX, mouseY);
        if (hovered >= 0) {
            int hx = x0 + hovered % COLUMNS * cell, hy = y0 + hovered / COLUMNS * cell;
            g.renderOutline(hx, hy, cell, cell, 0xFFFFFFFF);
        }
        g.disableScissor();
        for (int i = 0; i < inputs.size(); i++) {
            var input = inputs.get(i);
            g.drawString(font, font.plainSubstrByWidth(UiText.text("satellites." + FIELDS[i]), input.getWidth()),
                    input.getX(), input.getY() - 9, TEXT, false);
        }
        if (!status.isEmpty()) {
            String label = UiText.text("satellites." + status);
            g.drawCenteredString(font, font.plainSubstrByWidth(label, panel - 20),
                    left + panel / 2, gridY + gridHeight + 110, ACCENT);
        }
        super.render(g, mouseX, mouseY, delta);
    }

    @Override public boolean isPauseScreen() { return false; }
}
