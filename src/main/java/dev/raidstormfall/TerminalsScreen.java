package dev.raidstormfall;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = RaidStormfall.ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class TerminalsScreen extends AbstractContainerScreen<TerminalsMenu> {
    private EditBox input;
    private TerminalsMenu.Action submit;
    private boolean confirmingDeploy;
    private boolean copiedForDeploy;
    private long audioEnd;
    private int shopPage;

    TerminalsScreen(TerminalsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 244;
        imageHeight = switch (menu.view) {
            case OWNER -> 198;
            case HEATER -> 112;
            case SHOP, ZONES -> 228;
            default -> 132;
        };
    }

    @SubscribeEvent
    public static void register(RegisterMenuScreensEvent event) {
        event.register(Terminals.MENU.get(), TerminalsScreen::new);
    }

    @Override
    protected void init() {
        super.init();
        if (menu.hasStartup() && audioEnd == 0) {
            audioEnd = net.minecraft.Util.getMillis() + InterfaceBoot.MILLIS;
            var style=BunkerPanelScreen.style();
            if(!customStyle()||!style.contains("sound")||style.getBoolean("sound")) LoadingClient.play();
        }
        int full = imageWidth - 24;
        input = null;
        if (confirmingDeploy) {
            if (!menu.address.isEmpty() && !copiedForDeploy) {
                button(TerminalAppearance.label("copy_address_and_deploy"), 12, 66, full, () -> {
                    minecraft.keyboardHandler.setClipboard(menu.address);
                    send(TerminalsMenu.Action.DEPLOY, "");
                });
            }
            button(copiedForDeploy ? TerminalAppearance.label("code_copied_deploy") : TerminalAppearance.label("deploy_without_copying"), 12, 88, full,
                    () -> send(TerminalsMenu.Action.DEPLOY, ""));
            button(TerminalAppearance.label("go_back"), 12, 110, full, this::backFromDeploy);
            return;
        }
        switch (menu.view) {
            case ELEVATOR -> {
                input(42, 10, false, TerminalsMenu.Action.EVACUATE);
                button(TerminalAppearance.label("go_to_a_terminal_by_code"), 12, 65, full, () -> {
                    if (!input.getValue().isBlank()) send(submit, input.getValue());
                });
                button(TerminalAppearance.label("to_my_bunker"), 12, 87, full, () -> send(submit, ""));
            }
            case LOCKED -> {
                input(46, 32, true, TerminalsMenu.Action.UNLOCK);
                button(TerminalAppearance.label("unlock_terminal"), 12, 72, full, () -> send(submit, input.getValue()));
            }
            case OWNER -> {
                button(TerminalAppearance.label("change_guest_code"), 12, 54, full, () -> send(TerminalsMenu.Action.ROTATE_GUEST, ""));
                input(96, 32, true, TerminalsMenu.Action.PASSWORD);
                button(TerminalAppearance.label("set_password"), 12, 118, full, () -> send(submit, input.getValue()));
                ownerTabs();
            }
            case VISITOR -> actions(64);
            case PASS -> { }
            case SHOP -> shop();
            case ZONES -> zones();
            case HEATER -> button(TerminalAppearance.label("heater.back"), 121, 77, 111, () -> send(TerminalsMenu.Action.RETURN, ""));
        }
    }

    private void shop() {
        var products=BunkerEconomy.Product.values();
        for(int i=shopPage*6;i<Math.min(products.length,(shopPage+1)*6);i++){
            int index=i;
            var product=products[i];
            var line=new FieldButton(leftPos+12,topPos+43+(i%6)*17,imageWidth-24,16,"",FieldButton.AMBER,false,
                    ()->send(TerminalsMenu.Action.BUY,Integer.toString(index))) {
                @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial) {
                    int amount=product==BunkerEconomy.Product.RECYCLER&&menu.freeRecycler.get()!=0?0:product.cost;
                    setMessage(Component.literal((product==BunkerEconomy.Product.LOADOUT_EXTENDED?TerminalAppearance.label(TerminalAppearance.productKey(product)):product.count+" × "+TerminalAppearance.label(TerminalAppearance.productKey(product)))+"  ·  "+amount));
                    super.renderWidget(g,mx,my,partial);
                }
            };
            addRenderableWidget(line);
        }
        if(shopPage>0) button(TerminalAppearance.label("terminal.previous"),12,146,34,()->{shopPage--; rebuildWidgets();});
        if((shopPage+1)*6<products.length) button(TerminalAppearance.label("terminal.next"),198,146,34,()->{shopPage++; rebuildWidgets();});
        input=new EditBox(font,leftPos+12,topPos+166,67,17,UiText.component("economy.amount"));
        input.setMaxLength(9);
        input.setFilter(value->value.matches("[0-9]{0,9}"));
        input.setHint(UiText.component("economy.amount"));
        submit=TerminalsMenu.Action.WITHDRAW;
        addRenderableWidget(input);
        button(TerminalAppearance.label("economy.withdraw"),84,166,148,()->{
            if(!input.getValue().isBlank())send(submit,input.getValue());
        });
        button(TerminalAppearance.label("go_back"), 12, 189, 105, () -> send(TerminalsMenu.Action.RETURN, ""));
        button(TerminalAppearance.label("economy.zones"), 127, 189, 105, () -> send(TerminalsMenu.Action.ZONES, ""));
    }

    private ListTag zoneRows() { return menu.zones.getList("Rows", Tag.TAG_COMPOUND); }

    private void zones() {
        var rows = zoneRows();
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            if (row.getBoolean("Unlocked")) continue;
            String id = row.getString("Id");
            addRenderableWidget(new FieldButton(leftPos + 147, topPos + 44 + i * 28, 83, 15,
                    TerminalAppearance.label("economy.zone_open"), FieldButton.AMBER, false,
                    () -> send(TerminalsMenu.Action.BUY_ZONE, id)));
        }
        int page = menu.zones.getInt("Page");
        int pages = menu.zones.getInt("Pages");
        button(TerminalAppearance.label("go_back"), 12, 189, 95, () -> send(TerminalsMenu.Action.RETURN, ""));
        if (page > 0) button(TerminalAppearance.label("terminal.previous"), 123, 189, 25,
                () -> send(TerminalsMenu.Action.ZONE_PAGE, Integer.toString(page - 1)));
        if (page + 1 < pages) button(TerminalAppearance.label("terminal.next"), 205, 189, 25,
                () -> send(TerminalsMenu.Action.ZONE_PAGE, Integer.toString(page + 1)));
    }

    private void drawBalances(GuiGraphics g) {
        g.drawString(font, UiText.text("economy.credits_balance", menu.wallet()), 12, 28, 0xFFE6B86D, false);
        String cds = UiText.text("economy.drives_balance", menu.drives());
        g.drawString(font, cds, imageWidth - 12 - font.width(cds), 28, 0xFFAEDAE1, false);
    }

    private static String departure(CompoundTag row) {
        int price = row.getInt("Price");
        if (price == 0) return UiText.text("economy.zone_free_departure");
        String currency = row.getString("PriceItem");
        if (currency.equals(BunkerEconomy.PRICE_ID)) return UiText.text("economy.zone_departure", price);
        return UiText.text("economy.zone_item_departure", price, Lifts.item(currency).getDescription().getString());
    }

    private void drawZones(GuiGraphics g) {
        var rows = zoneRows();
        if (rows.isEmpty()) g.drawString(font, UiText.text("economy.zones_empty"), 12, 52, 0xFF99ADA6, false);
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            int y = 44 + i * 28;
            String name = row.getString("Name");
            g.drawString(font, font.plainSubstrByWidth(name, 127), 12, y + 3, 0xFFE4E9E6, false);
            g.drawString(font, font.plainSubstrByWidth(departure(row), 128), 12, y + 14, 0xFF99ADA6, false);
            boolean unlocked = row.getBoolean("Unlocked");
            String price = unlocked ? UiText.text("economy.zone_unlocked") : UiText.text("economy.zone_unlock_price", row.getInt("UnlockPrice"));
            g.drawCenteredString(font, font.plainSubstrByWidth(price, 83), 188, y + (unlocked ? 3 : 16),
                    unlocked ? 0xFFA6E4A5 : 0xFFF9BD83);
            g.fill(12, y + 25, 230, y + 26, 0x80547C75);
        }
        int pages = menu.zones.getInt("Pages");
        if (pages > 1) g.drawCenteredString(font, (menu.zones.getInt("Page") + 1) + "/" + pages, 175, 194, 0xFFAEDAE1);
        String status = menu.zones.getString("Status");
        if (!status.isEmpty()) g.drawString(font, font.plainSubstrByWidth(UiText.text(status), 218), 12, 212,
                status.equals("economy.zone_purchased") ? 0xFFA6E4A5 : 0xFFFFB58F, false);
    }

    boolean customStyle() { return menu.view!=TerminalsMenu.View.ELEVATOR; }

    private void ownerTabs() {
        var style=BunkerPanelScreen.style();
        var tabs=new java.util.LinkedHashSet<String>();
        tabs.addAll(java.util.List.of(style.getString("order").split(",")));
        tabs.addAll(java.util.List.of("raid","orders","heater","shop"));
        tabs.removeAll(java.util.List.of(style.getString("hide").split(",")));
        int i=0;
        for(var tab:tabs) {
            String label=switch(tab) {
                case "raid" -> "deploy";
                case "orders" -> "orders";
                case "heater" -> "heater.title";
                case "shop" -> "economy.shop";
                default -> "";
            };
            if(label.isEmpty()) continue;
            Runnable act=switch(tab) {
                case "raid" -> ()->{ confirmingDeploy=true; copiedForDeploy=codeCopied(); rebuildWidgets(); };
                case "orders" -> ()->send(TerminalsMenu.Action.ORDERS,"");
                case "heater" -> ()->send(TerminalsMenu.Action.HEATER,"");
                default -> ()->send(TerminalsMenu.Action.UPGRADES,"");
            };
            button(TerminalAppearance.label(label),12+(i%2)*112,140+(i/2)*23,108,act);
            i++;
        }
    }

    private void actions(int y) {
        button(TerminalAppearance.label("deploy"), 12, y, 108, () -> {
            confirmingDeploy = true;
            copiedForDeploy = codeCopied();
            rebuildWidgets();
        });
        button(TerminalAppearance.label("orders"), 124, y, 108, () -> send(TerminalsMenu.Action.ORDERS, ""));
    }

    private boolean codeCopied() {
        if (menu.address.isEmpty()) return false;
        String clipboard = minecraft.keyboardHandler.getClipboard().strip();
        return clipboard.equalsIgnoreCase(menu.address) || (!menu.guest.isEmpty() && clipboard.equalsIgnoreCase(menu.guest));
    }

    private void backFromDeploy() {
        confirmingDeploy = false;
        rebuildWidgets();
    }

    @Override public void onClose() {
        if (confirmingDeploy) backFromDeploy();
        else super.onClose();
    }

    private void button(String label, int x, int y, int width, Runnable action) {
        var style=BunkerPanelScreen.style();
        int h=customStyle()&&style.contains("buttons")?Math.clamp(18*style.getInt("buttons")/100,13,22):18;
        addRenderableWidget(new FieldButton(leftPos+x,topPos+y,width,h,label,FieldButton.AMBER,false,action));
    }

    private void input(int y, int length, boolean password, TerminalsMenu.Action action) {
        submit = action;
        input = new EditBox(font, leftPos + 12, topPos + y, imageWidth - 24, 18,
                Component.literal(password ? UiText.text("terminal_password") : UiText.text("terminal_address_or_guest_code")));
        input.setMaxLength(length);
        if (password) {
            input.setFormatter((value, offset) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        } else {
            input.setHint(Component.literal("XS-000-000 / G-0000"));
        }
        addRenderableWidget(input);
        if (menu.view != TerminalsMenu.View.OWNER) setInitialFocus(input);
    }

    private void send(TerminalsMenu.Action action, String text) {
        PacketDistributor.sendToServer(new TerminalsMenu.Request(menu.containerId, action.ordinal(), text));
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (input != null && input.isFocused() && key != GLFW.GLFW_KEY_ESCAPE) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (!input.getValue().isBlank()) send(submit, input.getValue());
                return true;
            }
            if (input.keyPressed(key, scan, modifiers) || minecraft.options.keyInventory.matches(key, scan)) return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
        FieldUi.shade(g, width, height);
        renderBg(g, partial, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        FieldUi.terminalPanel(g, leftPos, topPos, imageWidth, imageHeight);
        if (menu.view == TerminalsMenu.View.HEATER) {
            g.fill(leftPos+12,topPos+24,leftPos+imageWidth-12,topPos+62,0x78182626);
            int length=(imageWidth-36)*menu.charge.get()/Terminals.TOTAL_CHARGE;
            g.fill(leftPos+18,topPos+53,leftPos+imageWidth-18,topPos+56,0xFF2C3D3B);
            g.fill(leftPos+18,topPos+53,leftPos+18+length,topPos+56,0xFF7CBAB1);
        }
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        if (loading()) {
            String title = UiText.text(menu.view == TerminalsMenu.View.ELEVATOR ? "loading_elevator" : "loading_terminal");
            double progress = Math.clamp(1 - (audioEnd - net.minecraft.Util.getMillis()) / (double) InterfaceBoot.MILLIS, 0, 1);
            LoadingClient.draw(g, leftPos, topPos, imageWidth, imageHeight, title, progress);
            return;
        }
        super.render(g, mouseX, mouseY, partial);

    }

    boolean loading() {
        return menu.loading() || net.minecraft.Util.getMillis() < audioEnd;
    }

    private void heaterBadge(GuiGraphics g, int x, int y) {
        boolean active = menu.heating.get() != 0;
        int color = active ? 0xFFFFC27A : 0xFF99ADA6;
        g.fill(x, y + 1, x + 6, y + 7, color);
        g.drawString(font, UiText.text(active ? "heater.active" : "heater.inactive"), x + 10, y, color, false);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        if (confirmingDeploy) {
            g.drawString(font, UiText.text("deploy_to_raid"), 12, 12, 0xFFBDE6DA, false);
            g.drawString(font, copiedForDeploy ? UiText.text("terminal_code_copied") : UiText.text("have_you_copied_the_extraction_code"),
                    12, 30, 0xFFE4E9E6, false);
            if (!menu.address.isEmpty()) g.drawString(font, menu.address, 12, 45, 0xFFE6B86D, false);
            var kit=menu.zones.getString("Loadout");
            if(!kit.isEmpty()){
                var rows=font.split(Component.literal(kit.replace("\n","  ·  ")),imageWidth-24);
                for(int i=0;i<Math.min(5,rows.size());i++)g.drawString(font,rows.get(i),12,133+i*10,0xFFBDE6DA,false);
            }
            return;
        }
        g.drawString(font, title, 12, 12, 0xFFBDE6DA, false);
        int text = 0xFFE4E9E6;
        switch (menu.view) {
            case OWNER -> {
                g.drawString(font, UiText.text("address") + menu.address, 12, 29, text, false);
                if(!BunkerPanelScreen.style().getBoolean("compact"))
                    g.drawString(font, UiText.text("guest_code") + (menu.guest.isEmpty() ? UiText.text("not_issued") : menu.guest), 12, 41, text, false);
                String count=UiText.text("cell.count",menu.cellCount.get(),Terminals.CELL_BAYS);
                g.drawString(font,count,imageWidth-12-font.width(count),12,0xFF9BB2AA,false);
                g.drawString(font, UiText.text("new_password"), 12, 82, text, false);
            }
            case SHOP -> drawBalances(g);
            case ZONES -> {
                drawBalances(g);
                drawZones(g);
            }
            case LOCKED -> g.drawString(font, UiText.text("enter_the_terminal_password"), 12, 30, text, false);
            case ELEVATOR -> g.drawString(font, UiText.text("destination_address"), 12, 29, text, false);
            case PASS -> {
                g.drawString(font,UiText.component("module.guest_access"),12,42,0xFFBDE6DA,false);
                g.drawString(font,UiText.text("address")+menu.address,12,56,text,false);
            }
            case VISITOR -> {
                g.drawString(font, UiText.text("guest_access"), 12, 39, text, false);
                heaterBadge(g, 12, 94);
            }
            case HEATER -> {
                g.drawString(font,UiText.component("cell.count",menu.cellCount.get(),Terminals.CELL_BAYS),18,29,text,false);
                g.drawString(font,UiText.component("cell.charge",menu.charge.get(),Terminals.TOTAL_CHARGE),18,41,text,false);
                g.drawString(font,font.plainSubstrByWidth(UiText.text("cell.locked_hint"),imageWidth-36),18,65,0xFF9BB2AA,false);
            }
        }
        String feedback = switch (menu.feedback.get()) {
            case 1 -> UiText.text("no_terminal_found_for_that_code");
            case 2 -> UiText.text("wait_a_second_and_try_again");
            case 3 -> UiText.text("incorrect_password");
            case 4 -> UiText.text("all_guest_codes_are_in_use");
            case 5 -> UiText.text("password_must_be_1_to_32_characters");
            case 6 -> UiText.text("economy.paid");
            case 7 -> UiText.text("economy.cannot_pay");
            default -> "";
        };
        if (!feedback.isEmpty()) g.drawString(font, feedback, 12, imageHeight - 14, 0xFFFFB58F, false);
    }
}
