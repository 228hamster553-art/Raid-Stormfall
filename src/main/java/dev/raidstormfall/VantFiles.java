package dev.raidstormfall;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

final class VantFiles {
    static final int MAX_FILES = 32;
    static final List<String> FIRMWARE = List.of("radio","map","music","hound","group");
    static final String LINK = "vpft_link";

    private VantFiles() {}

    static CompoundTag file(String kind, String title, String extension) {
        var file = new CompoundTag();
        file.putString("Id", UUID.randomUUID().toString());
        file.putString("Kind", kind);
        file.putString("Name", title + extension);
        file.putString("Extension", extension);
        return file;
    }

    static ListTag contents(CompoundTag disk) {
        return disk.getList("Contents", Tag.TAG_COMPOUND);
    }

    static int kb(ListTag files) {
        int bytes = 0;
        for (Tag file : files) bytes += 80 + file.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        return (bytes + 1023) / 1024;
    }

    static boolean fits(ListTag files) {
        return files.size() <= MAX_FILES && kb(files) <= Vant.MAX_SIZE;
    }

    static CompoundTag names(ListTag files) {
        var result = new CompoundTag();
        var rows = new ListTag();
        for (Tag item : files) {
            var file = (CompoundTag)item;
            var summary = new CompoundTag();
            summary.putString("Name", file.getString("Name"));
            summary.putString("Kind", file.getString("Kind"));
            rows.add(summary);
        }
        result.put("Entries", rows);
        result.putInt("Size", kb(files));
        return result;
    }

    static CompoundTag wallet(String id) {
        var file = file("wallet", id, ".VPW");
        file.putString("Wallet", id);
        return file;
    }

    static String firmwareTitle(String id){
        return switch(id){
            case "radio"->"Radio booster";
            case "map"->"Cartography";
            case "music"->"MP3 player";
            case "hound"->"Hound";
            case "group"->"Group access";
            default->"Firmware";
        };
    }

    static ListTag firmware(CompoundTag request) {
        var validated = new ListTag();
        for (Tag raw : request.getList("Firmware", Tag.TAG_STRING)) {
            if (FIRMWARE.contains(raw.getAsString()) && !validated.contains(raw)) validated.add(StringTag.valueOf(raw.getAsString()));
        }
        return validated;
    }
}
