package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class EquipmentScreen extends AbstractContainerScreen<EquipmentMenu> {
    private record Cursor(int from, int to, long time, double x, double y) {}
    private static Cursor nextCursor;
    private static boolean keepLootTab;
    private boolean editingLoot;
    private boolean choosingProfile;
    private int profilePage;
    private static final int TEXT = 0xFFE2E9DF;
    private record Label(String text, int x, int y) {}
    private final List<Label> labels = new ArrayList<>();
    private int listPage;
    private int entryIndex;
    private boolean invalidLootRange;
    private int repairMode;
    private static final String[] REPAIR_LABELS = {
        "repair_server_default", "repair_at_next_raid_start", "repair_when_the_raid_ends"
    };
    private long holdStart = -1;
    private final List<FieldButton> modeButtons = new ArrayList<>();
    private CrateLock.Mode selectedMode;
    private EditBox codeInput;
    private EditBox hackSetting;
    private FieldButton confirmCode;
    private int throttle;
    private boolean draggingSample;
    private FieldButton holdButton;

    private EquipmentScreen(EquipmentMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = menu.kind==EquipmentMenu.LOOT?312:282;
        editingLoot=keepLootTab;
        imageHeight = switch (menu.kind) {
            case EquipmentMenu.CRATE -> 156;
            case EquipmentMenu.LOOT -> 246;
            case EquipmentMenu.LOOT_ITEM -> 208;
            default -> 214;
        };
        selectedMode = CrateLock.Mode.fromSaved(menu.view.getInt("Mode"));
        entryIndex = menu.view.getInt("EditingIndex");
        repairMode = Math.clamp(menu.view.getInt("RepairMode"), 0, REPAIR_LABELS.length - 1);
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(EquipmentMenu.TYPE.get(), EquipmentScreen::new);
        event.register(RaiderCrates.LOOT_MENU.get(), CorpseScreen::create);
    }

    @Override
    protected void init() {
        super.init();
        Cursor cursor = nextCursor;
        if (menu.kind == EquipmentMenu.LOOT && cursor != null && menu.containerId != cursor.from()
                && menu.variant == cursor.to() && Util.getMillis() - cursor.time() < 5000) {
            nextCursor = null;
            GLFW.glfwSetCursorPos(minecraft.getWindow().getWindow(), cursor.x(), cursor.y());
        }
        labels.clear();
        modeButtons.clear();
        codeInput = null;
        confirmCode = null;
        switch (menu.kind) {
            case EquipmentMenu.LIFTS -> liftList();
            case EquipmentMenu.LIFT -> lift();
            case EquipmentMenu.LOOT -> loot();
            case EquipmentMenu.LOOT_ITEM -> sample();
            case EquipmentMenu.CRATE -> crate();
            default -> {}
        }
    }

    private void liftList() {
        var rows = menu.view.getList("Lifts", Tag.TAG_COMPOUND);
        if (rows.isEmpty()) label(UiText.text("equipment.legacy_elevator_unavailable"), 10, 39);
        for (int i = listPage * 7; i < Math.min(rows.size(), (listPage + 1) * 7); i++) {
            CompoundTag row = rows.getCompound(i);
            BlockPos pos = BlockPos.of(row.getLong("Pos"));
            button(Lifts.title(row).getString() + " · " + pos.toShortString(), 10, 29 + (i % 7) * 21, 262,
                    () -> send("select", Long.toString(pos.asLong())));
        }
        if (listPage > 0) button(UiText.text("back"), 10, 183, 65, () -> { listPage--; rebuildWidgets(); });
        if ((listPage + 1) * 7 < rows.size()) button(UiText.text("next"), 207, 183, 65, () -> { listPage++; rebuildWidgets(); });
    }

    private void lift() {
        CompoundTag v = menu.view;
        label(menu.pos.toShortString(), 10, 23);
        EditBox name = field(UiText.text("name"), Lifts.title(v).getString(), 10, 38, 262, 32);
        EditBox wait = integer(UiText.text("call_s"), v.getInt("Wait"), 10, 66, 80);
        EditBox confirm = integer(UiText.text("confirm_s"), v.getInt("Confirm"), 100, 66, 88);
        EditBox depart = integer(UiText.text("departure_s"), v.getInt("Depart"), 198, 66, 74);
        EditBox min = integer(UiText.text("earliest_breakdown_s"), v.getInt("BreakMin"), 10, 94, 80);
        EditBox max = integer(UiText.text("latest_breakdown_s"), v.getInt("BreakMax"), 100, 94, 88);
        EditBox sound = integer(UiText.text("sound_0_1"), v.getBoolean("SoundOff") ? 0 : 1, 198, 94, 74);
        EditBox item = field(UiText.text("payment_item"), v.getString("PriceItem"), 10, 122, 178, 128);
        EditBox price = integer(UiText.text("quantity"), v.getInt("Price"), 198, 122, 74);
        label(UiText.text("breakdown_0_0_disables_it_a_price_of_0_is_free"), 10, 151);
        addRenderableWidget(new FieldButton(leftPos + 10, topPos + 163, 262, 17,
                UiText.text(REPAIR_LABELS[repairMode]), FieldButton.AMBER, false, () -> {}) {
            @Override public void onPress() {
                repairMode = (repairMode + 1) % REPAIR_LABELS.length;
                setMessage(Component.literal(UiText.text(REPAIR_LABELS[repairMode])));
            }
        });
        button(UiText.text("back_to_list"), 10, 187, 80, () -> send("back", ""));
        button(UiText.text("save_elevator"), 156, 187, 116, () ->
                send("save", fields(name, wait, confirm, depart, min, max, item, price, sound) + "|" + repairMode));
    }

    private void loot() {
        var settings=menu.view;
        if(choosingProfile){
            profilePicker(settings.getInt("LastProfile"));
            return;
        }
        button("‹",10,31,20,()->variant(-1));
        var profile=field(UiText.text("equipment.profile_id"),Integer.toString(menu.variant),36,23,56,5);
        profile.setFilter(input->input.matches("[0-9]{0,5}"));
        button("›",98,31,20,()->variant(1));
        button(UiText.text("equipment.open_profile"),125,31,62,()->{
            if(!profile.getValue().isBlank())openVariant(Integer.parseInt(profile.getValue()));
        });
        String name=settings.getString("Name");
        label(font.plainSubstrByWidth(name.isBlank()?UiText.text("equipment.crate_number",menu.variant):name,106),194,22);
        button(UiText.text("equipment.profile_count",menu.variant,settings.getInt("LastProfile")),191,31,111,()->{
            choosingProfile=true;
            profilePage=(menu.variant-1)/30;
            rebuildWidgets();
        });
        button(UiText.text("equipment.crate_settings"),10,51,141,()->lootTab(false));
        button(UiText.text("equipment.crate_loot_tab"),157,51,145,()->lootTab(true));
        if(editingLoot)lootItems();
        else lootSettings();
    }

    private void profilePicker(int last){
        int first=profilePage*30+1;
        label(UiText.text("equipment.choose_profile"),10,31);
        for(int id=first;id<=Math.min(last,first+29);id++){
            int profile=id,index=id-first;
            button((id==menu.variant?"* ":"")+id,10+(index%6)*49,49+(index/6)*22,46,()->{
                choosingProfile=false;
                if(profile==menu.variant)rebuildWidgets();
                else openVariant(profile);
            });
        }
        if(profilePage>0)button("<",10,168,35,()->{ profilePage--; rebuildWidgets(); });
        if(first+29<last)button(">",56,168,35,()->{ profilePage++; rebuildWidgets(); });
        button(UiText.text("back"),211,168,91,()->{ choosingProfile=false; rebuildWidgets(); });
    }

    private void lootTab(boolean items){
        editingLoot=items;
        keepLootTab=items;
        rebuildWidgets();
    }

    private void lootSettings(){
        var v=menu.view;
        EditBox name=field(UiText.text("name"),v.getString("Name"),10,85,162,40);
        name.setFilter(value->!value.contains("|"));
        button(UiText.text("equipment.create_profile"),178,84,59,()->send("createProfile",name.getValue()));
        button(UiText.text("equipment.copy_profile"),243,84,59,()->send("copyProfile",name.getValue()));
        EditBox min=integer(UiText.text("min_rolls"),v.getInt("Min"),10,115,67);
        EditBox max=integer(UiText.text("equipment.max_rolls"),v.getInt("Max"),83,115,67);
        hackSetting=integer(UiText.text("hack_s"),v.getInt("Hack"),156,115,65);
        EditBox hold=integer(UiText.text("hold_s"),v.getInt("Hold"),227,115,75);
        int[] access={Math.clamp(v.getInt("Access"),0,2)}, restock={Math.clamp(v.getInt("Restock"),0,2)};
        boolean[] unique={v.getBoolean("Unique")};
        for(var mode:CrateLock.Mode.values()){
            int col=mode.ordinal()%3,row=mode.ordinal()/3;
            var widget=new FieldButton(leftPos+10+col*98,topPos+139+row*18,95,16,
                    UiText.text(mode.label),FieldButton.AMBER,false,()->selectMode(mode));
            modeButtons.add(addRenderableWidget(widget));
        }
        selectMode(selectedMode);
        EditBox minutes=integer(UiText.text("equipment.restock_minutes"),
                v.contains("RestockMinutes")?v.getInt("RestockMinutes"):30,239,197,63);
        minutes.setEditable(restock[0]==1);
        cycle(10,177,142,"equipment.crate_access.",access,3,()->{});
        cycle(158,177,144,"equipment.crate_restock.",restock,3,()->minutes.setEditable(restock[0]==1));
        addRenderableWidget(new FieldButton(leftPos+10,topPos+197,215,17,
                UiText.text("equipment.crate_unique."+unique[0]),FieldButton.AMBER,false,()->{}){
            @Override public void onPress(){
                unique[0]=!unique[0];
                setMessage(Component.literal(UiText.text("equipment.crate_unique."+unique[0])));
            }
        });
        button(UiText.text("equipment.crate_save_settings"),10,221,292,()->{
            if(checkLootRange(min,max,0))send("table",fields(min,max)+"|"+selectedMode.ordinal()+"|"
                    +fields(hackSetting,hold,name)+"|"+access[0]+"|"+restock[0]+"|"+minutes.getValue()+"|"+(unique[0]?1:0));
        });
    }

    private void cycle(int x,int y,int width,String key,int[] value,int count,Runnable changed){
        addRenderableWidget(new FieldButton(leftPos+x,topPos+y,width,17,UiText.text(key+value[0]),FieldButton.AMBER,false,()->{}){
            @Override public void onPress(){
                value[0]=(value[0]+1)%count;
                setMessage(Component.literal(UiText.text(key+value[0])));
                changed.run();
            }
        });
    }

    private void lootItems(){
        var entries=menu.view.getList("Entries",Tag.TAG_COMPOUND);
        entryIndex=Math.clamp(entryIndex,0,Math.min(entries.size(),RaiderCrates.LIMIT-1));
        boolean adding=entryIndex==entries.size();
        var entry=entries.getCompound(entryIndex);
        int page=entryIndex/4;
        for(int i=page*4;i<Math.min(entries.size()+1,(page+1)*4);i++){
            int index=i;
            if(index>=RaiderCrates.LIMIT)break;
            var row=entries.getCompound(index);
            var label=index==entries.size()?UiText.text("new_entry"):
                    (index+1)+"  "+row.getString("Item")+"  ×"+row.getInt("Min")+"–"+row.getInt("Max");
            var itemButton=new FieldButton(leftPos+10,topPos+75+(i%4)*19,292,17,
                    font.plainSubstrByWidth(label,280),FieldButton.AMBER,index==entryIndex,
                    ()->{entryIndex=index;rebuildWidgets();});
            addRenderableWidget(itemButton);
        }
        button("‹",10,152,25,()->movePage(-1));
        label((page+1)+" / "+Math.ceilDiv(Math.min(entries.size()+1,RaiderCrates.LIMIT),4),43,157);
        button("›",92,152,25,()->movePage(1));
        EditBox item=field(UiText.text("item"),adding?"minecraft:iron_ingot":entry.getString("Item"),10,181,125,128);
        EditBox weight=integer(UiText.text("weight"),adding?1:entry.getInt("Weight"),141,181,37);
        EditBox low=integer(UiText.text("equipment.min_items"),adding?1:entry.getInt("Min"),184,181,32);
        EditBox high=integer(UiText.text("equipment.max_items"),adding?1:entry.getInt("Max"),222,181,32);
        EditBox chance=chance(entry,260,181,42);
        label(UiText.text("equipment.chance_hint"),10,206);
        button(adding?UiText.text("add_by_id"):UiText.text("equipment.save_loot_row"),10,221,106,()->{
            if(checkLootRange(low,high,1))send("entry",entryIndex+"|"+fields(item,weight,low,high,chance));
        });
        button(UiText.text("from_inventory"),122,221,102,()->send("sample",Integer.toString(entryIndex)));
        if(!adding)button(UiText.text("delete"),230,221,72,()->send("remove",Integer.toString(entryIndex)));
    }

    private void movePage(int delta){
        int last=Math.min(menu.view.getList("Entries",Tag.TAG_COMPOUND).size(),RaiderCrates.LIMIT-1);
        entryIndex=Math.clamp(entryIndex/4+delta,0,last/4)*4;
        rebuildWidgets();
    }

    private void sample() {
        label(UiText.text("drag_an_item_into_the_sample_slot_or_shift_click_it"), 10, 24);
        label(UiText.text("sample"), 10, 44);
        EditBox weight = integer(UiText.text("weight"), menu.view.getInt("Weight"), 55, 47, 60);
        EditBox min = integer(UiText.text("min_quantity"), menu.view.getInt("Min"), 126, 47, 34);
        EditBox max = integer(UiText.text("max_quantity"), menu.view.getInt("Max"), 170, 47, 35);
        EditBox chance = chance(menu.view, 218, 47, 53);
        label(UiText.text("equipment.chance_hint"), 10, 74);
        button(UiText.text("back_to_loot"), 10, 87, 75, () -> send("back", ""));
        button(UiText.text("save_sample"), 144, 87, 128, () -> {
            if (checkLootRange(min, max, 1)) send("sampleSave", fields(weight, min, max, chance));
        });
    }

    private boolean checkLootRange(EditBox min, EditBox max, int allowedMinimum) {
        try {
            int low = Integer.parseInt(min.getValue()), high = Integer.parseInt(max.getValue());
            invalidLootRange = low < allowedMinimum || high < low || high > RaiderCrates.LOOT_MAX;
        } catch (NumberFormatException ignored) {
            invalidLootRange = true;
        }
        return !invalidLootRange;
    }

    private void selectMode(CrateLock.Mode mode) {
        selectedMode = mode;
        for (int i = 0; i < modeButtons.size(); i++) modeButtons.get(i).selected(i == mode.ordinal());
        hackSetting.setEditable(mode.hasCode());
        hackSetting.setTextColor(mode.hasCode() ? TEXT : 0xFF949D95);
    }

    private EditBox chance(CompoundTag row, int x, int y, int width) {
        var input = field(UiText.text("equipment.chance"), row.contains("Chance") ? java.math.BigDecimal.valueOf(row.getDouble("Chance")).stripTrailingZeros().toPlainString() : "",
                x, y, width, 6);
        input.setFilter(value -> value.matches("[0-9]{0,3}([.,][0-9]{0,2})?"));
        return input;
    }

    private void variant(int offset) {
        int target = Math.clamp(menu.variant + offset, 1, Math.max(RaiderCrates.VARIANTS, menu.view.getInt("LastProfile")));
        openVariant(target);
    }

    private void openVariant(int target){
        if(target==menu.variant||target<1||target>menu.view.getInt("LastProfile"))return;
        nextCursor = new Cursor(menu.containerId, target, Util.getMillis(), minecraft.mouseHandler.xpos(), minecraft.mouseHandler.ypos());
        send("variant", Integer.toString(target));
    }

    private void moveEntry(int delta) {
        int size = menu.view.getList("Entries", Tag.TAG_COMPOUND).size();
        entryIndex = Math.clamp(entryIndex + delta, 0, size);
        rebuildWidgets();
    }

    private void crate() {
        switch (menu.view.getInt("Stage")) {
            case 0 -> {
                label(UiText.text("hold_the_clamp_button"), 12, 41);
                FieldButton holdButton = new FieldButton(leftPos + 12, topPos + 64, 166, 20, UiText.text("hold"),
                        FieldButton.AMBER, false, () -> {
                            if (holdStart >= 0) return;
                            holdStart = Util.getMillis();
                            send("hold", "");
                        }).withProgress(() -> holdStart < 0 ? -1
                                : (Util.getMillis() - holdStart) / (menu.view.getInt("Hold") * 1000.0));
                addRenderableWidget(holdButton);
            }
            case 1 -> {
                label(UiText.text("loosen_each_screw_with_three_clicks"), 12, 25);
                for (int screw = 0; screw < CrateLock.SCREW_COUNT; screw++) addRenderableWidget(new LidScrew(screw));
            }
            case 2 -> {
                label(UiText.text("enter_six_digits_or_the_full_rc_code"), 12, 30);
                codeInput = field(UiText.text("access_code"), "", 12, 52, 152, 32);
                codeInput.setHint(Component.literal("RC-00-00-00"));
                confirmCode = new FieldButton(leftPos + 173, topPos + 60, 98, 17, UiText.text("confirm"),
                        FieldButton.AMBER, false, this::submitCode);
                addRenderableWidget(confirmCode);
                if (menu.view.getBoolean("CodePort")) {
                    button(UiText.text("pda_codes"), 12, 125, 91, () -> {
                        onClose();
                        PdaScreen.openCodes();
                    });
                } else {
                    label(UiText.text("pda_codes_require_the_crate_access_port"), 12, 128);
                }
                updateCodeControls();
                if (confirmCode.active) setInitialFocus(codeInput);
            }
            default -> {}
        }
    }

    private int stage() { return menu.view.getInt("Stage"); }

    private void updateCodeControls() {
        boolean ready = menu.hackLeft.get() == 0;
        if (ready && !confirmCode.active) setFocused(codeInput);
        codeInput.setEditable(ready);
        confirmCode.active = ready;
    }

    private void submitCode() {
        if (codeInput != null && menu.hackLeft.get() == 0) send("code", codeInput.getValue());
    }

    private final class LidScrew extends FieldButton {
        private final int screw;

        LidScrew(int screw) {
            super(leftPos + 50 + (screw % 2) * 158, topPos + 50 + (screw / 2) * 49,
                    24, 24, UiText.text("screw") + (screw + 1), AMBER, false, () -> {});
            this.screw = screw;
        }

        @Override
        public void onPress() {
            if (CrateLock.screwTurns(menu.screws.get(), screw) < CrateLock.TURNS) send("screw", Integer.toString(screw));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
            int turns = CrateLock.screwTurns(menu.screws.get(), screw);
            int x = getX() + 12, y = getY() + 12;
            g.fill(x - 10, y - 8, x + 11, y + 9, 0xFF252A26);
            g.fill(x - 8, y - 10, x + 9, y + 11, 0xFF252A26);
            g.fill(x - 6, y - 6, x + 7, y + 7, 0xFF111714);
            if (turns == CrateLock.TURNS) return;
            int metal = isHoveredOrFocused() ? 0xFFDEC18A : 0xFF9BADA2;
            y -= turns;
            g.fill(x - 7, y - 5, x + 8, y + 6, metal);
            g.fill(x - 5, y - 7, x + 6, y + 8, metal);
            g.fill(x - 5, y + 5, x + 6, y + 8, 0xFF52615B);
            for (int step = -4; step <= 4; step++) {
                int dx = turns == 2 ? 0 : step, dy = turns == 0 ? 0 : step;
                g.fill(x + dx, y + dy, x + dx + 2, y + dy + 2, 0xFF252A26);
            }
            if (isHoveredOrFocused()) g.renderOutline(getX(), getY(), getWidth(), getHeight(), AMBER);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (confirmCode != null) updateCodeControls();
        if (holdStart >= 0 && Util.getMillis() - holdStart >= menu.view.getInt("Hold") * 1000L
                && ++throttle % 4 == 0) send("advance", "");
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (menu.kind == EquipmentMenu.LOOT_ITEM && button == 0) {
            draggingSample = menu.getCarried().isEmpty() && hoveredSlot != null && hoveredSlot.index > 0
                    && hoveredSlot.hasItem();
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (menu.kind == EquipmentMenu.LOOT_ITEM && button == 0) {
            var sample = menu.getSlot(0);
            boolean overSample = draggingSample && isHovering(sample.x, sample.y, 16, 16, x, y);
            draggingSample = false;
            boolean handled = super.mouseReleased(x, y, button);
            if (overSample && !menu.getCarried().isEmpty()) {
                slotClicked(sample, sample.index, button, ClickType.PICKUP);
                return true;
            }
            return handled;
        }
        if (holdStart >= 0 && button == 0) {
            holdStart = -1;
            send("release", "");
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (getFocused() instanceof EditBox edit && edit.isFocused() && key != GLFW.GLFW_KEY_ESCAPE) {
            if (edit == codeInput && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
                submitCode();
                return true;
            }
            return edit.keyPressed(key, scan, modifiers) || key != GLFW.GLFW_KEY_TAB;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (holdStart >= 0 && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER
                || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_SPACE)) {
            holdStart = -1;
            send("release", "");
        }
        return super.keyReleased(key, scan, modifiers);
    }

    private EditBox integer(String label, int value, int x, int y, int width) {
        EditBox edit = field(label, Integer.toString(value), x, y, width, 5);
        edit.setFilter(text -> text.matches("[0-9]{0,5}"));
        return edit;
    }

    private EditBox field(String label, String value, int x, int y, int width, int length) {
        label(label, x, y);
        EditBox edit = new EditBox(font, leftPos + x, topPos + y + 9, width, 15, Component.literal(label));
        edit.setMaxLength(length);
        edit.setFilter(text -> text.indexOf('|') < 0);
        edit.setValue(value);
        return addRenderableWidget(edit);
    }

    private String fields(EditBox... fields) {
        return String.join("|", java.util.Arrays.stream(fields).map(EditBox::getValue).toList());
    }

    private void button(String name, int x, int y, int width, Runnable action) {
        addRenderableWidget(new FieldButton(leftPos + x, topPos + y, width, 17, name, FieldButton.AMBER, false, action));
    }

    private void label(String text, int x, int y) { labels.add(new Label(text, x, y)); }

    private void send(String action, String values) {
        PacketDistributor.sendToServer(new EquipmentMenu.Action(menu.containerId, action, values));
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
        FieldUi.shade(g, width, height);
        renderBg(g, partial, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        FieldUi.panel(g, leftPos, topPos, imageWidth, imageHeight, 0xC0212D2B);
        if (menu.kind == EquipmentMenu.CRATE && stage() == CrateLock.Stage.SCREWS.ordinal()) drawLid(g);
        if (menu.kind == EquipmentMenu.LOOT_ITEM) {
            for (var slot : menu.slots) FieldUi.slot(g, leftPos + slot.x, topPos + slot.y);
        }
    }

    private void drawLid(GuiGraphics g) {
        int x = leftPos + 41, y = topPos + 42;
        g.fill(x + 4, y, x + 197, y + 89, 0xFF252D28);
        g.fill(x, y + 4, x + 201, y + 85, 0xFF252D28);
        g.fill(x + 5, y + 5, x + 196, y + 84, 0xFF505C46);
        g.fill(x + 12, y + 11, x + 189, y + 78, 0xFF344036);
        for (int bar = 0; bar < 3; bar++) {
            int ribY = y + 24 + bar * 18;
            g.fill(x + 34, ribY, x + 167, ribY + 4, 0xFF596853);
            g.fill(x + 34, ribY + 4, x + 167, ribY + 6, 0xFF29332A);
        }
        g.fill(x + 78, y + 75, x + 123, y + 88, 0xFF1A231F);
        g.fill(x + 83, y + 77, x + 118, y + 81, 0xFF798276);
        g.fill(x + 88, y + 79, x + 113, y + 85, 0xFF1A231F);
        g.fill(x + 49, y + 14, x + 69, y + 17, 0xFFBA965E);
        g.fill(x + 49, y + 20, x + 80, y + 22, 0xFF899388);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        super.render(g, mouseX, mouseY, partial);
        if (menu.kind == EquipmentMenu.LOOT_ITEM) renderTooltip(g, mouseX, mouseY);
        if (invalidLootRange) {
            int y = topPos + (menu.kind == EquipmentMenu.LOOT ? (editingLoot?206:216) : 74);
            g.fill(leftPos + 9, y - 1, leftPos + imageWidth - 8, y + 9, 0xF017252E);
            g.drawString(font, font.plainSubstrByWidth(UiText.text("equipment.invalid_loot_range"), imageWidth - 19),
                    leftPos + 10, y, 0xFFFF9C7F, false);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 10, 9, FieldButton.AMBER, true);
        for (Label label : labels) g.drawString(font,
                font.plainSubstrByWidth(label.text, imageWidth - label.x - 8), label.x, label.y, TEXT, false);
        if (menu.kind == EquipmentMenu.LOOT_ITEM) {
            var stack = menu.getSlot(0).getItem();
            String text = stack.isEmpty() ? UiText.text("no_sample_selected") : stack.getHoverName().getString();
            g.drawString(font, font.plainSubstrByWidth(text, imageWidth - 20), 10, 110, TEXT, false);
        }
        if (menu.kind != EquipmentMenu.CRATE) return;
        if (stage() == CrateLock.Stage.SCREWS.ordinal()) {
            int remaining = 0;
            for (int i = 0; i < CrateLock.SCREW_COUNT; i++) {
                if (CrateLock.screwTurns(menu.screws.get(), i) < CrateLock.TURNS) remaining++;
            }
            g.drawString(font, UiText.text("screws_remaining") + remaining, 12, 137, TEXT, false);
        } else if (stage() == CrateLock.Stage.CODE.ordinal()) {
            int seconds = menu.hackLeft.get();
            String key = UiText.text("pda_key_s", String.format(java.util.Locale.ROOT, "%02d", menu.view.getInt("Key")));
            g.drawString(font, seconds > 0 ? UiText.text("hacking") + seconds + UiText.text("s") : key, 12, 84, FieldButton.AMBER, false);
            String status = switch (CrateLock.Feedback.values()[menu.feedback.get()]) {
                case NONE -> "";
                case WAIT -> seconds > 0 ? UiText.text("wait_for_the_hack_to_finish") : UiText.text("try_again_in_a_second");
                case FORMAT -> UiText.text("enter_six_digits_for_example_012345");
                case INCORRECT -> UiText.text("incorrect_code_check_the_key_number_in_the_pda");
            };
            if (!status.isEmpty()) g.drawString(font, status, 12, 103, 0xFFFFAA92, false);
        }
    }
}
