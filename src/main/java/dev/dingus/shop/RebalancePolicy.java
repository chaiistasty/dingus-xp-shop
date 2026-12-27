package dev.dingus.shop;
import com.google.gson.*;
import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;

/** Versioned default policy. Disabled products remain editable in the owner's JSON. */
public final class RebalancePolicy {
    public static final int ECONOMY_VERSION=2;
    private static final Set<String> VANILLA_ENCHANTMENTS=Set.of("protection","fire_protection","feather_falling","blast_protection","projectile_protection","respiration","aqua_affinity","thorns","depth_strider","frost_walker","sharpness","smite","bane_of_arthropods","knockback","fire_aspect","looting","sweeping_edge","efficiency","silk_touch","unbreaking","fortune","power","punch","flame","infinity","luck_of_the_sea","lure","loyalty","impaling","riptide","channeling","multishot","quick_charge","piercing","mending","soul_speed","swift_sneak","density","breach","wind_burst","lunge");
    private RebalancePolicy(){}
    public static boolean allowedEnchantment(String id){return id.startsWith("minecraft:")&&VANILLA_ENCHANTMENTS.contains(id.substring(10));}
    public static long bookPrice(String name,int level){
        if(level<1||level>5)throw new IllegalArgumentException("Unsupported enchantment price level");
        if(name.equals("mending"))return 12895;
        if(name.equals("fortune"))return new long[]{4020,8670,20920}[level-1];
        return new long[]{910,2920,6830,20920,30970}[level-1];
    }
    static String reason(JsonObject entry){
        String item=entry.get("item").getAsString(),n=item.startsWith("minecraft:")?item.substring(10):item;
        if(entry.has("enchants"))for(String enchant:entry.getAsJsonObject("enchants").keySet()){
            if(!allowedEnchantment(enchant))return "Curse or non-allowlisted enchantment; unavailable from NPCs";
            if(Set.of("minecraft:soul_speed","minecraft:swift_sneak","minecraft:wind_burst").contains(enchant))return "Treasure enchantment: obtain through exploration";
        }
        if(n.equals("elytra")||n.contains("shulker")||n.startsWith("chorus_")||n.startsWith("purpur_")||n.startsWith("end_stone")||Set.of("dragon_breath","lingering_potion","ender_eye","end_crystal","end_rod").contains(n))return "End progression: obtain through exploration";
        if(n.endsWith("smithing_template"))return "Smithing template: obtain through exploration";
        if(n.equals("mace")||n.equals("heavy_core")||n.contains("trial_key")||n.startsWith("music_disc_")||Set.of("nether_star","beacon","heart_of_the_sea","conduit","disc_fragment_5","echo_shard","ominous_bottle","sniffer_egg","sponge","wet_sponge","dragon_head","piglin_head","wither_skeleton_skull").contains(n)||n.endsWith("_pottery_sherd"))return "Rare exploration or structure reward";
        return null;
    }
    /** Permanent ban checks components, not offer IDs; owner can restore other disabled entries. */
    static boolean bannedEnchants(JsonObject entry){
        if(entry.has("enchants"))for(String id:entry.getAsJsonObject("enchants").keySet())if(!allowedEnchantment(id))return true;
        return false;
    }
    static void apply(JsonArray entries){
        for(JsonElement element:entries){
            JsonObject e=element.getAsJsonObject();String reason=reason(e);
            if(reason!=null){e.addProperty("enabled",false);e.addProperty("disabledReason",reason);}
            long old=e.get("buyXp").getAsBigDecimal().longValueExact();int q=e.get("quantity").getAsBigDecimal().intValueExact();
            String item=e.get("item").getAsString(),n=item.startsWith("minecraft:")?item.substring(10):item;long floor=old;
            Item actual=BuiltInRegistries.ITEM.getOptional(Identifier.parse(item)).orElse(Items.AIR);ItemStack stack=new ItemStack(actual);
            if(actual==Items.ENCHANTED_BOOK&&e.has("enchants")){floor=0;for(var enchant:e.getAsJsonObject("enchants").entrySet()){String name=Identifier.parse(enchant.getKey()).getPath();if(allowedEnchantment(enchant.getKey()))floor+=bookPrice(name,enchant.getValue().getAsBigDecimal().intValueExact());}floor=Math.max(old,floor);}
            else if(stack.has(DataComponents.FOOD)||n.equals("cake"))floor=Math.max(old*8,16L*q);
            else if(stack.isDamageableItem()||e.get("category").getAsString().equals("Armour")||e.get("category").getAsString().equals("Weapons"))floor=old*5;
            if(Set.of("tnt","wind_charge","fire_charge","lava_bucket").contains(n))floor=Math.max(floor,old*5);
            if(e.has("potion")&&!Set.of("minecraft:water","minecraft:mundane","minecraft:thick").contains(e.get("potion").getAsString())){
                String potion=Identifier.parse(e.get("potion").getAsString()).getPath();
                long tier=potion.startsWith("strong_")?480:potion.startsWith("long_")?360:240;
                if(n.equals("splash_potion"))tier+=120;
                floor=Math.max(old*8,tier*q);
            }
            long perItem=switch(n){case "totem_of_undying"->10670;case "netherite_chestplate"->47520;case "golden_apple"->4020;case "enchanted_golden_apple"->30970;case "golden_carrot","ender_pearl"->160;case "firework_rocket"->35;case "cobweb"->120;case "experience_bottle"->320;default->0;};
            floor=Math.max(floor,perItem*q);
            if(floor<1||floor>XpMath.MAX_POINTS)throw new IllegalArgumentException("Policy price outside supported range: "+e.get("id"));
            e.addProperty("buyXp",floor);
        }
        Map<String,JsonObject> baseItems=new HashMap<>();
        for(JsonElement element:entries){JsonObject e=element.getAsJsonObject();if(e.get("id").getAsString().equals(e.get("item").getAsString()))baseItems.put(e.get("item").getAsString(),e);}
        for(JsonElement element:entries){
            JsonObject e=element.getAsJsonObject();if(!e.has("enchants")||e.get("item").getAsString().equals("minecraft:enchanted_book"))continue;
            JsonObject base=baseItems.get(e.get("item").getAsString());if(base==null)continue;
            long price=(base.get("buyXp").getAsLong()+base.get("quantity").getAsInt()-1)/base.get("quantity").getAsInt();
            for(var enchant:e.getAsJsonObject("enchants").entrySet())if(allowedEnchantment(enchant.getKey()))price+=bookPrice(Identifier.parse(enchant.getKey()).getPath(),enchant.getValue().getAsBigDecimal().intValueExact());
            price=Math.max(e.get("buyXp").getAsLong(),price*e.get("quantity").getAsInt());
            if(price>XpMath.MAX_POINTS)throw new IllegalArgumentException("Enchanted gear price exceeds XP limit: "+e.get("id"));
            e.addProperty("buyXp",price);
        }
    }
}
