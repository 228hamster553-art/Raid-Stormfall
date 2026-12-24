package dev.raidstormfall;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

final class GuideCatalog extends SavedData {
    static final int LIMIT = 64, TITLE_LIMIT = 96, TEXT_LIMIT = 4096;
    private static final Factory<GuideCatalog> FACTORY = new Factory<>(GuideCatalog::new, GuideCatalog::load, null);
    private static final Map<String, PdaGuide> BUILTINS = new LinkedHashMap<>();
    private static final List<String> FIELDS = List.of("TitleRu", "TitleEn", "TextRu", "TextEn");
    static {
        for (PdaGuide original : PdaGuide.values()) BUILTINS.put(builtinId(original), original);
    }

    private final Map<String, CompoundTag> articles = new LinkedHashMap<>();
    private int starter = 3, revision;

    private GuideCatalog() {
        for (String id : BUILTINS.keySet()) articles.put(id, new CompoundTag());
    }

    static GuideCatalog get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(FACTORY, "raidstormfall_guide_catalog");
    }

    static String builtinId(PdaGuide guide) {
        return "builtin:" + guide.name().toLowerCase(Locale.ROOT);
    }

    private static GuideCatalog load(CompoundTag tag, HolderLookup.Provider lookup) {
        GuideCatalog catalog = new GuideCatalog();
        if (tag.contains("Articles", Tag.TAG_LIST)) {
            catalog.articles.clear();
            for (Tag entry : tag.getList("Articles", Tag.TAG_COMPOUND)) {
                CompoundTag row = (CompoundTag) entry;
                catalog.articles.put(row.getString("Id"), row.getCompound("Content"));
            }
        }
        if (tag.contains("Starter", Tag.TAG_INT)) catalog.starter = Math.clamp(tag.getInt("Starter"), 0, LIMIT);
        catalog.revision = tag.getInt("Revision");
        return catalog;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        var list = new ListTag();
        articles.forEach((id, content) -> {
            var row = new CompoundTag();
            row.putString("Id", id);
            row.put("Content", content.copy());
            list.add(row);
        });
        tag.put("Articles", list);
        tag.putInt("Starter", starter);
        tag.putInt("Revision", revision);
        return tag;
    }

    int size() { return articles.size(); }
    int revision() { return revision; }
    int starter() { return starter; }

    String lastId() {
        String result = "";
        for (String id : articles.keySet()) result = id;
        return result;
    }
    Set<String> ids() { return articles.keySet(); }

    private String localized(CompoundTag row, String prefix, boolean russian) {
        String primary = row.getString(prefix + (russian ? "Ru" : "En"));
        return primary.isEmpty() ? row.getString(prefix + (russian ? "En" : "Ru")) : primary;
    }

    private boolean russian(ServerPlayer player) {
        return player.clientInformation().language().toLowerCase(Locale.ROOT).startsWith("ru");
    }

    private void label(CompoundTag tag, String id, CompoundTag row, boolean russian) {
        String explicit = row.getString(russian ? "TitleRu" : "TitleEn");
        PdaGuide original = BUILTINS.get(id);
        tag.putString("Id", id);
        if (!explicit.isEmpty()) tag.putString("Title", explicit);
        else if (original != null) tag.putString("TitleKey", original.title);
        else tag.putString("Title", localized(row, "Title", russian));
    }

    Component body(ServerPlayer player, String id) {
        var row = articles.get(id);
        if (row == null) return Component.empty();
        boolean russian = russian(player);
        String explicit = row.getString(russian ? "TextRu" : "TextEn");
        if (!explicit.isEmpty()) return Component.literal(explicit);
        PdaGuide original = BUILTINS.get(id);
        return original == null ? Component.literal(localized(row, "Text", russian)) : UiText.component(original.text);
    }

    ListTag labels(ServerPlayer player, Set<String> filter) {
        var result = new ListTag();
        boolean russian = russian(player);
        articles.forEach((id, row) -> {
            if (filter != null && !filter.contains(id)) return;
            var label = new CompoundTag();
            label(label, id, row, russian);
            result.add(label);
        });
        return result;
    }

    CompoundTag document(String id) {
        CompoundTag row = articles.get(id);
        if (row == null) return new CompoundTag();
        var result = row.copy();
        result.putString("Id", id);
        var original = BUILTINS.get(id);
        if (original != null) {
            result.putString("TitleKey", original.title);
            result.putString("TextKey", original.text);
        }
        return result;
    }

    String write(int expected, String id, CompoundTag input) {
        if (expected != revision) return "stale";
        boolean created = id.isEmpty();
        if ((!created && !articles.containsKey(id)) || (created && articles.size() >= LIMIT)) return "unavailable";
        var data = new CompoundTag();
        for (String field : FIELDS) {
            String text = input.getString(field).replace("\r\n", "\n").replace('\r', '\n').strip();
            int limit = field.startsWith("Title") ? TITLE_LIMIT : TEXT_LIMIT;
            if (text.length() > limit || (field.startsWith("Title") && text.indexOf('\n') >= 0)
                    || text.chars().anyMatch(c -> c < 32 && c != '\n' && c != '\t')) return "invalid";
            if (!text.isEmpty()) data.putString(field, text);
        }
        if (!BUILTINS.containsKey(id)) {
            boolean ru = data.contains("TitleRu") && data.contains("TextRu");
            boolean en = data.contains("TitleEn") && data.contains("TextEn");
            if (!ru && !en) return "invalid";
        }
        articles.put(created ? UUID.randomUUID().toString() : id, data);
        changed();
        return "saved";
    }

    String remove(int expected, String id) {
        if (expected != revision) return "stale";
        if (articles.remove(id) == null) return "unavailable";
        changed();
        return "deleted";
    }

    String setStarter(int expected, int amount) {
        if (expected != revision) return "stale";
        if (amount < 0 || amount > LIMIT) return "invalid";
        starter = amount;
        changed();
        return "saved";
    }

    private void changed() {
        revision++;
        setDirty();
    }

    List<String> locked(Set<String> owned) {
        var list = new ArrayList<>(articles.keySet());
        list.removeAll(owned);
        return list;
    }
}
