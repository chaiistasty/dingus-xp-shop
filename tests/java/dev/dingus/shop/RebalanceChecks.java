package dev.dingus.shop;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.*;

/** Policy assertions also run before Minecraft starts; integration checks use real registries. */
public final class RebalanceChecks {
    private static int assertions;
    private static void check(boolean ok,String message){assertions++;if(!ok)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        Class<?> policy=Class.forName("dev.dingus.shop.RebalancePolicy");
        var book=policy.getMethod("bookPrice",String.class,int.class);
        check((long)book.invoke(null,"mending",1)>=12895,"Mending floor");
        for(int level=1;level<=5;level++)check((long)book.invoke(null,"efficiency",level)>=new long[]{910,2920,6830,20920,30970}[level-1],"Book level floor "+level);
        check((long)book.invoke(null,"fortune",1)>=4020,"Fortune I floor");
        check((long)book.invoke(null,"fortune",2)>=8670,"Fortune II floor");
        check((long)book.invoke(null,"fortune",3)>=20920,"Fortune III floor");
        var allowed=policy.getMethod("allowedEnchantment",String.class);
        check(!(boolean)allowed.invoke(null,"minecraft:binding_curse"),"Binding curse banned");
        check(!(boolean)allowed.invoke(null,"minecraft:xp_boost"),"Future XP boost not generated");
        check(!(boolean)allowed.invoke(null,"othermod:efficiency"),"Explicit vanilla namespace");
        check((boolean)allowed.invoke(null,"minecraft:mending"),"Mending allowed");
        System.out.println("REBALANCE_POLICY_PASS "+assertions+" assertions");
    }
    public static final class Boot implements net.fabricmc.api.ModInitializer {
        public void onInitialize(){net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(server->{try{run(server,DingusShop.instance().catalogue());System.out.println("REBALANCE_SERVER_PASS");}catch(Throwable failure){failure.printStackTrace();System.out.println("REBALANCE_SERVER_FAIL "+failure);}finally{server.halt(false);}});}
    }
    public static void run(MinecraftServer server,Catalogue catalogue)throws Exception {
        main(new String[0]);
        for(String id:List.of("nether_star","beacon","heart_of_the_sea","conduit","elytra","heavy_core","mace","shulker_box","shulker_shell","end_stone","end_rod","chorus_fruit","purpur_block","dragon_breath","ender_eye","end_crystal","trial_key","ominous_trial_key","netherite_upgrade_smithing_template","music_disc_13"))check(catalogue.find("minecraft:"+id)==null,"Disabled offer "+id);
        check(catalogue.find("book:binding_curse:1")==null&&catalogue.find("book:vanishing_curse:1")==null,"Curse books disabled");
        check(catalogue.find("lingering_potion:healing")==null,"Lingering potion disabled");
        check(catalogue.find("minecraft:ender_chest")!=null,"Pre-End craftable ender chest kept");
        check(catalogue.match(new ItemStack(Items.ELYTRA))==null&&catalogue.match(new ItemStack(Items.HEAVY_CORE))==null,"Disabled variants cannot be sold by exact-component match");
        for(var floor:Map.of("totem_of_undying",10670L,"netherite_chestplate",47520L,"golden_apple",4020L,"enchanted_golden_apple",30970L,"golden_carrot",160L,"ender_pearl",160L,"firework_rocket",35L,"cobweb",120L).entrySet()){
            var offer=catalogue.find("minecraft:"+floor.getKey());check(offer!=null&&offer.buyXp()>=floor.getValue()*offer.quantity(),"Per-item floor "+floor.getKey());
            check(offer.resale(offer.quantity())==offer.buyXp()/2,"Half resale "+floor.getKey());
        }
        check(catalogue.find("gear:netherite_chestplate").buyXp()>=catalogue.find("minecraft:netherite_chestplate").buyXp()+12895+6830+20920,"Enchanted chestplate includes expensive new books");
        check(catalogue.find("gear:diamond_sword").buyXp()>=catalogue.find("minecraft:diamond_sword").buyXp()+12895+6830+30970,"Enchanted sword includes expensive new books");
        for(String[] ore:new String[][]{{"coal_ore","coal","4"},{"diamond_ore","diamond","4"},{"emerald_ore","emerald","4"},{"iron_ore","raw_iron","4"},{"gold_ore","raw_gold","4"},{"copper_ore","raw_copper","20"},{"lapis_ore","lapis_lazuli","36"},{"redstone_ore","redstone","8"},{"nether_quartz_ore","quartz","4"},{"nether_gold_ore","gold_nugget","24"}}){
            var drop=catalogue.find("minecraft:"+ore[1]);double value=(double)drop.buyXp()/drop.quantity()*Integer.parseInt(ore[2]);
            for(String variant:ore[0].startsWith("nether_")?List.of(ore[0]):List.of(ore[0],"deepslate_"+ore[0])){var source=catalogue.find("minecraft:"+variant);check((double)source.buyXp()/source.quantity()>=value,"Maximum FortuneIII conversion retains full value: "+variant);}
        }
        check(catalogue.find("potion:healing").buyXp()>=240&&catalogue.find("potion:strong_healing").buyXp()>=480,"Healing potion tiers have expensive floors");
        check(catalogue.find("potion:long_strength").buyXp()>=360&&catalogue.find("potion:strong_strength").buyXp()>=480&&catalogue.find("splash_potion:strong_strength").buyXp()>=600,"Strength durations and splash premium preserved");
        check(catalogue.find("potion:strong_healing").buyXp()>catalogue.find("potion:healing").buyXp(),"Stronger healing costs more than regular");
        check(catalogue.find("splash_potion:strong_strength").buyXp()>catalogue.find("potion:strong_strength").buyXp(),"Splash strength costs more than drinkable");
        var planks=catalogue.find("minecraft:oak_planks");var bottles=catalogue.find("minecraft:glass_bottle");
        check(planks.buyXp()<=32L*planks.quantity(),"Crafting balance keeps basic planks within practical guard");
        check(bottles.buyXp()<=4L*bottles.quantity(),"Brewing balance preserves cheap bottles");
        for(var floor:Map.of("wooden_shovel",5L,"wooden_sword",5L,"stone_shovel",5L,"stone_sword",10L,"iron_shovel",20L,"iron_sword",40L,"diamond_sword",1000L).entrySet())check(catalogue.find("minecraft:"+floor.getKey()).buyXp()>=floor.getValue(),"Five times shipped gear floor "+floor.getKey());
        Path folder=Files.createTempDirectory(Path.of("config"),"rebalance-fixture-");Path file=folder.resolve("catalogue.json");
        JsonObject fresh=JsonParser.parseString(Files.readString(Path.of("config/dingus-xp-shop.json"))).getAsJsonObject();
        JsonObject legacy=fresh.deepCopy();legacy.remove("economyVersion");legacy.addProperty("resalePercent",75);
        for(JsonElement e:legacy.getAsJsonArray("entries")){JsonObject o=e.getAsJsonObject();if(o.get("id").getAsString().equals("minecraft:totem_of_undying"))o.addProperty("buyXp",550);if(o.get("id").getAsString().equals("minecraft:stone"))o.addProperty("enabled",false);}
        String original=legacy.toString();Files.writeString(file,original);Catalogue migrated=Catalogue.load(server,file);
        check(migrated.find("minecraft:totem_of_undying").buyXp()>=10670,"Legacy migration applies floor");
        check(migrated.find("minecraft:stone")==null,"Owner disabled entry preserved");
        check(Files.readString(file.resolveSibling("catalogue.json.economy-v1.bak")).equals(original),"Exact legacy backup before rewrite");
        String once=Files.readString(file);Catalogue.load(server,file);check(Files.readString(file).equals(once),"Migration idempotent");
        JsonObject wrongVersion=fresh.deepCopy();wrongVersion.addProperty("economyVersion",new java.math.BigDecimal("2.5"));Path wrong=folder.resolve("version.json");Files.writeString(wrong,wrongVersion.toString());try{Catalogue.load(server,wrong);throw new AssertionError("Fractional economy version accepted");}catch(IllegalArgumentException expected){assertions++;}
        wrongVersion=fresh.deepCopy();wrongVersion.addProperty("resalePercent",75);Files.writeString(wrong,wrongVersion.toString());try{Catalogue.load(server,wrong);throw new AssertionError("Current 75% resale accepted");}catch(IllegalArgumentException expected){assertions++;}
        JsonObject invalid=legacy.deepCopy();invalid.getAsJsonArray("entries").get(0).getAsJsonObject().addProperty("buyXp",new java.math.BigDecimal("1.5"));
        Path bad=folder.resolve("bad.json");Files.writeString(bad,invalid.toString());try{Catalogue.load(server,bad);throw new AssertionError("Fractional legacy price accepted");}catch(IllegalArgumentException expected){assertions++;}
        check(Files.readString(bad).equals(invalid.toString())&&!Files.exists(bad.resolveSibling("bad.json.economy-v1.bak")),"Invalid legacy untouched");
        JsonObject aliases=fresh.deepCopy();JsonObject alias=new JsonObject();alias.addProperty("id","alias:curse");alias.addProperty("item","minecraft:enchanted_book");alias.addProperty("category","Books");alias.addProperty("quantity",1);alias.addProperty("buyXp",100);JsonObject ench=new JsonObject();ench.addProperty("minecraft:binding_curse",1);alias.add("enchants",ench);aliases.getAsJsonArray("entries").add(alias);Path aliasFile=folder.resolve("aliases.json");Files.writeString(aliasFile,aliases.toString());Catalogue safe=Catalogue.load(server,aliasFile);check(safe.find("alias:curse")==null,"Curse alias cannot bypass policy");
        JsonObject restored=fresh.deepCopy();for(JsonElement e:restored.getAsJsonArray("entries")){JsonObject o=e.getAsJsonObject();if(o.get("id").getAsString().equals("minecraft:elytra"))o.addProperty("enabled",true);}Path restoredFile=folder.resolve("restored.json");Files.writeString(restoredFile,restored.toString());check(Catalogue.load(server,restoredFile).find("minecraft:elytra")!=null,"Owner can restore disabled End item");
        System.out.println("REBALANCE_CHECKS_COMPLETE "+assertions+" assertions");
    }
}
