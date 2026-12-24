package dev.raidstormfall;

enum PdaGuide {
    // Preserve this order for migrating profiles saved before the catalog editor.
    CRATES("crate_locks", "crate_locks"),
    TERMINALS("terminals_and_elevators", "terminals"),
    TOXINS("toxins", "toxins"),
    BARRIER("barrier", "barrier"),
    ORDERS("orders", "orders"),
    HEAT("guide.heat_title", "heat"),
    ENERGY("guide.energy_title", "energy"),
    CHAT("guide.chat_title", "chat"),
    RAIDS("guide.raids_title", "raids"),
    LOCATIONS("guide.locations_title", "locations"),
    UPGRADES("guide.upgrades_title", "upgrades");

    final String title;
    final String text;

    PdaGuide(String title, String text) {
        this.title = title;
        this.text = "guide." + text;
    }

    boolean unlocked(int mask) { return (mask & 1 << ordinal()) != 0; }
}
