package dev.raidstormfall;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

final class GuideEditorScreen extends Screen {
    private static final int ACCENT = 0xFF81C2B8;
    private static final int TEXT = 0xFFE0EFEB;
    private CompoundTag view, draft;
    private int page, x, y, w, h, left, editorX, editorW, rows;
    private boolean russian, pending, deleteArmed;
    private String status = "", starterText;

    private GuideEditorScreen(CompoundTag view) {
        super(UiText.component("guide_editor.title"));
        this.view = view;
        starterText = Integer.toString(view.getInt("Starter"));
        russian = Minecraft.getInstance().getLanguageManager().getSelected().startsWith("ru");
    }

    static void receive(CompoundTag packet) {
        var client = Minecraft.getInstance();
        if (packet.getBoolean("Open")) {
            client.setScreen(new GuideEditorScreen(packet));
        } else if (client.screen instanceof GuideEditorScreen screen) {
            screen.view = packet;
            screen.pending = false;
            screen.status = packet.getString("Status");
            if (screen.status.equals("saved") || screen.status.equals("stale") || screen.status.equals("deleted")) {
                screen.starterText = Integer.toString(packet.getInt("Starter"));
            }
            if (!screen.status.equals("invalid") && !screen.status.equals("unavailable")
                    && (!packet.getString("Action").equals("starter") || screen.status.equals("stale"))) {
                var document = packet.getCompound("Document");
                if (!document.isEmpty()) screen.draft = document.copy();
                else if (!screen.status.isEmpty()) screen.draft = null;
            }
            screen.deleteArmed = false;
            screen.rebuild();
        }
    }

    @Override protected void init() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        w = Math.min(544, width - 18);
        h = Math.min(344, height - 12);
        x = (width - w) / 2;
        y = (height - h) / 2;
        left = Math.min(155, Math.max(84, w / 3));
        editorX = x + left + 18;
        editorW = x + w - 9 - editorX;
        rows = Math.max(1, (h - 99) / 19);
        var list = view.getList("Rows", Tag.TAG_COMPOUND);
        page = Math.clamp(page, 0, Math.max(0, (list.size() - 1) / rows));
        var create = button(x + 9, y + 23, left, tr("new"), draft != null && id().isEmpty(), () -> {
            draft = new CompoundTag();
            deleteArmed = false;
            status = "";
            rebuild();
        });
        create.active = !pending && list.size() < GuideCatalog.LIMIT;
        for (int i = 0; i < rows && page * rows + i < list.size(); i++) {
            var row = list.getCompound(page * rows + i);
            String key = row.getString("Id");
            String title = row.contains("TitleKey") ? UiText.text(row.getString("TitleKey")) : row.getString("Title");
            button(x + 9, y + 43 + i * 19, left, title, id().equals(key), () -> request("select", key, 0));
        }

        int halfLeft = (left - 4) / 2;
        if (page > 0) button(x + 9, y + h - 54, halfLeft, "‹", false, () -> { page--; rebuild(); });
        if ((page + 1) * rows < list.size())
            button(x + 13 + halfLeft, y + h - 54, left - halfLeft - 4, "›", false, () -> { page++; rebuild(); });
        var starter = new EditBox(font, x + 9, y + h - 32, 30, 17, UiText.component("guide_editor.starter"));
        starter.setMaxLength(2);
        starter.setValue(starterText);
        starter.setFilter(value -> value.isEmpty() || value.chars().allMatch(c -> c >= '0' && c <= '9'));
        starter.setResponder(value -> starterText = value);
        starter.setEditable(!pending);
        addRenderableWidget(starter);
        button(x + 43, y + h - 32, left - 34, tr("apply"), false, () -> {
            if (starterText.isEmpty()) {
                status = "invalid";
                return;
            }
            request("starter", id(), Integer.parseInt(starterText));
        });

        if (draft != null) editor();
    }

    private void editor() {
        int half = (editorW - 4) / 2;
        boolean builtin = draft.contains("TitleKey");
        int languageWidth = builtin ? (editorW - 8) / 3 : half;
        button(editorX, y + 23, languageWidth, "Русский", russian, () -> setLanguage(true));
        button(editorX + languageWidth + 4, y + 23, languageWidth, "English", !russian, () -> setLanguage(false));
        if (builtin) {
            int offset = 2 * (languageWidth + 4);
            button(editorX + offset, y + 23, editorW - offset, tr("original"), false, this::insertOriginal);
        }
        String titleField = russian ? "TitleRu" : "TitleEn";
        String textField = russian ? "TextRu" : "TextEn";

        var title = new EditBox(font, editorX, y + 45, editorW, 17, UiText.component("guide_editor.article_title"));
        title.setMaxLength(GuideCatalog.TITLE_LIMIT);
        title.setHint(builtin ? UiText.component(draft.getString("TitleKey")) : UiText.component("guide_editor.article_title"));
        title.setValue(draft.getString(titleField));
        title.setResponder(value -> draft.putString(titleField, value));
        title.setEditable(!pending);
        addRenderableWidget(title);

        var text = new MultiLineEditBox(font, editorX, y + 66, editorW, Math.max(26, h - 126),
                builtin ? UiText.component(draft.getString("TextKey")) : UiText.component("guide_editor.article_body"),
                UiText.component("guide_editor.article_body"));
        text.setCharacterLimit(GuideCatalog.TEXT_LIMIT);
        text.setValue(draft.getString(textField));
        text.setValueListener(value -> draft.putString(textField, value));
        if (!pending) addRenderableWidget(text);
        else addRenderableOnly(text);

        int footer = y + h - 39;
        button(editorX, footer, half, tr("save"), false, () -> request("save", id(), 0));
        if (!id().isEmpty()) {
            button(editorX + half + 4, footer, editorW - half - 4, tr(deleteArmed ? "confirm" : "delete"), false, () -> {
                if (deleteArmed) request("delete", id(), 0);
                else { deleteArmed = true; rebuild(); }
            });
        }
    }

    private void insertOriginal() {
        String locale = russian ? "ru_ru" : "en_us";
        var location = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(RaidStormfall.ID, "lang/" + locale + ".json");
        var resource = minecraft.getResourceManager().getResource(location);
        if (resource.isEmpty()) return;
        try (var reader = resource.get().openAsReader()) {
            var translations = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
            String suffix = russian ? "Ru" : "En";
            copyOriginal(translations, "TitleKey", "Title" + suffix);
            copyOriginal(translations, "TextKey", "Text" + suffix);
            status = "";
            rebuild();
        } catch (java.io.IOException | com.google.gson.JsonParseException error) {
            status = "unavailable";
        }
    }

    private void copyOriginal(com.google.gson.JsonObject translations, String key, String field) {
        if (!draft.getString(field).isEmpty()) return;
        var value = translations.get("raidstormfall.ui." + draft.getString(key));
        if (value != null && value.isJsonPrimitive()) draft.putString(field, value.getAsString());
    }

    private String id() { return draft == null ? "" : draft.getString("Id"); }

    private void setLanguage(boolean russian) {
        this.russian = russian;
        deleteArmed = false;
        rebuild();
    }

    private void request(String action, String id, int count) {
        var packet = new CompoundTag();
        packet.putString("Action", action);
        packet.putString("Id", id);
        packet.putInt("Revision", view.getInt("Revision"));
        if (action.equals("save")) packet.put("Content", draft.copy());
        if (action.equals("starter")) packet.putInt("Starter", count);
        pending = true;
        rebuild();
        PacketDistributor.sendToServer(new GuideEditorMenu.Edit(packet));
    }

    private FieldButton button(int left, int top, int span, String label, boolean selected, Runnable action) {
        var button = new FieldButton(left, top, span, 17, label, ACCENT, selected, action);
        button.active = !pending;
        return addRenderableWidget(button);
    }

    private static String tr(String key) { return UiText.text("guide_editor." + key); }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {}

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        g.fill(x, y, x + w, y + h, 0xF0172428);
        g.fill(x, y, x + w, y + 2, ACCENT);
        g.drawString(font, title, x + 9, y + 9, ACCENT, false);
        g.drawString(font, tr("starter"), x + 9, y + h - 13, TEXT, false);
        String line = pending ? tr("pending") : !status.isEmpty() ? tr(status)
                : draft == null ? tr("choose") : draft.contains("TitleKey") ? tr("builtin") : tr("custom");
        g.drawString(font, font.plainSubstrByWidth(line, editorW), editorX, y + h - 13, TEXT, false);
        super.render(g, mouseX, mouseY, delta);
    }
}
