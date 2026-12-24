package dev.raidstormfall;

import java.util.List;

final class AdminCommandCatalog {
    record Section(String category,String group) {}
    static final List<String> CATEGORIES=List.of("all","raids","bunker","map","world","players","service");

    static Section section(List<String> literal) {
        String root=literal.getFirst(), branch=literal.size()>1?literal.get(1):"";
        if(root.equals("raidstormfall")) return switch(branch){
            case "world" -> new Section("world","snapshots");
            case "coordinates","admin","help","" -> new Section("service","settings");
            case "bunker","extract" -> new Section("bunker","travel");
            case "death","corpses" -> new Section("raids","corpses");
            case "cooldown" -> new Section("raids","cooldown");
            default -> new Section("raids","lifecycle");
        };
        return switch(root){
            case "raidleave" -> new Section("raids","travel");
            case "raidvant" -> new Section("bunker","terminals");
            case "raidveot" -> new Section("bunker","lifts");
            case "raidveins","raidbunkercavern" -> new Section("bunker","geology");
            case "raididentity" -> new Section("players","identity");
            case "raidzone" -> new Section("map","zones");
            case "raidadmin","raidnotices" -> new Section("service","settings");
            case "raidmap" -> new Section("map","maps");
            case "raidlocation" -> new Section("map","locations");
            case "raidbarrier" -> new Section("map","barriers");
            case "raidtoxin" -> new Section("map","toxins");
            case "raidscan","raidscanners" -> new Section("world","scanners");
            case "raidrockets","raidmissilezone" -> new Section("world","missiles");
            case "raidsatellites" -> new Section("world","satellites");
            case "raidevent" -> new Section("world","events");
            case "raidworld" -> new Section("world","snapshots");
            case "raidmic","whisper" -> new Section("players","voice");
            case "raidcensor" -> new Section("players","censor");
            case "raidmedical" -> new Section("players","medical");
            case "craftqueue" -> new Section("players","craft");
            default -> new Section("service","commands");
        };
    }

    static String category(String key) { return UiText.text("admin.category."+key); }
    static String group(String key) { return UiText.text("admin.group."+key); }

    static String describe(List<String> literal,Section section) {
        String root=literal.getFirst();
        String action=literal.size()>1?literal.getLast():"open";
        String exact=UiText.text("admin.desc."+root+"_"+String.join("_",literal.subList(1,literal.size())));
        if(!exact.startsWith("raidstormfall.ui.")) return exact;
        String direct=UiText.text("admin.desc.action_"+action,group(section.group()));
        if(!direct.startsWith("raidstormfall.ui.")) return direct;
        if(literal.size()==1) return UiText.text("admin.desc.feature",group(section.group()));
        String parent=literal.size()>2?literal.get(literal.size()-2):action;
        return UiText.text("admin.desc.setting",group(section.group()),parent.equals(action)?action:parent+" "+action);
    }

    private AdminCommandCatalog() {}
}
