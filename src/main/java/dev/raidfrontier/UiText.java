package dev.raidfrontier;

import net.minecraft.network.chat.Component;

final class UiText {
    private UiText() {}

    static Component component(String key, Object... args) {
        return Component.translatable("raidfrontier.ui." + key, args);
    }

    static String text(String key, Object... args) {
        return component(key, args).getString();
    }
}
