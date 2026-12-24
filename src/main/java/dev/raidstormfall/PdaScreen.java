package dev.raidstormfall;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.Util;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

@EventBusSubscriber(modid = RaidStormfall.ID, value = Dist.CLIENT)
public final class PdaScreen extends Screen {
    private enum Page {
        MAP("map_2", FlashDrive.Driver.GPS), STATUS("status"), ORDERS("orders"), NOTES("notes"), CODES("codes", FlashDrive.Driver.CRATE_PORT),
        MUSIC("tab.mp3", FlashDrive.Driver.MP3), RADIO("tab.fm", FlashDrive.Driver.FM), GUIDE("guide", FlashDrive.Driver.GUIDE),
        HACK("module.hack", FlashDrive.Driver.INTERCEPTOR), TEAM("module.group"),
        HOUND("module.hound", FlashDrive.Driver.HOUND),
        ASSISTANT("assistant.archive_tab", FlashDrive.Driver.ASSISTANT), SETTINGS("settings");

        final String label;
        final FlashDrive.Driver driver;
        Page(String label) { this(label, null); }
        Page(String label, FlashDrive.Driver driver) { this.label = label; this.driver = driver; }
    }
    private int modulePage;
    private String moduleDraft = "", selectedMember = "";
    private EditBox moduleInput;

    private record Pin(String name, BlockPos pos, boolean lift) {}

    private static final int[] ACCENTS = {0xFF83B94D, 0xFFD09A50, 0xFF5DA6BD, 0xFFC05B50};
    private static final String[] COLORS = {"green", "amber", "blue", "red"};
    private static final int TEXT = 0xFFE4E7D8;
    private static final int MUTED = 0xFFA9B5AC;
    private static final int PANEL = 0x9E202B2B;
    private long loadingUntil;
    private final Screen parent;
    private static Properties preferences;
    private Page page = Page.MAP;
    private CompoundTag snapshot = new CompoundTag();
    private ResourceLocation mapTexture;
    private int cells;
    private int mapRevision = -1;
    private boolean pickingMap;
    private int pickerPage;
    private int terrainWidth, terrainHeight;
    private int minElevation, maxElevation;
    private MultiLineEditBox notes;
    private EditBox radioInput;
    private String radioDraft = "";
    private long lastRadioSent;
    private int radioScroll, interceptScroll, musicPage, guidePage, guideScroll;
    private String guideEntry;
    private Component guideText;
    private boolean viewingIntercepts;
    private List<net.minecraft.util.FormattedCharSequence> radioLines;
    private boolean playlistView;
    private int navigationStep;
    private int assistantScroll;
    private UUID selectedOrder;
    private int orderScroll;
    private int markerPage;
    private int notesSavedTicks;
    private int copiedCode;
    private int codePage;
    private Pin selected;
    private int color;
    private boolean fieldStyle;
    private boolean grid;
    private boolean playerMarker, routeLine, compact, appearance;
    private int opacity;
    private int ticks;
    private int frameX, frameY, frameWidth, frameHeight, bodyX, bodyY, bodyWidth;
    private int mapX, mapY, mapWidth, mapHeight;
    private double zoom = 1, panX, panY;
    private boolean dragging;
    private double dragDistance;

    private PdaScreen(Screen parent) {
        super(UiText.component("field_pda"));
        this.parent = parent;
        readPreferences();
        color = accentIndex();
        fieldStyle = Boolean.parseBoolean(preferences.getProperty("fieldStyle", "false"));
        grid = Boolean.parseBoolean(preferences.getProperty("grid", "true"));
        playerMarker = Boolean.parseBoolean(preferences.getProperty("playerMarker", "true"));
        routeLine = Boolean.parseBoolean(preferences.getProperty("routeLine", "true"));
        compact = Boolean.parseBoolean(preferences.getProperty("compact", "false"));
        String alpha = preferences.getProperty("opacity", "1");
        opacity = alpha.matches("[0-2]") ? Integer.parseInt(alpha) : 1;
    }

    @SubscribeEvent
    public static void inventoryButton(ScreenEvent.Init.Post event) {
        if(!LegacyAccess.PDA_ENABLED||!(event.getScreen() instanceof InventoryScreen inventory))return;
        int x = Math.min(inventory.width - 41, inventory.getGuiLeft() + inventory.getXSize() - 47);
        int y = Math.max(0, inventory.getGuiTop() - 19);
        event.addListener(new FieldButton(x, y, 39, 16, UiText.text("pda"), FieldButton.AMBER, false, () -> beginOpening(inventory)));
    }

    static void openCodes() {
        beginOpening(Minecraft.getInstance().screen, Page.CODES);
    }

    static void returnFromSlots() {
        var client = Minecraft.getInstance();
        if (!LegacyAccess.PDA_ENABLED || client.player == null || interferenceActive()) return;
        var screen = new PdaScreen(null);
        screen.page = Page.SETTINGS;
        client.setScreen(screen);
        PacketDistributor.sendToServer(new Pda.Request(-1, ""));
    }

    private static Object interferenceConnection;
    private static long interferenceUntil;

    static void interference(long until) {
        Minecraft client = Minecraft.getInstance();
        interferenceConnection = client.getConnection();
        interferenceUntil = until;
        if (until <= 0) return;
        if (client.screen instanceof PdaScreen) client.setScreen(null);
    }

    static boolean interferenceActive() {
        Minecraft client = Minecraft.getInstance();
        return client.level != null && client.getConnection() == interferenceConnection
                && client.level.getGameTime() < interferenceUntil;
    }

    private static void beginOpening(Screen parent) { beginOpening(parent, Page.MAP); }

    private static void beginOpening(Screen parent, Page page) {
        Minecraft client = Minecraft.getInstance();
        if (!LegacyAccess.PDA_ENABLED || client.player == null || !client.player.isAlive() || client.getConnection() == null) return;
        if (interferenceActive()) {
            HudNoticeClient.post(UiText.component("operations.emp_blocked"));
            return;
        }
        var screen = new PdaScreen(parent);
        screen.page = page;
        screen.loadingUntil = Util.getMillis() + InterfaceBoot.MILLIS;
        client.setScreen(screen);
        LoadingClient.play();
        PacketDistributor.sendToServer(new Pda.Request(-1, ""));
    }

    @SubscribeEvent
    public static void openFromKey(ClientTickEvent.Post event) {
        if(!LegacyAccess.PDA_ENABLED)return;
        Minecraft client = Minecraft.getInstance();
        while (PdaKeys.OPEN.consumeClick()) {
            if (client.screen == null || client.screen instanceof InventoryScreen) beginOpening(client.screen);
        }
    }

    boolean loading() { return loadingUntil != 0; }

    static void receive(CompoundTag data) {
        if (Minecraft.getInstance().screen instanceof PdaScreen screen) {
            CompoundTag previous = screen.snapshot.getCompound("Map");
            var oldLifts = screen.snapshot.getList("Lifts", Tag.TAG_COMPOUND);
            boolean newMap = data.contains("Map");
            if (!newMap) data.put("Map", previous);
            CompoundTag next = data.getCompound("Map");
            screen.mapRevision = data.getInt("MapRevision");
            if (newMap) screen.updateTexture(next);
            if (!previous.getString("World").equals(next.getString("World")) ||
                    !previous.getString("Id").equals(next.getString("Id")) ||
                    previous.getInt("X") != next.getInt("X") || previous.getInt("Z") != next.getInt("Z") ||
                    previous.getInt("Width") != next.getInt("Width") || previous.getInt("Height") != next.getInt("Height")) {
                screen.selected = null;
                screen.markerPage = 0;
                screen.resetMap();
            }
            boolean ordersChanged = !screen.snapshot.getList("Orders", Tag.TAG_COMPOUND)
                    .equals(data.getList("Orders", Tag.TAG_COMPOUND));
            boolean codesChanged = !screen.snapshot.getList("Codes", Tag.TAG_STRING)
                    .equals(data.getList("Codes", Tag.TAG_STRING));
            boolean mapsChanged = !screen.snapshot.getList("Maps", Tag.TAG_COMPOUND).equals(data.getList("Maps", Tag.TAG_COMPOUND));
            boolean driversChanged = !screen.snapshot.contains("Drivers") || screen.snapshot.getInt("Drivers") != data.getInt("Drivers");
            boolean fieldChanged = !screen.snapshot.getCompound("Field").equals(data.getCompound("Field"));
            boolean teamChanged = !screen.snapshot.getCompound("Team").equals(data.getCompound("Team"))
                    || screen.snapshot.getBoolean("GroupModule") != data.getBoolean("GroupModule");
            boolean assistantChanged = screen.snapshot.getBoolean("AssistantEnabled") != data.getBoolean("AssistantEnabled");
            boolean signChanged=!screen.snapshot.getString("CallSign").equals(data.getString("CallSign"));
            boolean radioChanged = screen.snapshot.getInt("Frequency") != data.getInt("Frequency");
            boolean guidesChanged = screen.snapshot.getInt("GuideRevision") != data.getInt("GuideRevision")
                    || !screen.guideRowsTag().equals(data.getList("GuideRows", Tag.TAG_COMPOUND));
            CompoundTag oldMusic = screen.snapshot.getCompound("Music");
            CompoundTag newMusic = data.getCompound("Music");
            boolean musicChanged = oldMusic.getInt("Volume") != newMusic.getInt("Volume")
                    || oldMusic.getInt("Tracks") != newMusic.getInt("Tracks")
                    || oldMusic.getInt("Track") != newMusic.getInt("Track")
                    || oldMusic.getInt("Repeat") != newMusic.getInt("Repeat")
                    || oldMusic.getBoolean("Paused") != newMusic.getBoolean("Paused")
                    || !java.util.Arrays.equals(oldMusic.getIntArray("Playlist"), newMusic.getIntArray("Playlist"));
            String radioKey = screen.viewingIntercepts ? "Intercepts" : "Radio";
            if (!screen.snapshot.getList(radioKey, Tag.TAG_COMPOUND).equals(data.getList(radioKey, Tag.TAG_COMPOUND))) {
                screen.radioLines = null;
            }
            screen.snapshot = data;
            if (guidesChanged && screen.guideEntry != null) {
                if (screen.selectedGuide() == null) {
                    screen.guideEntry = null;
                    screen.guideText = null;
                } else action("guide_read", 0, screen.guideEntry);
            }
            screen.restoreRoute(next);
            if (!screen.available(screen.page)) screen.page = Page.STATUS;
            if (radioChanged) screen.radioScroll = 0;
            if (driversChanged || teamChanged && screen.page == Page.TEAM
                    || fieldChanged && (screen.page == Page.HACK || screen.page == Page.HOUND) || ((assistantChanged || signChanged) && screen.page == Page.SETTINGS) || (radioChanged && screen.page == Page.RADIO) || (musicChanged && screen.page == Page.MUSIC)
                    || (guidesChanged && screen.page == Page.GUIDE)) {
                screen.rebuildWidgets();
            }
            if (codesChanged && screen.page == Page.CODES) {
                screen.copiedCode = 0;
                screen.codePage = 0;
                screen.rebuildWidgets();
            }
            if (ordersChanged && screen.page == Page.ORDERS) screen.rebuildWidgets();
            if (screen.page == Page.MAP && (mapsChanged || !previous.equals(next) || !oldLifts.equals(data.getList("Lifts", Tag.TAG_COMPOUND)))) {
                screen.rebuildWidgets();
            }
        }
    }

    @Override
    protected void init() {
        radioLines = null;
        if (mapTexture == null && snapshot.contains("Map")) updateTexture(snapshot.getCompound("Map"));
        frameWidth = Math.min(width - 12, compact ? 412 : 660);
        frameHeight = Math.min(height - 12, compact ? 248 : 360);
        frameX = (width - frameWidth) / 2;
        frameY = (height - frameHeight) / 2;
        bodyX = frameX + 76;
        bodyY = frameY + 48;
        bodyWidth = frameWidth - 86;
        mapX = bodyX;
        mapY = bodyY + 17;
        mapWidth = bodyWidth >= 360 ? bodyWidth - 139 : bodyWidth;
        mapHeight = Math.max(1, frameHeight - 123);
        CompoundTag map = snapshot.getCompound("Map");
        int worldWidth = Math.max(1, map.getInt("Width")), worldHeight = Math.max(1, map.getInt("Height"));
        double fit = Math.min(mapWidth / (double) worldWidth, mapHeight / (double) worldHeight);
        terrainWidth = Math.max(1, (int) Math.round(worldWidth * fit));
        terrainHeight = Math.max(1, (int) Math.round(worldHeight * fit));
        clampPan();
        List<Page> pages = java.util.Arrays.stream(Page.values()).filter(this::available).toList();
        navigationStep = Math.clamp((frameHeight - 56) / pages.size(), 11, 20);
        for (int i = 0; i < pages.size(); i++) {
            Page target = pages.get(i);
            addRenderableWidget(new FieldButton(frameX + 10, bodyY + navigationStep * i, 59, navigationStep - 2,
                    UiText.text(target.label), ACCENTS[color], page == target, () -> switchTo(target)));
        }
        radioInput = null;
        button("×", frameX + frameWidth - 24, frameY + 9, 16, this::onClose);
        switch (page) {
            case MAP -> {
                if (pickingMap) {
                    mapPickerWidgets();
                } else {
                    markerWidgets();
                    button(UiText.text("reset_view"), bodyX, frameY + frameHeight - 29, 76, this::resetMap);
                    button(UiText.text("mark_elevator"), bodyX + 79, frameY + frameHeight - 29, 86, this::selectLift);
                    if (bodyWidth >= 263 && !snapshot.getList("Maps", Tag.TAG_COMPOUND).isEmpty()) {
                        button(UiText.text("change_map"), bodyX + 168, frameY + frameHeight - 29, 94, this::openMapPicker);
                    } else if (!snapshot.getList("Maps", Tag.TAG_COMPOUND).isEmpty()) {
                        button(UiText.text("maps"), bodyX + bodyWidth - 44, bodyY - 4, 44, this::openMapPicker);
                    }
                }
            }
            case ORDERS -> orderWidgets();
            case CODES -> codeWidgets();
            case NOTES -> {
                notes = new MultiLineEditBox(font, bodyX, bodyY + 25, bodyWidth, Math.max(26, frameHeight - 114),
                        UiText.component("routes_and_plans"), UiText.component("field_notes")) {
                    @Override
                    protected void renderBackground(GuiGraphics g) {
                        int x = getX(), y = getY();
                        g.fill(x, y, x + getWidth(), y + getHeight(), 0xAE172325);
                        g.fill(x, y, x + 2, y + getHeight(), isFocused() ? ACCENTS[color] : 0x72627D73);
                        g.fill(x, y + getHeight() - 1, x + getWidth(), y + getHeight(), 0x827E978C);
                    }
                };
                notes.setCharacterLimit(4096);
                notes.setValue(preferences.getProperty("notes", ""));
                notes.setValueListener(value -> {
                    preferences.setProperty("notes", value);
                    notesSavedTicks = 0;
                });
                addRenderableWidget(notes);
                button(UiText.text("save"), bodyX, frameY + frameHeight - 33, 88, () -> {
                    if (saveSettings()) notesSavedTicks = 60;
                });
            }
            case SETTINGS -> settingsWidgets();
            case MUSIC -> musicWidgets();
            case RADIO -> radioWidgets();
            case GUIDE -> guideWidgets();
            case HACK, TEAM, HOUND -> moduleWidgets();
            default -> {}
        }
    }

    private void settingsWidgets() {
        int w = Math.max(65, Math.min(126, (bodyWidth - 4) / 2));
        button(UiText.text("flash_drive_slots"), bodyX + w + 4, bodyY + 19, w, () -> action("slots", 0));
        button(appearance ? UiText.text("appearance") : UiText.text("map_and_size"), bodyX, bodyY + 19, w, () -> {
            appearance = !appearance;
            rebuildWidgets();
        });
        String identity=snapshot.getString("CallSign");
        if(!identity.isEmpty()) {
            int codeX=bodyWidth>=282?bodyX+2*w+12:bodyX;
            int codeY=bodyWidth>=282?bodyY+19:bodyY+153;
            int codeWidth=Math.min(170,bodyWidth-(codeX-bodyX));
            String label=UiText.text("module.copy_pda_code",identity);
            if(codeWidth<font.width(label)+12) {
                codeX=bodyX;
                codeY=bodyY+153;
                codeWidth=Math.min(170,bodyWidth);
            }
            button(label,codeX,codeY,codeWidth,
                    ()->minecraft.keyboardHandler.setClipboard(identity));
        }
        button(UiText.text("mic_settings"), bodyX, bodyY + 109, w,
                () -> minecraft.setScreen(new MicrophoneSettings(this)));
        if (PdaProfile.has(snapshot.getInt("Drivers"), FlashDrive.Driver.ASSISTANT)) {
            boolean on = snapshot.getBoolean("AssistantEnabled");
            button(UiText.text(on ? "assistant.enabled" : "assistant.disabled"), bodyX + w + 4, bodyY + 109, w,
                    () -> action("assistant", on ? 0 : 1));
            addRenderableWidget(new net.minecraft.client.gui.components.AbstractSliderButton(
                    bodyX, bodyY + 131, 2 * w + 4, 17, Component.empty(), assistantVolume() / 100.0) {
                { updateMessage(); }

                @Override protected void updateMessage() {
                    setMessage(UiText.component("assistant.volume", Math.round(value * 100)));
                }

                @Override protected void applyValue() {
                    preferences.setProperty("assistantVolume", Long.toString(Math.round(value * 100)));
                    saveSettings();
                }
            });
        }
        if (!appearance) {
            button(fieldStyle ? UiText.text("case_field") : UiText.text("case_block"), bodyX, bodyY + 43, w, () ->
                    updateSetting(() -> fieldStyle = !fieldStyle));
            String[] levels = {UiText.text("transparent"), UiText.text("medium"), UiText.text("opaque")};
            button(levels[opacity], bodyX + w + 4, bodyY + 43, w, () -> updateSetting(() -> opacity = (opacity + 1) % 3));
            for (int i = 0; i < COLORS.length; i++) {
                int index = i;
                button((i == color ? "• " : "") + UiText.text(COLORS[i]), bodyX + (w + 4) * (i % 2),
                        bodyY + 66 + 21 * (i / 2), w, () -> updateSetting(() -> color = index));
            }
        } else {
            button(compact ? UiText.text("size_compact") : UiText.text("size_wide"), bodyX, bodyY + 43, w, () ->
                    updateSetting(() -> compact = !compact));
            button(grid ? UiText.text("grid_on") : UiText.text("grid_off"), bodyX + w + 4, bodyY + 43, w, () ->
                    updateSetting(() -> grid = !grid));
            button(playerMarker ? UiText.text("position_on") : UiText.text("position_off"), bodyX, bodyY + 66, w, () ->
                    updateSetting(() -> playerMarker = !playerMarker));
            button(routeLine ? UiText.text("route_on") : UiText.text("route_off"), bodyX + w + 4, bodyY + 66, w, () ->
                    updateSetting(() -> routeLine = !routeLine));
        }
    }

    private void updateSetting(Runnable edit) {
        edit.run();
        saveSettings();
        rebuildWidgets();
    }

    private void button(String text, int x, int y, int width, Runnable action) {
        addRenderableWidget(new FieldButton(x, y, width, 17, text, ACCENTS[color], false, action));
    }

    private boolean available(Page target) {
        if (target == Page.TEAM) return snapshot.getBoolean("GroupModule");
        return target.driver == null || PdaProfile.has(snapshot.getInt("Drivers"), target.driver);
    }

    private void switchTo(Page target) {
        if (page == Page.NOTES) saveSettings();
        page = target;
        modulePage = 0;
        moduleDraft = "";
        selectedMember = "";
        rebuildWidgets();
    }

    @Override
    public void tick() {
        if (loading() && Util.getMillis() >= loadingUntil) {
            loadingUntil = 0;
        }
        sampleHound();
        if (notesSavedTicks > 0) notesSavedTicks--;
        if (++ticks % 20 == 0 && minecraft.player != null) PacketDistributor.sendToServer(new Pda.Request(mapRevision, ""));
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Screen.render calls this after the PDA panel is drawn. The PDA draws its own background.
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreen(parent); }
    @Override
    public void removed() {
        if (page == Page.NOTES) saveSettings();
        releaseTexture();
    }

    private void releaseTexture() {
        if (mapTexture == null) return;
        minecraft.getTextureManager().release(mapTexture);
        mapTexture = null;
    }

    private void updateTexture(CompoundTag map) {
        releaseTexture();
        int[] colors = map.getIntArray("Colors");
        cells = colors.length == PdaMap.SIZE * PdaMap.SIZE ? PdaMap.SIZE : PdaMap.LEGACY_SIZE;
        if (colors.length != cells * cells) return;
        int[] heights = map.getIntArray("Elevations");
        minElevation = Integer.MAX_VALUE;
        maxElevation = Integer.MIN_VALUE;
        if (heights.length == colors.length) {
            for (int i = 0; i < heights.length; i++) {
                if (colors[i] == 0) continue;
                minElevation = Math.min(minElevation, heights[i]);
                maxElevation = Math.max(maxElevation, heights[i]);
            }
        }
        NativeImage pixels = new NativeImage(cells, cells, false);
        for (int z = 0; z < cells; z++) {
            for (int x = 0; x < cells; x++) {
                int rgb = colors[z * cells + x] == 0 ? ((x + z) % 8 < 2 ? 0x26363A : 0x202B2F)
                        : terrainColor(colors, heights, cells, x, z, minElevation, maxElevation);
                int abgr = (rgb & 0xFF) << 16 | (rgb & 0x00FF00) | (rgb >> 16 & 0xFF);
                pixels.setPixelRGBA(x, z, 0xFF000000 | abgr);
            }
        }
        mapTexture = minecraft.getTextureManager().register("raidstormfall_map", new DynamicTexture(pixels));
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        if (loading()) {
            double progress = Math.clamp(1 - (loadingUntil - Util.getMillis()) / (double) InterfaceBoot.MILLIS, 0, 1);
            LoadingClient.draw(g, frameX, frameY, frameWidth, frameHeight, UiText.text("opening_pda"), progress);
            return;
        }
        FieldUi.shade(g, width, height);
        int alpha = switch (opacity) { case 0 -> 0x82; case 2 -> 0xEF; default -> 0xB3; };
        FieldUi.panel(g, frameX, frameY, frameWidth, frameHeight, alpha << 24 | (fieldStyle ? 0x2F3831 : 0x172526));
        int accent = ACCENTS[color];
        g.fill(frameX + 10, frameY + 11, frameX + 14, frameY + 32, accent);
        g.fill(frameX + 10, frameY + 38, frameX + frameWidth - 10, frameY + 39, 0xFF4B5A53);
        int tab = 0;
        for (Page candidate : Page.values()) {
            if (candidate == page) break;
            if (available(candidate)) tab++;
        }
        if (available(page)) g.fill(frameX + 8, bodyY + navigationStep * tab, frameX + 10,
                bodyY + navigationStep * tab + navigationStep - 2, accent);
        g.drawString(font, "Raid:Stormfall", frameX + 19, frameY + 12, TEXT, true);
        g.drawString(font, UiText.text("field_pda_2"), frameX + 19, frameY + 24, accent, false);
        String badge = snapshot.isEmpty() ? UiText.text("syncing") : snapshot.getBoolean("Participant") ? UiText.text("in_raid") : UiText.text("out_of_raid");
        g.drawString(font, badge, frameX + frameWidth - 31 - font.width(badge), frameY + 24, MUTED, false);
        switch (page) {
            case MAP -> {
                if (pickingMap) {
                    heading(g, UiText.text("select_map"));
                } else {
                    drawMap(g, mx, my);
                    if (mapWidth < bodyWidth) drawMapSummary(g);
                }
            }
            case STATUS -> drawStatus(g);
            case ORDERS -> drawOrders(g);
            case NOTES -> {
                heading(g, UiText.text("field_notes_2"));
                g.drawString(font, UiText.text("local_notebook"), bodyX, bodyY + 13, MUTED, false);
                if (notesSavedTicks > 0) g.drawString(font, UiText.text("saved"), bodyX + 96,
                        frameY + frameHeight - 28, ACCENTS[color], false);
            }
            case CODES -> drawCodes(g);
            case SETTINGS -> heading(g, UiText.text("pda_settings"));
            case MUSIC -> drawMusic(g);
            case RADIO -> drawRadio(g);
            case GUIDE -> drawGuide(g);
            case ASSISTANT -> drawAssistantArchive(g);
            case HACK, TEAM, HOUND -> drawModule(g, mx, my);
        }
        super.render(g, mx, my, partial);
    }

    private static void action(String kind, int value) { action(kind, value, ""); }

    private static void action(String kind, int value, String text) {
        PacketDistributor.sendToServer(new Pda.Action(kind, value, text));
    }

    private void musicWidgets() {
        CompoundTag music = snapshot.getCompound("Music");
        int col = Math.max(24, (bodyWidth - 12) / 4);
        int controls = bodyY + 20;
        button(UiText.text("track"), bodyX, controls, col, () -> action("previous", 0));
        button(music.getBoolean("Paused") ? UiText.text("resume") : UiText.text("pause"), bodyX + col + 4, controls, col, () -> action("pause", 0));
        button(UiText.text("track_2"), bodyX + (col + 4) * 2, controls, col, () -> action("next", 0));
        button(UiText.text("stop"), bodyX + (col + 4) * 3, controls, col, () -> action("stop", 0));

        int volume = music.getInt("Volume");
        int nextRow = controls + 20;
        button("−", bodyX, nextRow, 22, () -> action("volume", volume - 10));
        button("+", bodyX + 26, nextRow, 22, () -> action("volume", volume + 10));
        int repeat = Math.clamp(music.getInt("Repeat"), 0, 2);
        String[] repeats = {UiText.text("repeat_off"), UiText.text("repeat_all"), UiText.text("repeat_one")};
        button(repeats[repeat], bodyX + 87, nextRow, Math.min(111, bodyWidth - 87), () -> action("repeat", (repeat + 1) % 3));

        int[] list = playlistView ? music.getIntArray("Playlist") : java.util.stream.IntStream.range(0, FlashDrive.TRACKS.size())
                .filter(track -> PdaMusic.owns(music.getInt("Tracks"), track)).toArray();
        int[] playlist = music.getIntArray("Playlist");
        int bottom = frameY + frameHeight - 29;
        int firstRow = bodyY + 64;
        int rows = Math.max(1, (bottom - firstRow - 4) / 19);
        musicPage = Math.clamp(musicPage, 0, Math.max(0, (list.length - 1) / rows));
        for (int i = musicPage * rows; i < Math.min(list.length, (musicPage + 1) * rows); i++) {
            int track = list[i];
            if (track < 0 || track >= FlashDrive.TRACKS.size()) continue;
            int y = firstRow + (i % rows) * 19;
            String title = trackName(track);
            button((music.getInt("Track") == track ? "♪ " : "▶ ") + title, bodyX, y, bodyWidth - 39,
                    () -> action(playlistView ? "play_list" : "play", track));
            boolean queued = java.util.Arrays.stream(playlist).anyMatch(value -> value == track);
            button(queued ? "−" : "+", bodyX + bodyWidth - 35, y, 35, () -> action("playlist", track));
        }
        int tabWidth = Math.min(96, bodyWidth - 52);
        button(playlistView ? UiText.text("library") : UiText.text("playlist"), bodyX, bottom, tabWidth, () -> {
            playlistView = !playlistView;
            musicPage = 0;
            rebuildWidgets();
        });
        if (musicPage > 0) button("‹", bodyX + tabWidth + 4, bottom, 21, () -> { musicPage--; rebuildWidgets(); });
        if ((musicPage + 1) * rows < list.length) button("›", bodyX + tabWidth + 29, bottom, 21, () -> { musicPage++; rebuildWidgets(); });
        if (playlist.length > 0 && bodyWidth >= tabWidth + 125) {
            button(UiText.text("playlist_2"), bodyX + bodyWidth - 70, bottom, 70, () -> action("start_list", 0));
        }
    }

    private void drawMusic(GuiGraphics g) {
        CompoundTag music = snapshot.getCompound("Music");
        int track = music.getInt("Track");
        String label = track < 0 || track >= FlashDrive.TRACKS.size() ? UiText.text("mp3_ready_to_play")
                : trackName(track) + "   " + formatTime(music.getInt("SongTime")) + " / " + formatTime(music.getInt("SongLength"));
        heading(g, font.plainSubstrByWidth(label, bodyWidth));
        g.drawString(font, music.getInt("Volume") + "%", bodyX + 52, bodyY + 44, TEXT, false);
        boolean empty = playlistView ? music.getIntArray("Playlist").length == 0 : music.getInt("Tracks") == 0;
        if (empty) g.drawWordWrap(font, Component.literal(playlistView ? UiText.text("add_a_track_from_the_library_with_the_button")
                : UiText.text("insert_an_mp3_flash_drive_into_the_pda_s_permanent_slot")), bodyX + 2, bodyY + 65, bodyWidth - 4, MUTED);
    }

    private static String trackName(int index) {
        String id = FlashDrive.TRACKS.get(index);
        return Character.toUpperCase(id.charAt(0)) + id.substring(1).replace('_', ' ');
    }

    private void moduleEdit(int y, int length) {
        moduleInput = new EditBox(font, bodyX, y, bodyWidth, 17, UiText.component("module.input"));
        moduleInput.setMaxLength(length);
        moduleInput.setValue(moduleDraft);
        moduleInput.setResponder(value -> moduleDraft = value);
        addRenderableWidget(moduleInput);
    }

    private void moduleWidgets() {
        CompoundTag field = snapshot.getCompound("Field");
        int footer = frameY + frameHeight - 29;
        if (page == Page.HACK) {
            var signals = field.getList("Signals", Tag.TAG_COMPOUND);
            int items = Math.max(1, (frameHeight - 174) / 18);
            modulePage = Math.clamp(modulePage, 0, Math.max(0, (signals.size() - 1) / items));
            for (int i = 0; i < items && modulePage * items + i < signals.size(); i++) {
                int id = signals.getCompound(modulePage * items + i).getInt("Id");
                button(UiText.text("module.signal", id), bodyX, bodyY + 18 + i * 18, bodyWidth,
                        () -> { moduleDraft = ""; action("sniff_select", id); });
            }
            if (modulePage > 0) button("‹", bodyX, footer, 22, () -> { modulePage--; rebuildWidgets(); });
            if ((modulePage + 1) * items < signals.size())
                button("›", bodyX + 25, footer, 22, () -> { modulePage++; rebuildWidgets(); });
            if (field.getInt("Reveal") >= PdaRadio.LOW) {
                int found = field.getInt("Reveal");
                if (PdaProfile.has(snapshot.getInt("Drivers"), FlashDrive.Driver.FM)) {
                    button(UiText.text("module.tune"), bodyX + bodyWidth - 68, footer, 68,
                            () -> { action("frequency", found); switchTo(Page.RADIO); });
                }
            } else if (field.getInt("Choice") > 0) {
                moduleEdit(footer - 25, 3);
                button(UiText.text("module.guess"), bodyX + bodyWidth - 68, footer, 68,
                        () -> action("sniff_guess", field.getInt("Choice"), moduleDraft));
            }
        } else if (page == Page.TEAM) {
            CompoundTag team = snapshot.getCompound("Team");
            var members = team.getList("Members", Tag.TAG_COMPOUND);
            if (members.isEmpty()) {
                if (team.contains("Invite")) {
                    int half = (bodyWidth - 4) / 2;
                    button(UiText.text("module.accept"), bodyX, footer, half, () -> action("team_accept", 0));
                    button(UiText.text("module.reject"), bodyX + half + 4, footer, half, () -> action("team_reject", 0));
                } else button(UiText.text("module.create_leader"), bodyX, footer, bodyWidth, () -> action("team_create", 0));
                return;
            }
            int items = Math.max(1, (frameHeight - 151) / 17);
            modulePage = Math.clamp(modulePage, 0, Math.max(0, (members.size() - 1) / items));
            for (int i = 0; i < items && modulePage * items + i < members.size(); i++) {
                var member = members.getCompound(modulePage * items + i);
                String id = member.getString("Id");
                String prefix = member.getBoolean("Leader") ? "★ " : selectedMember.equals(id) ? "› " : "";
                button(prefix + member.getString("Name"), bodyX, bodyY + 34 + i * 17, bodyWidth,
                        () -> { selectedMember = member.getBoolean("Self") ? "" : id; rebuildWidgets(); });
            }
            if (modulePage > 0) button("‹", bodyX, footer - 43, 22, () -> { modulePage--; rebuildWidgets(); });
            if ((modulePage + 1) * items < members.size())
                button("›", bodyX + 25, footer - 43, 22, () -> { modulePage++; rebuildWidgets(); });
            if (team.getBoolean("Leader")) {
                if (!selectedMember.isEmpty()) {
                    int half = (bodyWidth - 4) / 2;
                    button(UiText.text("module.kick"), bodyX, footer - 21, half, () -> {
                        action("team_kick", 0, selectedMember); selectedMember = "";
                    });
                    button(UiText.text("module.make_leader"), bodyX + half + 4, footer - 21, half, () -> {
                        action("team_leader", 0, selectedMember); selectedMember = "";
                    });
                } else {
                    moduleEdit(footer - 22, 16);
                    button(UiText.text("module.invite"), bodyX, footer, 75, () -> action("team_invite", 0, moduleDraft));
                }
            }
            button(UiText.text("module.leave"), bodyX + bodyWidth - 72, footer, 72, () -> action("team_leave", 0));
        } else if (field.getLong("Cooldown") == 0) {
            int phase = field.getInt("HoundPhase");
            switch (phase) {
                case 0 -> button(UiText.text("module.charge"), bodyX, footer, bodyWidth,
                        () -> { moduleDraft = ""; action("hound_start", 0); });
                case 1 -> {
                    moduleEdit(footer - 24, 50);
                    button(UiText.text("module.decode"), bodyX, footer, bodyWidth,
                            () -> action("hound_decode", 0, moduleDraft.replaceAll("[^A-Za-z]", "")));
                }
                case 2 -> button(UiText.text("module.abort"), bodyX, footer, bodyWidth, () -> action("hound_cancel", 0));
                case 3 -> button(UiText.text("module.fire"), bodyX, footer, bodyWidth, () -> action("hound_fire", 0));
                default -> {}
            }
        }
    }

    private void drawModule(GuiGraphics g, int mx, int my) {
        CompoundTag field = snapshot.getCompound("Field");
        int footer = frameY + frameHeight - 29;
        if (page == Page.HACK) {
            heading(g, UiText.text("module.hack"));
            if (field.getList("Signals", Tag.TAG_COMPOUND).isEmpty()) {
                g.drawWordWrap(font, UiText.component("module.no_signals"), bodyX, bodyY + 20, bodyWidth, TEXT);
            }
            if (field.getInt("Reveal") >= PdaRadio.LOW) {
                g.drawString(font, UiText.text("module.frequency") + " " + PdaRadio.label(field.getInt("Reveal")),
                        bodyX, footer - 23, TEXT, false);
            } else if (field.getInt("Choice") > 0) {
                String status = field.getString("SignalStatus");
                String clue = !status.isEmpty() ? UiText.text("module." + status) : field.getInt("Exact") >= 0
                        ? UiText.text("module.clue", field.getInt("Exact"), field.getInt("Partial"))
                        : UiText.text("module.guess_hint");
                g.drawString(font, font.plainSubstrByWidth(clue, bodyWidth), bodyX, footer - 38, TEXT, false);
            }
        } else if (page == Page.TEAM) {
            heading(g, UiText.text("module.group"));
            var team = snapshot.getCompound("Team");
            g.drawString(font, UiText.text("module.your_code", team.getString("Code")), bodyX, bodyY + 18, TEXT, false);
            if (team.contains("Invite")) g.drawWordWrap(font, UiText.component("module.invite_from", team.getString("Invite")),
                    bodyX, bodyY + 38, bodyWidth, TEXT);
        } else {
            heading(g, UiText.text("module.hound"));
            long cooldown = field.getLong("Cooldown");
            if (cooldown > 0) {
                g.drawString(font, UiText.text("module.cooldown", formatTime((int) cooldown)), bodyX, bodyY + 21, TEXT, false);
                return;
            }
            g.drawString(font, UiText.text("module.attempts", field.getInt("Attempts")), bodyX, bodyY + 19, TEXT, false);
            switch (field.getInt("HoundPhase")) {
                case 1 -> {
                    g.drawWordWrap(font, UiText.component("module.decode_hint"), bodyX, bodyY + 34, bodyWidth, TEXT);
                    g.drawString(font, field.getString("Fragments"), bodyX, bodyY + 63, ACCENTS[color], false);
                }
                case 2 -> {
                    int y = bodyY + 58;
                    long age = minecraft.level.getGameTime() - field.getLong("PhaseStart");
                    g.drawWordWrap(font, UiText.component("module.calibrate"), bodyX, bodyY + 34, bodyWidth, TEXT);
                    g.fill(bodyX, y, bodyX + bodyWidth, y + 23, PANEL);
                    double center = PdaField.marker(field.getInt("Seed"), Math.max(0, age));
                    int marker = bodyX + (int) Math.round(center * bodyWidth);
                    int left = bodyX + (int) Math.round((center - PdaField.CALIBRATION_RADIUS) * bodyWidth);
                    int right = bodyX + (int) Math.round((center + PdaField.CALIBRATION_RADIUS) * bodyWidth);
                    boolean inside = mx >= bodyX && mx <= bodyX + bodyWidth && my >= y && my <= y + 23;
                    boolean onTarget = inside && mx >= left && mx <= right;
                    g.fill(left, y, right, y + 23, onTarget ? 0xA6448261 : 0x80547B81);
                    g.fill(marker - 1, y, marker + 2, y + 23, ACCENTS[color]);
                    if (inside) g.fill(mx - 1, y + 3, mx + 2, y + 20, 0xFFE6FAFF);
                    if (age < 0) g.drawCenteredString(font, UiText.text("module.calibrate_ready", (-age + 19) / 20),
                            bodyX + bodyWidth / 2, y + 32, TEXT);
                    int progress = (int) (bodyWidth * Math.clamp((double) age / Math.max(1, field.getInt("Duration")), 0, 1));
                    g.fill(bodyX, y + 25, bodyX + progress, y + 28, ACCENTS[color]);
                }
                case 3 -> g.drawString(font, UiText.text("module.charged"), bodyX, bodyY + 36, TEXT, false);
                default -> {}
            }
        }
    }

    private void sampleHound() {
        if (loading() || page != Page.HOUND || minecraft.level == null) return;
        var field = snapshot.getCompound("Field");
        if (field.getInt("HoundPhase") != 2) return;
        long age = minecraft.level.getGameTime() - field.getLong("PhaseStart");
        if (age < 0 || age >= field.getInt("Duration")) return;
        int mx = (int)(minecraft.mouseHandler.xpos() * width / minecraft.getWindow().getScreenWidth());
        int my = (int)(minecraft.mouseHandler.ypos() * height / minecraft.getWindow().getScreenHeight());
        if (my < bodyY + 58 || my > bodyY + 81 || mx < bodyX || mx > bodyX + bodyWidth) return;
        action("hound_sample", (int) (1000.0 * (mx - bodyX) / bodyWidth), Integer.toString(field.getInt("Seed")));
    }

    private static String formatTime(int seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private EditBox frequencyInput;

    private void radioWidgets() {
        int tabsY = bodyY + 16;
        int channelWidth = Math.min(74, bodyWidth / 3);
        addRenderableWidget(new FieldButton(bodyX, tabsY, channelWidth, 17, UiText.text("intercept.channels"),
                ACCENTS[color], !viewingIntercepts, () -> selectRadioPage(false)));
        addRenderableWidget(new FieldButton(bodyX + channelWidth + 4, tabsY, bodyWidth - channelWidth - 4, 17,
                UiText.text("intercept.title"), ACCENTS[color], viewingIntercepts, () -> selectRadioPage(true)));
        if (viewingIntercepts) return;
        int tuned = Math.clamp(snapshot.getInt("Frequency"), PdaRadio.LOW, PdaRadio.HIGH);
        int field = 61;
        frequencyInput = new EditBox(font, bodyX + bodyWidth - field - 46, bodyY + 38, field, 17,
                UiText.component("module.frequency"));
        frequencyInput.setMaxLength(7);
        frequencyInput.setValue(PdaRadio.label(tuned));
        addRenderableWidget(new net.minecraft.client.gui.components.AbstractSliderButton(bodyX, bodyY + 38,
                Math.max(40, bodyWidth - field - 50), 17, Component.literal(PdaRadio.label(tuned)),
                (double) (tuned - PdaRadio.LOW) / (PdaRadio.HIGH - PdaRadio.LOW)) {
            private int frequency() {
                return PdaRadio.LOW + (int) Math.round(value * (PdaRadio.HIGH - PdaRadio.LOW));
            }
            @Override protected void updateMessage() { setMessage(Component.literal(PdaRadio.label(frequency()))); }
            @Override protected void applyValue() { frequencyInput.setValue(PdaRadio.label(frequency())); }
            @Override public void onRelease(double x, double y) {
                super.onRelease(x, y);
                tuneRadio();
            }
            @Override public boolean keyPressed(int key, int scan, int modifiers) {
                double old = value;
                boolean handled = super.keyPressed(key, scan, modifiers);
                if (old != value) tuneRadio();
                return handled;
            }
        });
        addRenderableWidget(frequencyInput);
        button(UiText.text("module.tune"), bodyX + bodyWidth - 42, bodyY + 38, 42, this::tuneRadio);
        int y = frameY + frameHeight - 30;
        radioInput = new EditBox(font, bodyX, y, bodyWidth - 60, 17, UiText.component("fm_message"));
        radioInput.setMaxLength(160);
        radioInput.setHint(UiText.component("message"));
        radioInput.setValue(radioDraft);
        radioInput.setResponder(value -> radioDraft = value);
        addRenderableWidget(radioInput);
        button(UiText.text("send"), bodyX + bodyWidth - 56, y, 56, this::sendRadio);
    }

    private void tuneRadio() {
        try {
            int tuned = new java.math.BigDecimal(frequencyInput.getValue().strip().replace(',', '.'))
                    .movePointRight(2).intValueExact();
            if (PdaRadio.valid(tuned)) {
                if (tuned != snapshot.getInt("Frequency")) action("frequency", tuned);
                return;
            }
        } catch (NumberFormatException | ArithmeticException ignored) {}
        HudNoticeClient.post(UiText.component("module.invalid_frequency"));
    }

    private void selectRadioPage(boolean intercepts) {
        if (viewingIntercepts == intercepts) return;
        viewingIntercepts = intercepts;
        rebuildWidgets();
    }

    private void sendRadio() {
        long now = Util.getMillis();
        if (radioInput == null || radioDraft.isBlank() || now - lastRadioSent < 1050) return;
        lastRadioSent = now;
        action("radio", snapshot.getInt("Frequency"), radioDraft);
        radioInput.setValue("");
        radioScroll = 0;
    }

    private void drawRadio(GuiGraphics g) {
        heading(g, viewingIntercepts ? "FM" : "FM  " + PdaRadio.label(snapshot.getInt("Frequency")) + "   ·   " + snapshot.getString("CallSign"));
        int top = bodyY + (viewingIntercepts ? 38 : 61), bottom = frameY + frameHeight - (viewingIntercepts ? 12 : 35);
        if (bottom <= top) return;
        g.fill(bodyX, top, bodyX + bodyWidth, bottom, PANEL);
        if (radioLines == null) {
            radioLines = new ArrayList<>();
            for (Tag raw : snapshot.getList(viewingIntercepts ? "Intercepts" : "Radio", Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) raw;
                Component line = viewingIntercepts ? FmIntercepts.display(row)
                        : Component.literal(row.getString("From") + "  " + row.getString("Text"));
                radioLines.addAll(font.split(line, bodyWidth - 12));
            }
        }
        var lines = radioLines;
        if (lines.isEmpty()) {
            g.drawString(font, UiText.text(viewingIntercepts ? "intercept.empty" : "channel_is_quiet"), bodyX + 6, top + 4, MUTED, false);
            return;
        }
        int visible = Math.max(1, (bottom - top - 5) / 10);
        int scroll = Math.clamp(viewingIntercepts ? interceptScroll : radioScroll, 0, Math.max(0, lines.size() - visible));
        if (viewingIntercepts) interceptScroll = scroll;
        else radioScroll = scroll;
        int end = lines.size() - scroll;
        int first = Math.max(0, end - visible);
        g.enableScissor(bodyX, top, bodyX + bodyWidth, bottom);
        for (int i = first; i < end; i++) g.drawString(font, lines.get(i), bodyX + 6, top + 4 + (i - first) * 10, TEXT, false);
        g.disableScissor();
    }

    @Override public boolean keyPressed(int key, int scan, int modifiers) {
        if (page == Page.RADIO && !viewingIntercepts && frequencyInput != null && frequencyInput.isFocused()
                && (key == 257 || key == 335)) { tuneRadio(); return true; }
        if (page == Page.RADIO && radioInput != null && radioInput.isFocused()
                && (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER)) {
            sendRadio();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    static void receiveGuide(GuideEditorMenu.Article article) {
        if (Minecraft.getInstance().screen instanceof PdaScreen screen && article.id().equals(screen.guideEntry)) {
            screen.guideText = article.body();
        }
    }

    private ListTag guideRowsTag() { return snapshot.getList("GuideRows", Tag.TAG_COMPOUND); }

    private CompoundTag selectedGuide() {
        for (Tag entry : guideRowsTag()) {
            CompoundTag row = (CompoundTag) entry;
            if (row.getString("Id").equals(guideEntry)) return row;
        }
        return null;
    }

    private static String guideTitle(CompoundTag row) {
        return row.contains("TitleKey") ? UiText.text(row.getString("TitleKey")) : row.getString("Title");
    }

    private void guideWidgets() {
        int footer = frameY + frameHeight - 28;
        if (guideEntry != null) {
            button(UiText.text("back_to_list"), bodyX, footer, 80, () -> {
                guideEntry = null;
                rebuildWidgets();
            });
            return;
        }
        var articles = guideRowsTag();
        int rows = guideRows();
        int pages = Math.max(1, (articles.size() + rows - 1) / rows);
        guidePage = Math.clamp(guidePage, 0, pages - 1);
        int start = guidePage * rows;
        for (int i = start; i < Math.min(start + rows, articles.size()); i++) {
            CompoundTag guide = articles.getCompound(i);
            button(guideTitle(guide), bodyX, bodyY + 19 + (i - start) * 20, bodyWidth, () -> {
                guideEntry = guide.getString("Id");
                guideText = null;
                guideScroll = 0;
                action("guide_read", 0, guideEntry);
                rebuildWidgets();
            });
        }
        if (guidePage > 0) button("‹", bodyX, footer, 24, () -> { guidePage--; rebuildWidgets(); });
        if (guidePage + 1 < pages) button("›", bodyX + bodyWidth - 24, footer, 24, () -> { guidePage++; rebuildWidgets(); });
    }

    private int guideRows() { return Math.max(1, (frameHeight - 97) / 20); }

    private void drawAssistantArchive(GuiGraphics g) {
        heading(g, UiText.text("assistant.archive_title"));
        var rows = snapshot.getList("AssistantRows", Tag.TAG_STRING);
        int found = rows.size();
        int remaining = Math.max(0, snapshot.getInt("AssistantTotal") - found);
        g.drawString(font, UiText.text("assistant.archive_count", found, remaining), bodyX, bodyY + 17, MUTED, false);
        int top = bodyY + 34, bottom = frameY + frameHeight - 15;
        if (bottom <= top) return;
        if (rows.isEmpty()) {
            g.drawWordWrap(font, UiText.component("assistant.archive_empty"), bodyX, top, bodyWidth, MUTED);
            return;
        }
        var cards = new ArrayList<List<net.minecraft.util.FormattedCharSequence>>();
        int contentHeight = 0;
        for (int i = 0; i < found; i++) {
            var lines = font.split(AssistantArchive.line(rows.getString(i)), bodyWidth - 33);
            cards.add(lines);
            contentHeight += lines.size() * 11 + 12;
        }
        int maxScroll = Math.max(0, contentHeight - (bottom - top));
        assistantScroll = Math.clamp(assistantScroll, 0, maxScroll);
        g.enableScissor(bodyX, top, bodyX + bodyWidth, bottom);
        int y = top - assistantScroll;
        for (var lines : cards) {
            int height = lines.size() * 11 + 8;
            g.fill(bodyX, y, bodyX + bodyWidth - 5, y + height, PANEL);
            g.fill(bodyX, y, bodyX + 2, y + height, ACCENTS[color]);
            g.drawString(font, "▶", bodyX + bodyWidth - 20, y + 4, ACCENTS[color], false);
            for (int i = 0; i < lines.size(); i++) {
                g.drawString(font, lines.get(i), bodyX + 8, y + 4 + i * 11, ACCENTS[color], false);
            }
            y += height + 4;
        }
        g.disableScissor();
        if (maxScroll > 0) {
            int thumb = Math.max(10, (bottom - top) * (bottom - top) / contentHeight);
            int position = top + (bottom - top - thumb) * assistantScroll / maxScroll;
            g.fill(bodyX + bodyWidth - 2, position, bodyX + bodyWidth, position + thumb, ACCENTS[color]);
        }
    }

    private void drawGuide(GuiGraphics g) {
        int unlocked = guideRowsTag().size();
        CompoundTag selected = selectedGuide();
        if (selected == null) {
            heading(g, UiText.text("guide_2") + unlocked + "/" + snapshot.getInt("GuideTotal"));
            if (unlocked == 0) g.drawWordWrap(font, UiText.component("insert_a_guide_flash_drive_into_the_permanent_slot_to_unlock"),
                    bodyX, bodyY + 20, bodyWidth, MUTED);
            int rows = guideRows();
            int pages = (unlocked + rows - 1) / rows;
            if (pages > 1) g.drawCenteredString(font, (guidePage + 1) + "/" + pages,
                    bodyX + bodyWidth / 2, frameY + frameHeight - 24, MUTED);
            return;
        }
        heading(g, guideTitle(selected));
        int top = bodyY + 18, bottom = frameY + frameHeight - 35;
        int visible = Math.max(1, (bottom - top) / 11);
        var lines = font.split(guideText == null ? UiText.component("guide_editor.pending") : guideText, bodyWidth - 12);
        guideScroll = Math.clamp(guideScroll, 0, Math.max(0, lines.size() - visible));
        g.fill(bodyX, top, bodyX + bodyWidth, bottom, PANEL);
        g.enableScissor(bodyX, top, bodyX + bodyWidth, bottom);
        for (int i = guideScroll; i < Math.min(lines.size(), guideScroll + visible); i++) {
            g.drawString(font, lines.get(i), bodyX + 6, top + 4 + (i - guideScroll) * 11, TEXT, false);
        }
        g.disableScissor();
    }

    private CompoundTag selectedOrder() {
        if (selectedOrder == null) return null;
        for (Tag item : snapshot.getList("Orders", Tag.TAG_COMPOUND)) {
            CompoundTag order = (CompoundTag) item;
            if (selectedOrder.equals(order.getUUID("Id"))) return order;
        }
        return null;
    }

    private void orderWidgets() {
        if (selectedOrder() != null) {
            button(UiText.text("back_to_list"), bodyX, frameY + frameHeight - 33, 76, () -> {
                selectedOrder = null;
                rebuildWidgets();
            });
            return;
        }
        int index = 0;
        for (Tag item : snapshot.getList("Orders", Tag.TAG_COMPOUND)) {
            CompoundTag order = (CompoundTag) item;
            String title = "review".equals(order.getString("State")) ? UiText.text("under_review_2") : UiText.text("in_progress_2");
            button(title + order.getString("Title"), bodyX, bodyY + 24 + index++ * 23, bodyWidth, () -> {
                selectedOrder = order.getUUID("Id");
                orderScroll = 0;
                rebuildWidgets();
            });
        }
    }

    private void drawOrders(GuiGraphics g) {
        CompoundTag order = selectedOrder();
        if (order == null) {
            heading(g, UiText.text("accepted_orders_2"));
            if (snapshot.getList("Orders", Tag.TAG_COMPOUND).isEmpty()) {
                g.drawString(font, UiText.text("no_accepted_orders"), bodyX, bodyY + 23, MUTED, false);
            }
            return;
        }
        heading(g, font.plainSubstrByWidth(order.getString("Title"), bodyWidth));
        String text = order.getString("Description") + UiText.text("required_2") + OrderText.items(order, "Required", minecraft.level.registryAccess())
                + UiText.text("reward_2") + OrderText.items(order, "Reward", minecraft.level.registryAccess());
        if (!order.getString("Reason").isEmpty()) text += UiText.text("revisions_requested_2") + order.getString("Reason");
        int limit = frameY + frameHeight - 38;
        int first = bodyY + 18;
        var lines = font.split(Component.literal(text), bodyWidth - 8);
        int visible = Math.max(1, (limit - first) / 11);
        orderScroll = Math.clamp(orderScroll, 0, Math.max(0, lines.size() - visible));
        for (int k = 0; k < visible && k + orderScroll < lines.size(); k++) {
            g.drawString(font, lines.get(k + orderScroll), bodyX, first + 11 * k, TEXT, false);
        }
    }

    private void codeWidgets() {
        var codes = snapshot.getList("Codes", Tag.TAG_STRING);
        int columns = bodyWidth >= 285 ? 3 : 2;
        int cellWidth = bodyWidth / columns;
        int perPage = columns * Math.max(1, (frameHeight - 99) / 18);
        codePage = Math.min(codePage, Math.max(0, (codes.size() - 1) / perPage));
        int start = codePage * perPage;
        for (int i = start; i < Math.min(codes.size(), start + perPage); i++) {
            int key = i + 1, slot = i - start;
            String code = codes.getString(i);
            String caption = String.format(Locale.ROOT, "%02d  %s", key, code);
            button(caption, bodyX + slot % columns * cellWidth, bodyY + 19 + slot / columns * 18,
                    cellWidth - 4, () -> {
                        minecraft.keyboardHandler.setClipboard(code);
                        copiedCode = key;
                    });
        }
        int controlsY = frameY + frameHeight - 27;
        if (codePage > 0) button("‹", bodyX, controlsY, 20, () -> {
            codePage--;
            rebuildWidgets();
        });
        if (start + perPage < codes.size()) button("›", bodyX + bodyWidth - 20, controlsY, 20, () -> {
            codePage++;
            rebuildWidgets();
        });
    }

    private void drawCodes(GuiGraphics g) {
        heading(g, UiText.text("crate_codes"));
        if (snapshot.getList("Codes", Tag.TAG_STRING).isEmpty()) {
            g.drawString(font, UiText.text("codes_are_available_during_a_raid"), bodyX, bodyY + 21, MUTED, false);
        }
        if (copiedCode > 0) {
            String text = UiText.text("copied_key_s", String.format(Locale.ROOT, "%02d", copiedCode));
            g.drawCenteredString(font, text, bodyX + bodyWidth / 2, frameY + frameHeight - 22, ACCENTS[color]);
        }
    }

    private void heading(GuiGraphics g, String text) {
        g.drawString(font, text, bodyX, bodyY, ACCENTS[color], false);
    }

    private void drawStatus(GuiGraphics g) {
        String location = snapshot.getString("RaidLocation");
        heading(g, location.isEmpty() ? UiText.text("raid_status") : font.plainSubstrByWidth(location, bodyWidth));
        row(g, 19, UiText.text("raid_ends_in"), snapshot.getBoolean("Active") ? clock(snapshot.getLong("Remaining")) : UiText.text("no_active_raid"));
        long immunity = snapshot.getLong("Immunity");
        row(g, 41, UiText.text("inhibitor_protection"), immunity > 0 ? clock(immunity) : "—");
        row(g, 63, UiText.text("participants"), Integer.toString(snapshot.getInt("Participants")));
        String lift = Lifts.title(snapshot.getCompound("Lift")).getString();
        row(g, 85, lift.isEmpty() ? UiText.text("extraction_elevator") : lift,
                snapshot.contains("Distance") ? snapshot.getInt("Distance") + UiText.text("m") : "—");
        String signal = snapshot.contains("LiftStatus") ? UiText.text(snapshot.getString("LiftStatus")) : UiText.text("no_data");
        if (snapshot.getLong("LiftBreak") > 0) signal += " · " + clock(snapshot.getLong("LiftBreak"));
        row(g, 107, UiText.text("elevator_signal"), signal);
        if (snapshot.getLong("Barrier") > 0) row(g, 129, UiText.text("leave_the_barrier_edge"), clock(snapshot.getLong("Barrier")));
        else if (snapshot.getLong("Combat") > 0) row(g, 129, UiText.text("combat.status"), clock(snapshot.getLong("Combat")));
        else if (snapshot.contains("Phase")) row(g, 129, UiText.text(snapshot.getString("Phase")), clock(snapshot.getLong("PhaseTime")));
        else if (snapshot.getLong("Cooldown") > 0) row(g, 129, UiText.text("re_entry_in"), clock(snapshot.getLong("Cooldown")));
        else if (snapshot.getBoolean("Restoring")) row(g, 129, "Overworld", UiText.text("rollback"));
    }

    private void row(GuiGraphics g, int offset, String label, String value) {
        int y = bodyY + offset;
        g.fill(bodyX, y, bodyX + bodyWidth, y + 19, PANEL);
        g.drawString(font, font.plainSubstrByWidth(label, Math.max(1, bodyWidth - font.width(value) - 16)), bodyX + 5, y + 6, MUTED, false);
        g.drawString(font, value, bodyX + bodyWidth - font.width(value) - 5, y + 6, TEXT, true);
    }

    private void openMapPicker() {
        pickingMap = true;
        pickerPage = 0;
        rebuildWidgets();
    }

    private void mapPickerWidgets() {
        ListTag maps = snapshot.getList("Maps", Tag.TAG_COMPOUND);
        int rows = Math.max(1, mapHeight / 20);
        int first = pickerPage * rows;
        for (int i = first; i < Math.min(first + rows, maps.size()); i++) {
            CompoundTag row = maps.getCompound(i);
            String id = row.getString("Id");
            boolean chosen = id.equals(snapshot.getCompound("Map").getString("Id"));
            String name = font.plainSubstrByWidth(row.getString("Name"), Math.max(1, bodyWidth - 24));
            addRenderableWidget(new FieldButton(bodyX, mapY + (i - first) * 20, bodyWidth, 18, name,
                    ACCENTS[color], chosen, () -> {
                        pickingMap = false;
                        PacketDistributor.sendToServer(new Pda.Request(mapRevision, id));
                        rebuildWidgets();
                    }));
        }
        int bottom = frameY + frameHeight - 29;
        button(UiText.text("back"), bodyX, bottom, 63, () -> { pickingMap = false; rebuildWidgets(); });
        if (pickerPage > 0) button("‹", bodyX + 67, bottom, 27, () -> { pickerPage--; rebuildWidgets(); });
        if (first + rows < maps.size()) button("›", bodyX + 98, bottom, 27, () -> { pickerPage++; rebuildWidgets(); });
    }

    private void drawMap(GuiGraphics g, int mouseX, int mouseY) {
        CompoundTag map = snapshot.getCompound("Map");
        String title = map.isEmpty() ? UiText.text("sector_map") : map.getString("Name");
        heading(g, font.plainSubstrByWidth(title, Math.max(1, bodyWidth - (bodyWidth < 263 ? 48 : 0))));
        g.fill(mapX, mapY, mapX + mapWidth, mapY + mapHeight, 0xA9253436);
        if (map.isEmpty()) {
            g.drawWordWrap(font, Component.literal(snapshot.isEmpty() ? UiText.text("loading") :
                    UiText.text("no_map_has_been_published_an_administrator_can_create_one_wi")),
                    mapX + 8, mapY + 8, mapWidth - 16, TEXT);
            return;
        }
        if (mapTexture == null) {
            String message = map.getBoolean("ScanFailed") ? UiText.text("map_scan_failed")
                    : UiText.text("waiting_for_terrain_scan");
            g.drawString(font, message, mapX + 8, mapY + 8, TEXT, false);
            return;
        }
        int left = screenX(0), top = screenY(0), right = screenX(1), bottom = screenY(1);
        int clipLeft = Math.max(mapX, left), clipTop = Math.max(mapY, top);
        int clipRight = Math.min(mapX + mapWidth, right), clipBottom = Math.min(mapY + mapHeight, bottom);
        g.enableScissor(clipLeft, clipTop, clipRight, clipBottom);
        g.blit(mapTexture, left, top, right - left, bottom - top, 0.0F, 0.0F, cells, cells, cells, cells);
        if (grid) {
            for (int i = 0; i <= 8; i++) {
                int x = screenX(i / 8.0), y = screenY(i / 8.0);
                g.fill(x, mapY, x + 1, mapY + mapHeight, 0x5549534F);
                g.fill(mapX, y, mapX + mapWidth, y + 1, 0x5549534F);
            }
        }
        int accent = ACCENTS[color];
        if (minecraft.player != null && minecraft.level.dimension().location().toString().equals(map.getString("World"))) {
            int px = worldX(map, minecraft.player.getX()), py = worldZ(map, minecraft.player.getZ());
            if (routeLine && selected != null && insideMap(px, py)) {
                line(g, px, py, worldX(map, selected.pos.getX() + .5), worldZ(map, selected.pos.getZ() + .5), accent);
            }
            if (playerMarker) {
                g.fill(px - 5, py, px + 6, py + 1, TEXT);
                g.fill(px, py - 5, px + 1, py + 6, TEXT);
                g.fill(px - 2, py - 2, px + 3, py + 3, accent);
            }
        }
        for (Pin pin : pins(map)) {
            int x = worldX(map, pin.pos.getX() + .5), y = worldZ(map, pin.pos.getZ() + .5);
            int tint = pin.equals(selected) ? accent : pin.lift ? 0xFFE8B866 : TEXT;
            g.fill(x - 3, y - 3, x + 4, y + 4, 0xFF141A1A);
            g.fill(x - 2, y - 2, x + 3, y + 3, tint);
            if (pin.equals(selected)) {
                String name = font.plainSubstrByWidth(pin.name, mapWidth - 12);
                int labelX = Math.clamp(x + 6, mapX + 2, Math.max(mapX + 2, mapX + mapWidth - font.width(name) - 4));
                int labelY = Math.clamp(y - 4, mapY + 2, Math.max(mapY + 2, mapY + mapHeight - 10));
                g.fill(labelX - 2, labelY - 2, labelX + font.width(name) + 2, labelY + 9, 0xEE101B20);
                g.drawString(font, name, labelX, labelY, TEXT, false);
            }
        }
        g.disableScissor();
        g.drawString(font, "N ↑", mapX + 6, mapY + 5, TEXT, true);
        String detail = selected == null ? "" : selected.name;
        if (showMapCoordinates()) {
            String range = minElevation <= maxElevation ? UiText.text("terrain_y") + minElevation + "… " + maxElevation
                    : UiText.text("elevation_unknown");
            detail = selected == null ? range : selected.name + " · " + formatCoordinates(selected.pos);
            if (mouseX >= clipLeft && mouseX < clipRight && mouseY >= clipTop && mouseY < clipBottom) {
                double relativeX = (mouseX - left) / (double) (right - left);
                double relativeZ = (mouseY - top) / (double) (bottom - top);
                int column = Math.min(cells - 1, (int) (relativeX * cells));
                int row = Math.min(cells - 1, (int) (relativeZ * cells));
                int index = row * cells + column;
                int[] colors = map.getIntArray("Colors"), heights = map.getIntArray("Elevations");
                int x = map.getInt("X") + (int) (relativeX * map.getInt("Width"));
                int z = map.getInt("Z") + (int) (relativeZ * map.getInt("Height"));
                String y = index < heights.length && heights.length == colors.length && colors[index] != 0
                        ? Integer.toString(heights[index]) : "—";
                detail = "X " + x + "   Y " + y + "   Z " + z;
            }
        }
        if (map.getBoolean("ScanPending")) detail += UiText.text("updating");
        g.drawString(font, font.plainSubstrByWidth(detail, mapWidth), mapX, mapY + mapHeight + 4, accent, false);
    }

    private boolean showMapCoordinates() {
        return minecraft.player != null && !minecraft.player.isReducedDebugInfo();
    }

    private static String formatCoordinates(BlockPos pos) {
        return "X " + pos.getX() + "   Y " + pos.getY() + "   Z " + pos.getZ();
    }

    private void markerWidgets() {
        if (mapWidth == bodyWidth) return;
        List<Pin> markers = pins(snapshot.getCompound("Map"));
        int rows = Math.max(0, (mapHeight - 55) / 19);
        if (rows == 0) return;
        markerPage = Math.min(markerPage, Math.max(0, (markers.size() - 1) / rows));
        int x = mapX + mapWidth + 9;
        for (int i = markerPage * rows; i < Math.min(markers.size(), (markerPage + 1) * rows); i++) {
            Pin pin = markers.get(i);
            button((pin.lift ? "↥ " : "• ") + pin.name, x, mapY + 31 + (i % rows) * 19, 128, () -> {
                selectRoute(pin);
                resetMap();
            });
        }
        if (markerPage > 0) button("‹", x, mapY + mapHeight - 19, 22, () -> {
            markerPage--;
            rebuildWidgets();
        });
        if ((markerPage + 1) * rows < markers.size()) button("›", x + 25, mapY + mapHeight - 19, 22, () -> {
            markerPage++;
            rebuildWidgets();
        });
    }

    private void drawMapSummary(GuiGraphics g) {
        int x = mapX + mapWidth + 8;
        int right = bodyX + bodyWidth;
        g.fill(x, mapY, right, mapY + mapHeight, PANEL);
        g.drawString(font, UiText.text("landmarks"), x + 5, mapY + 5, ACCENTS[color], false);
        String time = snapshot.getBoolean("Active") ? UiText.text("raid") + clock(snapshot.getLong("Remaining")) : UiText.text("out_of_raid_2");
        g.drawString(font, time, x + 5, mapY + 18, TEXT, false);
    }

    private static String clock(long seconds) {
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private static int terrainColor(int[] colors, int[] heights, int size, int x, int z, int min, int max) {
        int i = z * size + x;
        int color = colors[i];
        int r = color >> 16 & 255, green = color >> 8 & 255, b = color & 255;
        int palette;
        boolean water = b > r + 18 && b > green + 12;
        if (water) palette = 0x356681;
        else if (green > r + 10 && green > b + 10) palette = 0x657B57;
        else if (r > b + 45 && green > b + 32) palette = 0x9D8764;
        else if (r + green + b > 550) palette = 0xA8AFAC;
        else palette = 0x7E8780;
        int shade = 0;
        if (heights.length == colors.length) {
            int dz = z == 0 || colors[i - size] == 0 ? 0 : heights[i] - heights[i - size];
            int dx = x == 0 || colors[i - 1] == 0 ? 0 : heights[i] - heights[i - 1];
            shade = Math.clamp(dz * 3 + dx * 2, -17, 18);
            if (!water) {
                shade += 42 * (heights[i] - min) / Math.max(16, max - min) - 19;
                int band = Math.floorDiv(heights[i], 8);
                if (band > Math.floorDiv(heights[i] - dz, 8) || band > Math.floorDiv(heights[i] - dx, 8)) shade -= 24;
            }
        }
        return Math.clamp((palette >> 16 & 255) + shade, 0, 255) << 16
                | Math.clamp((palette >> 8 & 255) + shade, 0, 255) << 8 | Math.clamp((palette & 255) + shade, 0, 255);
    }

    private void line(GuiGraphics g, int x, int y, int toX, int toY, int color) {
        int steps = Math.max(Math.abs(toX - x), Math.abs(toY - y));
        for (int i = 0; i < steps; i += 5) {
            int px = x + (toX - x) * i / steps, py = y + (toY - y) * i / steps;
            g.fill(px, py, px + 2, py + 2, color);
        }
    }

    private List<Pin> pins(CompoundTag map) {
        List<Pin> pins = new ArrayList<>();
        for (Tag entry : map.getList("Markers", Tag.TAG_COMPOUND)) {
            CompoundTag data = (CompoundTag) entry;
            pins.add(new Pin(data.getString("Name"), BlockPos.of(data.getLong("Pos")), false));
        }
        if (map.getString("World").equals("minecraft:overworld")) {
            for (Tag entry : snapshot.getList("Lifts", Tag.TAG_COMPOUND)) {
                CompoundTag liftData = (CompoundTag) entry;
                BlockPos lift = BlockPos.of(liftData.getLong("Pos"));
                if (lift.getX() >= map.getInt("X") && lift.getX() < map.getInt("X") + map.getInt("Width")
                        && lift.getZ() >= map.getInt("Z") && lift.getZ() < map.getInt("Z") + map.getInt("Height")) {
                    String name = Lifts.title(liftData).getString();
                    if (liftData.getBoolean("Broken")) name += " ×";
                    pins.add(new Pin(name, lift, true));
                }
            }
        }
        return pins;
    }

    private void selectLift() {
        Pin lift = pins(snapshot.getCompound("Map")).stream().filter(Pin::lift)
                .min(java.util.Comparator.comparingDouble(pin -> minecraft.player == null ? 0
                        : pin.pos.distToCenterSqr(minecraft.player.position()))).orElse(null);
        if (lift == null) {
            if (minecraft.player != null) minecraft.player.sendSystemMessage(UiText.component("the_elevator_is_outside_the_published_map"));
            return;
        }
        selectRoute(lift);
        resetMap();
    }

    private String routeKey(CompoundTag map) {
        if (map.getString("Id").isEmpty() || minecraft.player == null) return "";
        var server = minecraft.getCurrentServer();
        var local = minecraft.getSingleplayerServer();
        String world = local != null ? local.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).normalize().toString()
                : server == null ? "" : server.ip;
        if (world.isEmpty()) return "";
        return "route." + minecraft.player.getUUID() + "|" + world + "|" + map.getString("World") + "|" + map.getString("Id");
    }

    private static String pinId(Pin pin) { return (pin.lift ? "lift:" : "marker:") + pin.pos.asLong(); }

    private void restoreRoute(CompoundTag map) {
        String key = routeKey(map);
        if (key.isEmpty()) return;
        String id = preferences.getProperty(key, "");
        selected = id.isEmpty() ? null : pins(map).stream().filter(pin -> pinId(pin).equals(id)).findFirst().orElse(null);
    }

    private void selectRoute(Pin pin) {
        selected = pin;
        String key = routeKey(snapshot.getCompound("Map"));
        if (key.isEmpty()) return;
        if (pin == null) preferences.remove(key);
        else preferences.setProperty(key, pinId(pin));
        saveSettings();
    }

    private void resetMap() { zoom = 1; panX = 0; panY = 0; }
    private int worldX(CompoundTag map, double x) { return screenX((x - map.getInt("X")) / map.getInt("Width")); }
    private int worldZ(CompoundTag map, double z) { return screenY((z - map.getInt("Z")) / map.getInt("Height")); }
    private int screenX(double fraction) { return mapX + (int) Math.round((.5 + (fraction - .5) * zoom) * terrainWidth + (mapWidth - terrainWidth) / 2.0 + panX); }
    private int screenY(double fraction) { return mapY + (int) Math.round((.5 + (fraction - .5) * zoom) * terrainHeight + (mapHeight - terrainHeight) / 2.0 + panY); }

    private boolean insideMap(double x, double y) {
        return x >= mapX && x < mapX + mapWidth && y >= mapY && y < mapY + mapHeight;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (page == Page.RADIO) {
            int delta = (int) Math.signum(dy) * 3;
            if (viewingIntercepts) interceptScroll = Math.max(0, interceptScroll + delta);
            else radioScroll = Math.max(0, radioScroll + delta);
            return true;
        }
        if (page == Page.ASSISTANT) {
            assistantScroll = Math.max(0, assistantScroll - (int) Math.signum(dy) * 28);
            return true;
        }
        if (page == Page.GUIDE && guideEntry != null) {
            guideScroll = Math.max(0, guideScroll - (int) Math.signum(dy) * 3);
            return true;
        }
        if (page == Page.ORDERS && selectedOrder() != null) {
            orderScroll = Math.max(0, orderScroll - (int) Math.signum(dy) * 3);
            return true;
        }
        if (page != Page.MAP || pickingMap || !insideMap(x, y)) return super.mouseScrolled(x, y, dx, dy);
        double next = Math.clamp(zoom * Math.pow(1.2, dy), 1.0, 5.0);
        double centerX = x - mapX - mapWidth * .5, centerY = y - mapY - mapHeight * .5;
        panX = centerX - (centerX - panX) * next / zoom;
        panY = centerY - (centerY - panY) * next / zoom;
        zoom = next;
        clampPan();
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && !loading() && page == Page.ASSISTANT && playArchiveLine(x, y)) return true;
        if (button != 0 || page != Page.MAP || pickingMap || !insideMap(x, y)) return super.mouseClicked(x, y, button);
        dragging = true;
        dragDistance = 0;
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (!dragging || button != 0) return super.mouseDragged(x, y, button, dx, dy);
        panX += dx;
        panY += dy;
        dragDistance += Math.abs(dx) + Math.abs(dy);
        clampPan();
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (!dragging || button != 0) return super.mouseReleased(x, y, button);
        dragging = false;
        if (dragDistance < 4 && insideMap(x, y)) {
            CompoundTag map = snapshot.getCompound("Map");
            double best = 100;
            Pin closest = null;
            for (Pin pin : pins(map)) {
                double dx = worldX(map, pin.pos.getX() + .5) - x, dy = worldZ(map, pin.pos.getZ() + .5) - y;
                double dist = dx * dx + dy * dy;
                if (dist < best) { best = dist; closest = pin; }
            }
            selectRoute(closest);
        }
        return true;
    }

    private void clampPan() {
        double x = Math.max(0, (zoom * terrainWidth - mapWidth) * .5);
        double y = Math.max(0, (zoom * terrainHeight - mapHeight) * .5);
        panX = Math.clamp(panX, -x, x);
        panY = Math.clamp(panY, -y, y);
    }

    private boolean playArchiveLine(double x, double y) {
        int top = bodyY + 34;
        if (x < bodyX || x >= bodyX + bodyWidth - 5 || y < top || y >= frameY + frameHeight - 15) return false;
        int rowY = top - assistantScroll;
        var rows = snapshot.getList("AssistantRows", Tag.TAG_STRING);
        for (int index = 0; index < rows.size(); index++) {
            String id = rows.getString(index);
            int height = font.split(AssistantArchive.line(id), bodyWidth - 33).size() * 11 + 8;
            if (y >= rowY && y < rowY + height) {
                AssistantAudio.preview(id);
                return true;
            }
            rowY += height + 4;
        }
        return false;
    }

    private static void readPreferences() {
        if (preferences != null) return;
        preferences = new Properties();
        try (Reader reader = Files.newBufferedReader(settingsPath(), StandardCharsets.UTF_8)) {
            preferences.load(reader);
        } catch (IOException | IllegalArgumentException ignored) {}
    }

    private static int accentIndex() {
        readPreferences();
        String saved = preferences.getProperty("accent", "0");
        return saved.matches("[0-3]") ? Integer.parseInt(saved) : 0;
    }

    static int assistantAccent() { return ACCENTS[accentIndex()]; }

    static int assistantVolume() {
        readPreferences();
        try {
            return Math.clamp(Integer.parseInt(preferences.getProperty("assistantVolume", "100")), 0, 100);
        } catch (NumberFormatException ignored) {
            return 100;
        }
    }

    private static Path settingsPath() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("config/raidstormfall-pda.properties");
    }

    private boolean saveSettings() {
        preferences.setProperty("accent", Integer.toString(color));
        preferences.setProperty("fieldStyle", Boolean.toString(fieldStyle));
        preferences.setProperty("grid", Boolean.toString(grid));
        preferences.setProperty("playerMarker", Boolean.toString(playerMarker));
        preferences.setProperty("routeLine", Boolean.toString(routeLine));
        preferences.setProperty("compact", Boolean.toString(compact));
        preferences.setProperty("opacity", Integer.toString(opacity));
        Path path = settingsPath();
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                preferences.store(writer, "Raid:Stormfall PDA");
            }
            return true;
        } catch (IOException e) {
            if (minecraft.player != null) minecraft.player.sendSystemMessage(UiText.component("could_not_save_pda_settings"));
            return false;
        }
    }
}
