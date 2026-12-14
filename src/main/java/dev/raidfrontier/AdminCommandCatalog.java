package dev.raidfrontier;

import java.util.List;

final class AdminCommandCatalog {
    record Section(String category,String group) {}
    static final List<String> CATEGORIES=List.of("all","raids","bunker","map","world","players","service");

    static Section section(List<String> literal) {
        String root=literal.getFirst(), branch=literal.size()>1?literal.get(1):"";
        if(root.equals("raidfrontier")) return new Section("service","aliases");
        if(root.equals("raidstormfall")) return switch(branch){
            case "module" -> new Section("bunker","modules");
            case "world" -> new Section("world","snapshots");
            case "assistant" -> new Section("players","assistant");
            case "coordinates","notices","admin","help","" -> new Section("service","settings");
            case "bunker","extract" -> new Section("bunker","travel");
            case "death","corpses" -> new Section("raids","corpses");
            case "cooldown" -> new Section("raids","cooldown");
            default -> new Section("raids","lifecycle");
        };
        return switch(root){
            case "raidleave" -> new Section("raids","travel");
            case "raidheat" -> new Section("bunker","heat");
            case "raidlift" -> new Section("bunker","lifts");
            case "raidcrate" -> new Section("bunker","crates");
            case "raidmap" -> new Section("map","maps");
            case "raidlocation" -> new Section("map","locations");
            case "raidbarrier" -> new Section("map","barriers");
            case "raidtoxin" -> new Section("map","toxins");
            case "raidscan","raidscanners" -> new Section("world","scanners");
            case "raidmissile","raidmissiles","raidmissilezone" -> new Section("world","missiles");
            case "raidsatellites" -> new Section("world","satellites");
            case "raidevent" -> new Section("world","events");
            case "raidworld","raidsnapshot" -> new Section("world","snapshots");
            case "raidguides" -> new Section("players","assistant");
            case "raidfm" -> new Section("players","fm");
            case "raidmic","whisper" -> new Section("players","voice");
            case "raidcensor" -> new Section("players","censor");
            case "raidmedical" -> new Section("players","medical");
            case "raidcraft","craftqueue" -> new Section("players","craft");
            default -> new Section("service","commands");
        };
    }

    static String category(String key) { return UiText.text("admin.category."+key); }
    static String group(String key) { return UiText.text("admin.group."+key); }

    static String describe(List<String> literal,Section section) {
        String root=literal.getFirst();
        String action=literal.size()>1?literal.getLast():"open";
        String branch=literal.size()>1?literal.get(1):"";
        if(root.equals("raidfrontier")) return UiText.text("admin.desc.alias");
        if(root.equals("raidstormfall") && branch.equals("module")){
            String operation=literal.size()>2?literal.get(2):"help";
            return UiText.text("admin.desc.module_"+operation);
        }
        String exact=UiText.text("admin.desc."+root+"_"+String.join("_",literal.subList(1,literal.size())));
        if(!exact.startsWith("raidfrontier.ui.")) return exact;
        String direct=UiText.text("admin.desc.action_"+action,group(section.group()));
        if(!direct.startsWith("raidfrontier.ui.")) return direct;
        if(literal.size()==1) return UiText.text("admin.desc.feature",group(section.group()));
        String parent=literal.size()>2?literal.get(literal.size()-2):action;
        return UiText.text("admin.desc.setting",group(section.group()),parent.equals(action)?action:parent+" "+action);
    }

    private AdminCommandCatalog() {}
}
