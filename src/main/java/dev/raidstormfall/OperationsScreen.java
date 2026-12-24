package dev.raidstormfall;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.neoforged.neoforge.network.PacketDistributor;

final class OperationsScreen extends Screen {
    private static final int PANEL_HEIGHT = 208;
    private static final int ROWS = 6;
    private static final int ACCENT = 0xFF81C2B8;
    private static final int TEXT = 0xFFDCEAE6;
    private static final String[] TYPES = {"standard", "blast", "mark", "toxin", "emp"};
    private record Label(String text, int x, int y) {}

    private final int kind;
    private final BlockPos here;
    private final String world;
    private final List<Label> labels = new ArrayList<>();
    private final Map<String, String> fields = new HashMap<>();
    private CompoundTag view;
    private CompoundTag draft;
    private int page, x, y, w, editX, editW;
    private boolean timing, confirmDelete, waiting;
    private String status = "";

    private OperationsScreen(CompoundTag view) {
        super(UiText.component("operations.menu" + view.getInt("Kind")));
        this.view = view;
        kind = view.getInt("Kind");
        here = BlockPos.of(view.getLong("Here"));
        world = view.getString("World");
    }

    static void receive(CompoundTag view) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null) return;
        if (view.contains("Here")) {
            client.setScreen(new OperationsScreen(view));
        } else if (client.screen instanceof OperationsScreen screen && screen.kind == view.getInt("Kind")) {
            screen.view = view;
            screen.waiting = false;
            screen.status = view.getString("Status");
            if (List.of("saved", "deleted", "stale").contains(screen.status)) {
                screen.draft = null;
                screen.confirmDelete = false;
            }
            screen.rebuild();
        }
    }

    @Override protected void init() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        labels.clear();
        w = Math.min(402, width - 12);
        x = (width - w) / 2;
        y = Math.max(2, (height - PANEL_HEIGHT) / 2);
        int listW = Math.min(130, Math.max(82, w / 3));
        editX = x + listW + 16;
        editW = x + w - 9 - editX;
        var rows = view.getList("Rows", Tag.TAG_COMPOUND);
        page = Math.clamp(page, 0, Math.max(0, (rows.size() - 1) / ROWS));
        button(x + 8, y + 23, listW, tr("new"), draft != null && !draft.hasUUID("Id"), () -> select(defaultRow()));
        for (int i = 0; i < ROWS && page * ROWS + i < rows.size(); i++) {
            var row = rows.getCompound(page * ROWS + i);
            boolean selected = draft != null && draft.hasUUID("Id") && draft.getUUID("Id").equals(row.getUUID("Id"));
            String prefix = kind != RaidOperations.ROCKETS && !row.getBoolean("Enabled") ? "○ " : "";
            button(x + 8, y + 44 + i * 19, listW, prefix + name(row), selected, () -> select(row.copy()));
        }
        int nav = (listW - 4) / 2;
        if (page > 0) button(x + 8, y + 161, nav, "‹", false, () -> { page--; rebuild(); });
        if ((page + 1) * ROWS < rows.size())
            button(x + 12 + nav, y + 161, nav, "›", false, () -> { page++; rebuild(); });
        if (draft != null) editor();
    }

    private void select(CompoundTag entry) {
        draft = entry;
        fields.clear();
        timing = false;
        confirmDelete = false;
        status = "";
        rebuild();
    }

    private CompoundTag defaultRow() {
        var row = new CompoundTag();
        row.putBoolean("Enabled", true);
        row.putInt("Type", 1);
        setPoint(row, "A", here);
        setPoint(row, "L", here.above(RaidSignals.LAUNCH_HEIGHT));
        setPoint(row, "B", here.offset(kind == RaidOperations.SCANS ? 96 : 10, kind == RaidOperations.ZONES ? 5 : 0, 0));
        row.putInt("Width", 400);
        row.putInt("Height", RaidSignals.DEFAULT_HEIGHT);
        if (kind == RaidOperations.SCANS) {
            row.putInt("AY", RaidSignals.DEFAULT_FLOOR);
            row.putInt("BY", RaidSignals.DEFAULT_FLOOR);
        }
        row.putDouble("Speed", 10);
        row.putInt("Count", 1);
        row.putInt("First", 30);
        row.putInt("Last", 180);
        row.putInt("Interval", 60);
        var rockets = view.getList("Rockets", Tag.TAG_COMPOUND);
        if (!rockets.isEmpty()) row.putUUID("Rocket", rockets.getCompound(0).getUUID("Id"));
        return row;
    }

    private static void setPoint(CompoundTag row, String prefix, BlockPos pos) {
        row.putInt(prefix + "X", pos.getX());
        row.putInt(prefix + "Y", pos.getY());
        row.putInt(prefix + "Z", pos.getZ());
    }

    private void editor() {
        field("Name", tr("name"), editX, y + 23, editW, 40);
        if (kind == RaidOperations.ROCKETS) rocketForm();
        if (kind == RaidOperations.SCANS) scannerForm();
        if (kind == RaidOperations.ZONES) zoneForm();
        boolean existing = draft.hasUUID("Id");
        boolean run = existing && kind == RaidOperations.SCANS;
        int buttonWidth = run ? (editW - 8) / 3 : (editW - 4) / 2;
        button(editX, y + 160, buttonWidth, tr("save"), false, () -> submit(false));
        if (run) {
            UUID id = draft.getUUID("Id");
            button(editX + buttonWidth + 4, y + 160, buttonWidth, tr("preset_run"), false,
                    () -> minecraft.player.connection.sendCommand("raidscanners run " + id));
        }
        if (existing) {
            int offset = (run ? 2 : 1) * (buttonWidth + 4);
            button(editX + offset, y + 160, editW - offset, tr(confirmDelete ? "confirm" : "delete"), false, () -> {
                if (confirmDelete) submit(true);
                else { confirmDelete = true; rebuild(); }
            });
        }
    }

    private void rocketForm() {
        int type = draft.getInt("Type");
        button(editX, y + 57, editW, tr("type") + " · " + typeName(type), true, () -> {
            int next = type % 4 + 1;
            draft.putInt("Type", next);
            draft.putInt("Amount", switch (next) {
                case 2 -> 300;
                case 3 -> 75;
                case 4 -> 60;
                default -> 0;
            });
            fields.remove("Amount");
            rebuild();
        });
        if (type == 1) toggle("Breaks", tr("breaks"), y + 83);
        else field("Amount", tr(type == 3 ? "dose" : "duration"), editX, y + 80, editW, 4);
        toggle("FixedLaunch", tr("fixed_launch"), y + 109);
        if (draft.getBoolean("FixedLaunch")) coordinates("L", y + 129);
        else label(tr("describe" + type), editX, y + 139);
    }

    private void scannerForm() {
        int half = (editW - 4) / 2;
        button(editX, y + 52, half, tr("route"), !timing, () -> { timing = false; rebuild(); });
        button(editX + half + 4, y + 52, editW - half - 4, tr("timing"), timing, () -> { timing = true; rebuild(); });
        if (!timing) {
            coordinates("A", y + 72);
            coordinates("B", y + 101);
            triple(y + 130, new String[]{"Width", "Height", "Speed"}, new String[]{"width", "height", "speed"});
            return;
        }
        button(editX, y + 72, half, tr(draft.getBoolean("Random") ? "random" : "fixed"),
                draft.getBoolean("Random"), () -> flip("Random"));
        button(editX + half + 4, y + 72, editW - half - 4, tr(draft.getBoolean("Enabled") ? "on" : "off"),
                draft.getBoolean("Enabled"), () -> flip("Enabled"));
        boolean random = draft.getBoolean("Random");
        triple(y + 94, new String[]{"First", random ? "Last" : "Interval", "Count"},
                new String[]{random ? "earliest" : "first", random ? "latest" : "interval", "count"});
        UUID id = draft.hasUUID("Rocket") ? draft.getUUID("Rocket") : null;
        var rockets = view.getList("Rockets", Tag.TAG_COMPOUND);
        int index = -1;
        for (int i = 0; id != null && i < rockets.size(); i++) {
            if (id.equals(rockets.getCompound(i).getUUID("Id"))) { index = i; break; }
        }
        int next = (index + 1) % Math.max(1, rockets.size());
        var selector = button(editX, y + 127, editW,
                tr("rocket") + " · " + (index < 0 ? tr("no_rocket") : name(rockets.getCompound(index))), true, () -> {
                    draft.putUUID("Rocket", rockets.getCompound(next).getUUID("Id"));
                    rebuild();
                });
        selector.active = !waiting && !rockets.isEmpty();
    }

    private void zoneForm() {
        coordinates("A", y + 52);
        coordinates("B", y + 79);
        int half = (editW - 4) / 2;
        button(editX, y + 109, half, tr(draft.getBoolean("Enabled") ? "on" : "off"),
                draft.getBoolean("Enabled"), () -> flip("Enabled"));
        button(editX + half + 4, y + 109, editW - half - 4, tr("fixed_launch"),
                draft.getBoolean("FixedLaunch"), () -> flip("FixedLaunch"));
        if (draft.getBoolean("FixedLaunch")) coordinates("L", y + 129);
        else label(draft.contains("World") ? draft.getString("World") : world, editX, y + 143);
    }

    private void toggle(String key, String title, int top) {
        String state = tr(draft.getBoolean(key) ? "on" : "off");
        button(editX, top, editW, title + " · " + state, draft.getBoolean(key), () -> flip(key));
    }

    private void flip(String key) {
        draft.putBoolean(key, !draft.getBoolean(key));
        if (key.equals("FixedLaunch") && !draft.contains("LY")) setPoint(draft, "L", here.above(RaidSignals.LAUNCH_HEIGHT));
        rebuild();
    }

    private void coordinates(String prefix, int top) {
        triple(top, new String[]{prefix + "X", prefix + "Y", prefix + "Z"},
                new String[]{prefix + " X", prefix + " Y", prefix + " Z"});
    }

    private void triple(int top, String[] keys, String[] captions) {
        int size = (editW - 8) / 3;
        for (int i = 0; i < 3; i++) {
            String caption = captions[i].contains(" ") ? captions[i] : tr(captions[i]);
            field(keys[i], caption, editX + i * (size + 4), top, size, 12);
        }
    }

    private void field(String key, String caption, int left, int top, int span, int length) {
        label(caption, left, top);
        var box = new EditBox(font, left, top + 10, span, 15, net.minecraft.network.chat.Component.literal(caption));
        box.setMaxLength(length);
        String initial = switch (key) {
            case "Name" -> draft.getString(key);
            case "Speed" -> Double.toString(draft.getDouble(key));
            default -> Integer.toString(draft.getInt(key));
        };
        box.setValue(fields.getOrDefault(key, initial));
        box.setResponder(value -> fields.put(key, value));
        box.setEditable(!waiting);
        addRenderableWidget(box);
    }

    private void submit(boolean delete) {
        var row = draft.copy();
        if (!delete) {
            try {
                for (var field : fields.entrySet()) {
                    String key = field.getKey(), value = field.getValue().strip();
                    if (key.equals("Name")) row.putString(key, value);
                    else if (key.equals("Speed")) row.putDouble(key, Double.parseDouble(value.replace(',', '.')));
                    else row.putInt(key, Integer.parseInt(value));
                }
            } catch (NumberFormatException invalid) {
                status = "number";
                return;
            }
        }
        waiting = true;
        rebuild();
        PacketDistributor.sendToServer(new OperationsMenu.Edit(kind, view.getInt("Revision"), delete, row));
    }

    private FieldButton button(int left, int top, int span, String title, boolean selected, Runnable action) {
        var button = new FieldButton(left, top, span, 17, title, ACCENT, selected, action);
        button.active = !waiting;
        return addRenderableWidget(button);
    }

    private void label(String text, int x, int y) { labels.add(new Label(text, x, y)); }

    private String name(CompoundTag row) {
        String name = row.getString("Name");
        return name.isBlank() ? typeName(row.getInt("Type")) : name;
    }

    private static String typeName(int type) { return tr(TYPES[Math.clamp(type, 0, TYPES.length - 1)]); }
    private static String tr(String key) { return UiText.text("operations." + key); }

    @Override public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float delta) {}

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(x, y, x + w, y + PANEL_HEIGHT, 0xDD172124);
        graphics.fill(x, y, x + w, y + 2, ACCENT);
        graphics.drawString(font, title, x + 8, y + 9, ACCENT, false);
        for (Label label : labels) {
            graphics.drawString(font, label.text, label.x, label.y, TEXT, false);
        }
        String line = status.isEmpty() ? (draft == null ? tr("choose") : kind == RaidOperations.SCANS
                ? tr("next_raid") : kind == RaidOperations.ZONES ? tr("zone_help") : "")
                : tr(status);
        graphics.drawString(font, font.plainSubstrByWidth(line, w - 16), x + 8, y + 188, TEXT, false);
        super.render(graphics, mouseX, mouseY, delta);
    }

    @Override public boolean isPauseScreen() { return false; }
}
