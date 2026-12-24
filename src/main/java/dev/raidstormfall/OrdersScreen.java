package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class OrdersScreen extends AbstractContainerScreen<OrdersMenu> {
    private static final int TEXT = 0xFFE1E8DC;
    private static final int ACCENT = 0xFF7CBAB1;
    private static final int MUTED = 0xFFB0C5C0;
    private static final int PER_PAGE = 5;
    private static final int DETAIL_ROWS = 13;
    private static final String[] TABS = {"open", "created", "accepted"};
    private int tab, page, lineOffset, boardPages;
    private String emptyBoard = "";
    private final List<EditBox> fields = new ArrayList<>();
    private EditBox titleBox, aliasBox, textBox, hoursBox;
    private List<FormattedCharSequence> detailLines = List.of();

    public OrdersScreen(OrdersMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 256;
        imageHeight = 220;
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(Orders.MENU.get(), OrdersScreen::new);
    }

    @Override
    protected void init() {
        super.init();
        fields.clear();
        switch (menu.mode) {
            case "board" -> board();
            case "create" -> creation();
            case "submit" -> submission();
            case "detail" -> detail();
            case "review", "cancel" -> decision();
        }
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        button(label, x, y, w, false, action);
    }

    private void button(String label, int x, int y, int w, boolean highlight, Runnable action) {
        addRenderableWidget(new FieldButton(leftPos + x, topPos + y, w, 17, label, ACCENT, highlight, action));
    }

    private EditBox field(String label, String value, int x, int y, int width, int max) {
        EditBox box = new EditBox(font, leftPos + x, topPos + y, width, 14, Component.literal(label));
        box.setMaxLength(max);
        box.setBordered(false);
        box.setValue(value);
        fields.add(box);
        addRenderableWidget(box);
        return box;
    }

    private void send(String action) { send(action, "", 0); }

    private void send(String action, String id, int code) {
        PacketDistributor.sendToServer(new Orders.Action(menu.containerId, action, id,
            titleBox == null ? "" : titleBox.getValue(),
            aliasBox == null ? "" : aliasBox.getValue(),
            textBox == null ? "" : textBox.getValue(), code));
    }

    private void board() {
        boolean readOnly = menu.station == null;
        List<CompoundTag> all = menu.view.getList("Cards", Tag.TAG_COMPOUND).stream()
                .map(CompoundTag.class::cast).toList();
        String[] flags = {"Open", "Mine", "Taken"};
        for (int i = 0; !readOnly && i < TABS.length; i++) {
            final int selected = i;
            long count = all.stream().filter(card -> card.getBoolean(flags[selected])).count();
            button(UiText.text(TABS[i]) + " " + count, 10 + i * 80, 26, 76, tab == i, () -> {
                tab = selected;
                page = 0;
                rebuildWidgets();
            });
        }
        String filter = flags[readOnly ? 2 : tab];
        List<CompoundTag> cards = all.stream().filter(card -> card.getBoolean(filter)).toList();
        boardPages = Math.max(1, (cards.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.clamp(page, 0, boardPages - 1);
        emptyBoard = cards.isEmpty() ? switch (filter) {
            case "Taken" -> UiText.text("you_have_no_accepted_orders_yet");
            case "Mine" -> UiText.text("you_have_no_created_orders_yet");
            default -> UiText.text("there_are_no_open_orders");
        } : "";
        for (int i = page * PER_PAGE; i < Math.min(cards.size(), (page + 1) * PER_PAGE); i++) {
            addRenderableWidget(new OrderCard(cards.get(i), 48 + 24 * (i % PER_PAGE)));
        }
        if (page > 0) button("‹", 95, 171, 19, () -> { page--; rebuildWidgets(); });
        if (page + 1 < boardPages) button("›", 142, 171, 19, () -> { page++; rebuildWidgets(); });
        if (!readOnly) {
            button(UiText.text("new_order"), 10, 196, 83, true, () -> send("new"));
            button(UiText.text("mail") + menu.view.getInt("Mail"), 97, 196, 70, () -> send("claim"));
        }
        button(UiText.text("refresh"), 171, 196, 75, () -> send("board"));
    }

    private final class OrderCard extends FieldButton {
        private final CompoundTag card;

        OrderCard(CompoundTag card, int y) {
            super(leftPos + 10, topPos + y, imageWidth - 20, 22, card.getString("Title"), ACCENT, false,
                    () -> send("detail", card.getUUID("Id").toString(), 0));
            this.card = card;
        }

        @Override
        protected void renderWidget(GuiGraphics g, int x, int y, float partial) {
            boolean focused = isHoveredOrFocused();
            int left = getX(), top = getY(), right = left + getWidth();
            g.fill(left, top, right, top + getHeight(), focused ? 0xBD354D48 : 0x82202F30);
            g.fill(left, top, left + 2, top + getHeight(), focused ? ACCENT : 0x92648078);
            String status = status(card.getString("State"));
            int statusX = right - font.width(status) - 9;
            g.drawString(font, font.plainSubstrByWidth(card.getString("Title"), statusX - left - 14),
                    left + 8, top + 3, TEXT, false);
            g.drawString(font, font.plainSubstrByWidth(card.getString("Alias"), getWidth() - 20),
                    left + 8, top + 12, MUTED, false);
            g.drawString(font, status, statusX, top + 7, focused ? 0xFFCBDDD8 : ACCENT, false);
        }
    }

    private static String status(String state) {
        return switch (state) {
            case "open" -> UiText.text("open_2");
            case "taken" -> UiText.text("in_progress");
            default -> UiText.text("under_review");
        };
    }

    private void creation() {
        titleBox = field(UiText.text("name"), "", 12, 29, 111, 48);
        aliasBox = field(UiText.text("alias"), minecraft.player.getGameProfile().getName(), 132, 29, 76, 32);
        hoursBox = field(UiText.text("hours"), "12", 216, 29, 29, 3);
        hoursBox.setFilter(s -> s.matches("[0-9]{0,3}"));
        textBox = field(UiText.text("description"), "", 12, 56, 233, 300);
        button(UiText.text("back_to_board"), 10, 117, 80, () -> send("board"));
        button(UiText.text("publish"), 137, 117, 109, true, () ->
            send("publish", "", hoursBox.getValue().isEmpty() ? 0 : Integer.parseInt(hoursBox.getValue())));
    }

    private void submission() {
        textBox = field(UiText.text("comment"), "", 12, 47, 233, 300);
        button(UiText.text("back_to_board"), 10, 117, 80, () -> send("board"));
        button(UiText.text("submit_items"), 137, 117, 109, true, () -> send("deliver"));
    }

    private void detail() {
        CompoundTag view = menu.view;
        String state = view.getString("State");
        String status = status(state);
        List<String> info = new ArrayList<>();
        info.add(status + " · " + view.getString("Alias"));
        double minutes = Math.max(0, view.getLong("Deadline") - System.currentTimeMillis()) / 60_000.0;
        info.add(UiText.text("stage_ends_in") + (int)Math.ceil(minutes) + UiText.text("min_time_allowed") + view.getInt("Hours") + UiText.text("h"));
        info.add(view.getString("Description"));
        info.add(UiText.text("required") + OrderText.items(view, "Required", minecraft.level.registryAccess())); info.add(UiText.text("reward") + OrderText.items(view, "Reward", minecraft.level.registryAccess()));
        if (!view.getString("WorkerName").isEmpty()) info.add(UiText.text("contractor") + view.getString("WorkerName"));
        if (state.equals("review")) {
            info.add(UiText.text("submitted") + OrderText.items(view, "Goods", minecraft.level.registryAccess())); info.add(UiText.text("comment_2") + view.getString("Comment"));
        }
        if (!view.getString("Reason").isEmpty()) info.add(UiText.text("revisions_requested") + view.getString("Reason"));
        detailLines = info.stream().flatMap(s -> font.split(Component.literal(s), 234).stream()).toList();
        if (detailLines.size() > DETAIL_ROWS) {
            button("↑", 193, 168, 24, () -> scrollDetails(-5));
            button("↓", 222, 168, 24, () -> scrollDetails(5));
        }
        button(UiText.text("back_to_board"), 10, 195, 75, () -> send("board"));
        if (menu.station == null) return;
        if (state.equals("open") && !view.getBoolean("Mine")) button(UiText.text("accept_order"), 91, 195, 77, true, () -> send("take"));
        if (state.equals("taken") && view.getBoolean("Taken")) button(UiText.text("submit_order"), 91, 195, 77, true, () -> send("submit"));
        if (view.getBoolean("Mine")) {
            if (state.equals("review")) button(UiText.text("review"), 91, 195, 77, true, () -> send("review"));
            button(UiText.text("cancel"), 174, 195, 72, () -> send("cancel"));
        }
    }

    private void decision() {
        boolean review = menu.mode.equals("review");
        if (review) {
            button(UiText.text("accept_and_pay"), 10, 24, 236, true, () -> send("decide", "", -1));
            textBox = field(UiText.text("reason_for_revision"), "", 13, 59, 229, 240);
            decideRow(77, 0);
        }
        decideRow(121, 2);
        decideRow(162, 4);
        button(UiText.text("back_to_board"), 10, 195, 80, () -> send("board"));
    }

    private void decideRow(int y, int action) {
        button(UiText.text("items_to_contractor"), 10, y, 115, () -> send("decide", "", action));
        button(UiText.text("items_to_issuer"), 131, y, 115, () -> send("decide", "", action + 1));
    }

    private void scrollDetails(int delta) {
        lineOffset = Math.clamp(lineOffset + delta, 0, Math.max(0, detailLines.size() - DETAIL_ROWS));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (menu.mode.equals("detail") && dy != 0) {
            scrollDetails(-(int) Math.signum(dy) * 3);
            return true;
        }
        return super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
        FieldUi.shade(g, width, height);
        renderBg(g, partial, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        FieldUi.terminalPanel(g, leftPos, topPos, imageWidth, imageHeight);
        int footer = switch (menu.mode) {
            case "create", "submit" -> 135;
            default -> 190;
        };
        g.fill(leftPos + 10, topPos + footer, leftPos + imageWidth - 10, topPos + footer + 1, 0x80588378);
        for (EditBox field : fields) {
            int x = field.getX(), y = field.getY();
            g.fill(x - 2, y - 2, x + field.getWidth() + 2, y + field.getHeight() - 1, 0x9C172325);
            g.fill(x - 2, y + field.getHeight() - 2, x + field.getWidth() + 2, y + field.getHeight() - 1,
                    field.isFocused() ? ACCENT : 0x935C8277);
        }
        for (var slot : menu.slots) {
            int x = leftPos + slot.x, y = topPos + slot.y;
            FieldUi.slot(g, x, y);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        switch (menu.mode) {
            case "board" -> {
                heading(g, menu.station == null ? UiText.text("accepted_orders") : UiText.text("order_board"));
                if (!emptyBoard.isEmpty()) g.drawCenteredString(font, emptyBoard, imageWidth / 2, 98, MUTED);
                if (boardPages > 1) g.drawCenteredString(font, (page + 1) + "/" + boardPages, imageWidth / 2, 176, MUTED);
            }
            case "detail" -> {
                heading(g, font.plainSubstrByWidth(menu.view.getString("Title"), imageWidth - 24));
                for (int i = 0; i < DETAIL_ROWS && lineOffset + i < detailLines.size(); i++) {
                    g.drawString(font, detailLines.get(lineOffset + i), 10, 26 + i * 10, TEXT, false);
                }
            }
            case "create" -> {
                heading(g, UiText.text("new_order"));
                text(g, UiText.text("name"), 12, 19); text(g, UiText.text("alias"), 132, 19); text(g, UiText.text("hours"), 216, 19);
                text(g, UiText.text("description"), 12, 45);
                text(g, UiText.text("advance"), 10, 78); text(g, UiText.text("request"), 9, 102);
            }
            case "submit" -> {
                heading(g, UiText.text("order_submission"));
                text(g, UiText.text("comment"), 12, 36);
                text(g, UiText.text("delivery"), 10, 78);
            }
            case "review", "cancel" -> {
                heading(g, menu.mode.equals("review") ? UiText.text("review_submission") : UiText.text("cancel_order"));
                if (menu.mode.equals("review")) text(g, UiText.text("request_changes_reason"), 10, 47);
                text(g, UiText.text("close_advance_to_issuer"), 10, 108);
                text(g, UiText.text("close_advance_to_contractor"), 10, 149);
            }
        }
    }

    private void heading(GuiGraphics g, String value) {
        g.drawString(font, value, 10, 8, 0xFFBDE6DA, false);
    }

    private void text(GuiGraphics g, String value, int x, int y) { g.drawString(font, value, x, y, TEXT, false); }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (getFocused() instanceof EditBox field && field.isFocused() && key != 256) {
            return field.keyPressed(key, scanCode, modifiers) || key != 258;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
    }
}
