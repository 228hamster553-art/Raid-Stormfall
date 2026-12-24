package dev.raidstormfall;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class LocationsScreen extends AbstractContainerScreen<LocationsMenu> {
    private record Label(String text, int x, int y) {}
    private final List<Label> labels = new ArrayList<>();
    private int page;
    private int mapChoice;
    private boolean weighted;
    private boolean deleteArmed;
    private final Set<String> members = new LinkedHashSet<>();
    private String groupName;

    private LocationsScreen(LocationsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 294;
        imageHeight = menu.mode == LocationsMenu.EDIT ? 222 : 208;
        weighted = menu.view.getBoolean("Weighted");
        groupName = menu.view.getString("Name");
        if (menu.mode == LocationsMenu.GROUP_EDIT && !menu.view.getString("Id").isEmpty()) {
            for (Tag entry : menu.view.getList("Rows", Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) entry;
                if (RaidLocations.key(row.getString("Group")).equals(menu.view.getString("Id"))) members.add(row.getString("Id"));
            }
        }
        ListTag maps = menu.view.getList("Maps", Tag.TAG_COMPOUND);
        for (int i = 0; i < maps.size(); i++) {
            if (maps.getCompound(i).getString("Id").equals(menu.view.getString("Map"))) mapChoice = i + 1;
        }
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(LocationsMenu.TYPE.get(), LocationsScreen::new);
    }

    @Override protected void init() {
        super.init();
        labels.clear();
        switch (menu.mode) {
            case LocationsMenu.EDIT -> edit();
            case LocationsMenu.GROUPS -> groups();
            case LocationsMenu.GROUP_EDIT -> editGroup();
            default -> list();
        }
    }

    private void list() {
        boolean admin = menu.mode == LocationsMenu.LIST;
        ListTag rows = menu.view.getList("Rows", Tag.TAG_COMPOUND);
        label(admin ? UiText.text("overworld_locations") : UiText.text("choose_a_drop_point_or_group"), 10, 23);
        if (rows.isEmpty()) label(UiText.text(admin ? "no_locations_yet" : "locations.no_access"), 10, 54);
        for (int i = page * 6; i < Math.min(rows.size(), (page + 1) * 6); i++) {
            CompoundTag row = rows.getCompound(i);
            int price = row.getInt("Price");
            String name = (row.getBoolean("GroupChoice") ? UiText.text("group") : "") + row.getString("Name");
            if (!admin && price > 0) name += " · " + (row.getString("PriceItem").equals(BunkerEconomy.PRICE_ID)
                    ? UiText.text("locations.cd_cost", price) : price+" × "+row.getString("PriceItem"));
            if (admin && !row.getString("Group").isEmpty()) name += " · " + row.getString("Group");
            name = font.plainSubstrByWidth(name, 258);
            button(name, 10, 39 + 21 * (i % 6), 274, () -> send("choose", row.getString("Choice")));
        }
        if (page > 0) button("‹", 10, 180, 28, () -> { page--; rebuildWidgets(); });
        if ((page + 1) * 6 < rows.size()) button("›", 43, 180, 28, () -> { page++; rebuildWidgets(); });
        if (admin) {
            button(UiText.text("locations.groups"), 83, 180, 83, () -> send("groups", ""));
            button(UiText.text("new_location"), 172, 180, 112, () -> send("new", ""));
        }
    }

    private void groups() {
        ListTag groups = menu.view.getList("Groups", Tag.TAG_COMPOUND);
        label(UiText.text("locations.groups"), 10, 23);
        if (groups.isEmpty()) label(UiText.text("locations.groups_empty"), 10, 54);
        for (int i = page * 6; i < Math.min(groups.size(), (page + 1) * 6); i++) {
            CompoundTag group = groups.getCompound(i);
            String name = group.getString("Name") + " · " + group.getInt("Count");
            button(font.plainSubstrByWidth(name, 258), 10, 39 + 21 * (i % 6), 274,
                    () -> send("choose", group.getString("Id")));
        }
        button(UiText.text("back_to_list"), 10, 180, 73, () -> send("back", ""));
        if (page > 0) button("‹", 90, 180, 28, () -> { page--; rebuildWidgets(); });
        if ((page + 1) * 6 < groups.size()) button("›", 123, 180, 28, () -> { page++; rebuildWidgets(); });
        button(UiText.text("locations.group_new"), 172, 180, 112, () -> send("new", ""));
    }

    private void editGroup() {
        EditBox name = field(UiText.text("locations.group_name"), groupName, 10, 23, 164, 32);
        name.setResponder(value -> groupName = value);
        FieldButton mode = new FieldButton(leftPos + 181, topPos + 32, 103, 17,
                weighted ? UiText.text("weighted") : UiText.text("equal_odds"), FieldButton.AMBER, false, () -> {}) {
            @Override public void onPress() {
                weighted = !weighted;
                setMessage(Component.literal(weighted ? UiText.text("weighted") : UiText.text("equal_odds")));
            }
        };
        addRenderableWidget(mode);
        label(UiText.text("locations.group_members"), 10, 54);
        ListTag rows = menu.view.getList("Rows", Tag.TAG_COMPOUND);
        if (rows.isEmpty()) label(UiText.text("no_locations_yet"), 10, 76);
        for (int i = page * 5; i < Math.min(rows.size(), (page + 1) * 5); i++) {
            CompoundTag row = rows.getCompound(i);
            String id = row.getString("Id");
            String group = row.getString("Group");
            String text = row.getString("Name");
            if (!group.isEmpty() && !RaidLocations.key(group).equals(menu.view.getString("Id"))) text += " · " + group;
            String label = font.plainSubstrByWidth(text, 238);
            addRenderableWidget(new FieldButton(leftPos + 10, topPos + 66 + 19 * (i % 5), 274, 17,
                    membershipLabel(id, label), FieldButton.AMBER, false, () -> {}) {
                @Override public void onPress() {
                    if (!members.remove(id)) members.add(id);
                    setMessage(Component.literal(membershipLabel(id, label)));
                }
            });
        }
        if (page > 0) button("‹", 10, 163, 28, () -> { page--; rebuildWidgets(); });
        if ((page + 1) * 5 < rows.size()) button("›", 43, 163, 28, () -> { page++; rebuildWidgets(); });
        button(UiText.text("back"), 10, 183, 73, () -> send("back", ""));
        if (!menu.view.getString("Id").isEmpty()) {
            addRenderableWidget(new FieldButton(leftPos + 90, topPos + 183, 108, 17,
                    UiText.text("locations.group_dissolve"), FieldButton.AMBER, false, () -> {}) {
                @Override public void onPress() {
                    if (deleteArmed) send("dissolve", "");
                    else { deleteArmed = true; setMessage(UiText.component("confirm")); }
                }
            });
        }
        button(UiText.text("save"), 204, 183, 80, () -> {
            List<String> fields = new ArrayList<>();
            fields.add(groupName);
            fields.add(weighted ? "1" : "0");
            fields.addAll(members);
            send("save", String.join("|", fields));
        });
    }

    private String membershipLabel(String id, String label) {
        return (members.contains(id) ? "[✓] " : "[ ] ") + label;
    }

    private void edit() {
        CompoundTag row = menu.view;
        BlockPos pos = BlockPos.of(row.getLong("Pos"));
        EditBox id = field("ID", row.getString("Id"), 10, 23, 86, 24);
        EditBox name = field(UiText.text("name"), row.getString("Name"), 103, 23, 181, 40);
        EditBox x = field("X", Integer.toString(pos.getX()), 10, 51, 86, 9);
        EditBox y = field("Y", Integer.toString(pos.getY()), 103, 51, 86, 9);
        EditBox z = field("Z", Integer.toString(pos.getZ()), 198, 51, 86, 9);
        EditBox price = field(UiText.text("locations.travel_price"), Integer.toString(row.getInt("Price")), 10, 79, 124, 9);
        price.setFilter(value -> value.matches("[0-9]{0,9}"));
        EditBox unlock = field(UiText.text("locations.unlock_price"), Integer.toString(row.getInt("UnlockPrice")), 142, 79, 142, 9);
        unlock.setFilter(value -> value.matches("[0-9]{0,9}"));
        String paymentId = row.getString("PriceItem");
        if (row.getInt("Price") == 0 && (paymentId.isEmpty() || paymentId.equals("minecraft:air"))) {
            paymentId = BunkerEconomy.PRICE_ID;
        }
        EditBox item = field(UiText.text("payment_item"), paymentId, 10, 107, 173, 128);
        button(UiText.text("locations.cd_currency"), 190, 117, 94, () -> item.setValue(BunkerEconomy.PRICE_ID));
        EditBox group = field(UiText.text("group_name_optional"), row.getString("Group"), 10, 135, 174, 32);
        EditBox weight = field(UiText.text("weight"), Integer.toString(row.getInt("Weight")), 191, 135, 38, 5);
        addRenderableWidget(new FieldButton(leftPos + 234, topPos + 145, 50, 17,
                weighted ? UiText.text("weighted") : UiText.text("equal_odds"), FieldButton.AMBER, false, () -> {}) {
                @Override public void onPress() {
                    weighted = !weighted;
                    setMessage(Component.literal(weighted ? UiText.text("weighted") : UiText.text("equal_odds")));
                }
            });
        ListTag maps = row.getList("Maps", Tag.TAG_COMPOUND);
        FieldButton map = new FieldButton(leftPos + 38, topPos + 169, 218, 17, mapLabel(maps),
                FieldButton.AMBER, false, () -> {}) {
            @Override public void onPress() { changeMap(maps, 1, this); }
        };
        addRenderableWidget(map);
        if (!maps.isEmpty()) {
            button("‹", 10, 169, 24, () -> changeMap(maps, -1, map));
            button("›", 260, 169, 24, () -> changeMap(maps, 1, map));
        }
        button(UiText.text("back_to_list"), 10, 195, 75, () -> send("back", ""));
        if (!row.getString("Id").isEmpty()) {
            FieldButton remove = new FieldButton(leftPos + 90, topPos + 195, 90, 17, UiText.text("delete_2"),
                    FieldButton.AMBER, false, () -> {}) {
                @Override public void onPress() {
                    if (deleteArmed) send("delete", "");
                    else { deleteArmed = true; setMessage(UiText.component("confirm")); }
                }
            };
            addRenderableWidget(remove);
        }
        button(UiText.text("save"), 189, 195, 95, () -> {
            String mapId = mapChoice == 0 ? "" : maps.getCompound(mapChoice - 1).getString("Id");
            send("save", String.join("|", id.getValue(), name.getValue(), x.getValue(), y.getValue(), z.getValue(),
                    item.getValue(), price.getValue(), group.getValue(), weight.getValue(), weighted ? "1" : "0", mapId, unlock.getValue()));
        });
    }

    private void changeMap(ListTag maps, int direction, FieldButton display) {
        mapChoice = Math.floorMod(mapChoice + direction, maps.size() + 1);
        display.setMessage(Component.literal(mapLabel(maps)));
    }

    private String mapLabel(ListTag maps) {
        return mapChoice == 0 ? UiText.text("map_default") : UiText.text("map") + maps.getCompound(mapChoice - 1).getString("Name");
    }

    private EditBox field(String label, String value, int x, int y, int width, int limit) {
        label(label, x, y);
        var box = new EditBox(font, leftPos + x, topPos + y + 10, width, 15, Component.literal(label));
        box.setMaxLength(limit);
        box.setFilter(text -> !text.contains("|"));
        box.setValue(value);
        return addRenderableWidget(box);
    }

    private FieldButton button(String text, int x, int y, int width, Runnable action) {
        return addRenderableWidget(new FieldButton(leftPos + x, topPos + y, width, 17, text, 0xFF7CBAB1, false, action));
    }

    private void label(String text, int x, int y) { labels.add(new Label(text, x, y)); }

    private void send(String action, String value) {
        PacketDistributor.sendToServer(new LocationsMenu.Action(menu.containerId, action, value));
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (getFocused() instanceof EditBox field && field.isFocused() && key != 256) {
            return field.keyPressed(key, scan, modifiers) || key != 258;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override public void renderBackground(GuiGraphics graphics, int x, int y, float partial) {
        FieldUi.shade(graphics, width, height);
        renderBg(graphics, partial, x, y);
    }

    @Override protected void renderBg(GuiGraphics graphics, float partial, int x, int y) {
        FieldUi.terminalPanel(graphics, leftPos, topPos, imageWidth, imageHeight);
    }

    @Override protected void renderLabels(GuiGraphics graphics, int x, int y) {
        graphics.drawString(font, title, 10, 8, 0xFFBDE6DA, false);
        for (Label label : labels) {
            graphics.drawWordWrap(font, Component.literal(label.text), label.x, label.y,
                    imageWidth - label.x - 10, 0xFFD5E2DD);
        }
    }
}
