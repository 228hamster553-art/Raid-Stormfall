package dev.raidstormfall;

import java.util.ArrayList;
import java.util.List;

final class TerminalAppearance {
    private static final List<String> COMMON=List.of("deploy","orders","heater.title","economy.shop",
            "change_guest_code","set_password","copy_address_and_deploy","code_copied_deploy","deploy_without_copying",
            "go_back","unlock_terminal","go_to_a_terminal_by_code","to_my_bunker","heater.back",
            "economy.withdraw","economy.zones","economy.zone_open","terminal.previous","terminal.next");

    static List<String> keys(){
        var keys=new ArrayList<>(COMMON);
        for(var product:BunkerEconomy.Product.values())keys.add(productKey(product));
        return keys;
    }

    static String productKey(BunkerEconomy.Product product){return "product."+product.name().toLowerCase(java.util.Locale.ROOT);}

    static String defaultName(String key){
        if(!key.startsWith("product."))return UiText.text(key);
        for(var product:BunkerEconomy.Product.values())if(productKey(product).equals(key)){
            return product==BunkerEconomy.Product.LOADOUT_EXTENDED?UiText.text("module.loadout_extended"):product.item().getDescription().getString();
        }
        return key;
    }

    static String label(String key){
        String custom=BunkerPanelScreen.style().getCompound("Labels").getString(key);
        return custom.isEmpty()?defaultName(key):custom;
    }

    private TerminalAppearance(){}
}
