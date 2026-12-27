package dev.dingus.shop;
import com.google.gson.*;
import java.io.*;
import java.util.*;
import net.minecraft.core.registries.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.*;
import net.minecraft.core.component.DataComponents;

/** Raises minimum ingredient prices until crafted outputs cost no more than their inputs; never lowers floors. */
final class DefaultPriceBalance {
    private static final Set<String> HANDLES_AND_CONTAINERS=Set.of("minecraft:stick","minecraft:glass_bottle","minecraft:bucket","minecraft:bowl");
    private record Recipe(String result,int count,List<JsonElement> ingredients){}
    private record Brew(String input,String output,JsonElement reagent){}
    private DefaultPriceBalance(){}
    static void balance(MinecraftServer server,JsonArray entries){balance(server,entries,false);}
    static void legacyBaseline(MinecraftServer server,JsonArray entries){balance(server,entries,true);}
    private static void balance(MinecraftServer server,JsonArray entries,boolean legacy){
        Map<String,JsonObject> items=new LinkedHashMap<>(),potions=new LinkedHashMap<>();
        for(JsonElement e:entries){JsonObject o=e.getAsJsonObject();if(o.has("enabled")&&!o.get("enabled").getAsBoolean())continue;if(o.get("id").getAsString().equals(o.get("item").getAsString()))items.put(o.get("item").getAsString(),o);if(o.has("potion"))potions.put(o.get("item").getAsString()+"|"+o.get("potion").getAsString(),o);}
        // Storage blocks and guaranteed block drops cannot start below their unpacked value.
        for(String[] pair:new String[][]{{"coal_block","coal"},{"lapis_block","lapis_lazuli"},{"redstone_block","redstone"},{"raw_iron_block","raw_iron"},{"raw_gold_block","raw_gold"},{"raw_copper_block","raw_copper"},{"hay_block","wheat"},{"slime_block","slime_ball"},{"dried_kelp_block","dried_kelp"}})minimum(items,pair[0],9*unit(items,pair[1]));
        minimum(items,"bookshelf",6*unit(items,"oak_planks")+3*unit(items,"book"));
        for(String[] pair:new String[][]{{"clay","clay_ball"},{"glowstone","glowstone_dust"},{"snow_block","snowball"},{"decorated_pot","brick"}})minimum(items,pair[0],4*unit(items,pair[1]));
        minimum(items,"melon",9*unit(items,"melon_slice"));minimum(items,"honeycomb_block",4*unit(items,"honeycomb"));
        minimum(items,"cobweb",unit(items,"string"));minimum(items,"amethyst_cluster",16*unit(items,"amethyst_shard"));
        minimum(items,"sea_lantern",5*unit(items,"prismarine_crystals")+4*unit(items,"prismarine_shard"));
        List<Recipe> recipes=new ArrayList<>();List<Brew> brews=new ArrayList<>();
        for(var resource:server.getResourceManager().listResources("recipe",id->id.getPath().endsWith(".json")).values()){
            try(Reader reader=resource.openAsReader()){
                JsonObject o=JsonParser.parseReader(reader).getAsJsonObject();
                if(o.get("type").getAsString().equals("minecraft:brewing")){
                    JsonObject input=o.getAsJsonObject("input"),output=o.getAsJsonObject("output");
                    if(input.has("item")&&input.has("potion_contents")&&output.has("components")&&output.getAsJsonObject("components").has("minecraft:potion_contents")){
                        JsonElement source=input.getAsJsonObject("potion_contents").get("potions");
                        JsonObject dest=output.getAsJsonObject("components").getAsJsonObject("minecraft:potion_contents");
                        if(source!=null&&source.isJsonPrimitive()&&dest.has("potion")){
                            String from=input.get("item").getAsString()+"|"+source.getAsString(),to=output.get("id").getAsString()+"|"+dest.get("potion").getAsString();
                            if(potions.containsKey(from)&&potions.containsKey(to))brews.add(new Brew(from,to,o.get("reagent")));
                        }
                    }
                    continue;
                }
                if(!o.has("result")||!o.get("result").isJsonObject())continue;
                JsonObject result=o.getAsJsonObject("result");if(!result.has("id")||result.has("components"))continue;
                String id=result.get("id").getAsString();if(!items.containsKey(id)||(legacy&&Set.of("minecraft:totem_of_undying","minecraft:heavy_core","minecraft:netherite_chestplate").contains(id)))continue;
                int count=result.has("count")?result.get("count").getAsInt():1;if(count<1)continue;
                List<JsonElement> inputs=new ArrayList<>();String type=o.get("type").getAsString();
                if(type.equals("minecraft:crafting_shaped")){
                    JsonObject keys=o.getAsJsonObject("key");for(JsonElement row:o.getAsJsonArray("pattern"))for(char key:row.getAsString().toCharArray())if(key!=' ')inputs.add(keys.get(String.valueOf(key)));
                }else if(type.equals("minecraft:crafting_shapeless")){o.getAsJsonArray("ingredients").forEach(inputs::add);}
                else if(Set.of("minecraft:smelting","minecraft:blasting","minecraft:smoking","minecraft:campfire_cooking","minecraft:stonecutting").contains(type)){inputs.add(o.get("ingredient"));}
                else if(type.equals("minecraft:smithing_transform")){inputs.add(o.get("template"));inputs.add(o.get("base"));inputs.add(o.get("addition"));}
                if(!inputs.isEmpty())recipes.add(new Recipe(id,count,inputs));
            }catch(IOException|RuntimeException e){throw new IllegalArgumentException("Cannot balance default recipe prices",e);}
        }
        if(legacy){
            // Reconstruct the shipped economy's final prices before multiplying gear/food.
            // This avoids treating the old 80-XP placeholder as the actual 1-XP wooden shovel.
            for(int pass=0;pass<64;pass++){
                boolean changed=false;
                for(Recipe recipe:recipes){
                    double cost=0;for(JsonElement input:recipe.ingredients)cost+=ingredient(items,input);
                    if(!Double.isFinite(cost))continue;
                    JsonObject output=items.get(recipe.result);long fair=Math.max(1,(long)Math.floor(cost/recipe.count*output.get("quantity").getAsInt()+1e-8));
                    if(fair<output.get("buyXp").getAsLong()){output.addProperty("buyXp",fair);changed=true;}
                }
                if(!changed)break;
            }
            JsonObject water=potions.get("minecraft:potion|minecraft:water");if(water!=null)water.addProperty("buyXp",Math.max(1,Math.min(water.get("buyXp").getAsLong(),(long)Math.floor(unit(items,"glass_bottle")))));
            for(int pass=0;pass<64;pass++){
                boolean changed=false;
                for(Brew brew:brews){JsonObject input=potions.get(brew.input),output=potions.get(brew.output);double cost=input.get("buyXp").getAsDouble()/input.get("quantity").getAsInt()+ingredient(items,brew.reagent)/3;if(!Double.isFinite(cost))continue;long fair=Math.max(1,(long)Math.floor(cost*output.get("quantity").getAsInt()+1e-8));if(fair<output.get("buyXp").getAsLong()){output.addProperty("buyXp",fair);changed=true;}}
                if(!changed)break;
            }
            return;
        }
        // A recipe's inputs cover the full buy value of its outputs, so repeated
        // crafting steps and cheap tag/array substitutions cannot erase the resale margin.
        for(int pass=0;pass<256;pass++){
            boolean changed=false;
            for(Recipe recipe:recipes){
                double cost=0;for(JsonElement input:recipe.ingredients)cost+=ingredient(items,input);
                if(!Double.isFinite(cost))continue;
                double target=unit(items,recipe.result)*recipe.count;
                if(cost+1e-8<target){
                    Map<JsonElement,Long> counts=new LinkedHashMap<>();for(JsonElement input:recipe.ingredients)counts.merge(input,1L,Long::sum);
                    // Price materials before handles and reusable containers, keeping basics practical.
                    List<JsonElement> candidates=counts.keySet().stream().filter(input->!(input.isJsonPrimitive()&&HANDLES_AND_CONTAINERS.contains(input.getAsString()))).toList();
                    if(candidates.isEmpty())candidates=new ArrayList<>(counts.keySet());
                    JsonElement chosen=candidates.stream().max(Comparator.comparingDouble(input->ingredient(items,input)*counts.get(input))).orElseThrow();
                    long occurrences=counts.get(chosen);
                    changed|=raiseIngredient(items,chosen,ingredient(items,chosen)+(target-cost)/occurrences);
                }
            }
            for(String[] drop:new String[][]{{"coal_block","coal","9"},{"lapis_block","lapis_lazuli","9"},{"redstone_block","redstone","9"},{"raw_iron_block","raw_iron","9"},{"raw_gold_block","raw_gold","9"},{"raw_copper_block","raw_copper","9"},{"hay_block","wheat","9"},{"slime_block","slime_ball","9"},{"dried_kelp_block","dried_kelp","9"},{"bookshelf","book","3"},{"clay","clay_ball","4"},{"glowstone","glowstone_dust","4"},{"snow_block","snowball","4"},{"decorated_pot","brick","4"},{"melon","melon_slice","9"},{"honeycomb_block","honeycomb","4"},{"cobweb","string","1"},{"amethyst_cluster","amethyst_shard","16"},{"coal_ore","coal","4"},{"deepslate_coal_ore","coal","4"},{"diamond_ore","diamond","4"},{"deepslate_diamond_ore","diamond","4"},{"emerald_ore","emerald","4"},{"deepslate_emerald_ore","emerald","4"},{"iron_ore","raw_iron","4"},{"deepslate_iron_ore","raw_iron","4"},{"gold_ore","raw_gold","4"},{"deepslate_gold_ore","raw_gold","4"},{"copper_ore","raw_copper","20"},{"deepslate_copper_ore","raw_copper","20"},{"lapis_ore","lapis_lazuli","36"},{"deepslate_lapis_ore","lapis_lazuli","36"},{"redstone_ore","redstone","8"},{"deepslate_redstone_ore","redstone","8"},{"nether_quartz_ore","quartz","4"},{"nether_gold_ore","gold_nugget","24"}})
                changed|=raiseIngredient(items,new JsonPrimitive("minecraft:"+drop[0]),unit(items,drop[1])*Integer.parseInt(drop[2]));
            changed|=raiseIngredient(items,new JsonPrimitive("minecraft:sea_lantern"),(5*unit(items,"prismarine_crystals")+4*unit(items,"prismarine_shard")));
            // Drinking or crafting returns containers: those items keep their own NPC value.
            for(var entry:items.entrySet()){
                Item item=BuiltInRegistries.ITEM.getValue(Identifier.parse(entry.getKey()));
                var remainder=new ItemStack(item).get(DataComponents.USE_REMAINDER);
                if(remainder!=null){var stack=remainder.convertInto().create();changed|=raise(entry.getValue(),unit(items,BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())*stack.getCount());}
            }
            JsonObject bottle=items.get("minecraft:glass_bottle");
            if(bottle!=null)for(JsonObject potion:potions.values())changed|=raise(potion,unit(items,"glass_bottle"));
            // Water filling is free; the bottle covers its full potion buy value.
            JsonObject water=potions.get("minecraft:potion|minecraft:water");
            if(water!=null)changed|=raiseIngredient(items,new JsonPrimitive("minecraft:glass_bottle"),water.get("buyXp").getAsDouble()/water.get("quantity").getAsInt());
            for(Brew brew:brews){
                JsonObject input=potions.get(brew.input),output=potions.get(brew.output);
                double reagent=ingredient(items,brew.reagent),inputUnit=input.get("buyXp").getAsDouble()/input.get("quantity").getAsInt();
                double cost=inputUnit+reagent/3;
                double target=output.get("buyXp").getAsDouble()/output.get("quantity").getAsInt();
                if(Double.isFinite(cost)&&cost+1e-8<target){
                    changed|=raiseIngredient(items,brew.reagent,3*(target-inputUnit));
                }
            }
            if(!changed)return;
        }
        List<String> unfinished=new ArrayList<>();for(Recipe recipe:recipes){double cost=0;for(JsonElement input:recipe.ingredients)cost+=ingredient(items,input);double target=unit(items,recipe.result)*recipe.count;if(cost+1e-8<target&&unfinished.size()<8)unfinished.add(recipe.result+" cost="+cost+" target="+target+" inputs="+recipe.ingredients);}
        throw new IllegalArgumentException("Default price constraints did not converge: "+unfinished);
    }
    private static boolean raiseIngredient(Map<String,JsonObject> items,JsonElement e,double minimum){
        if(!Double.isFinite(minimum)||e==null||e.isJsonNull())return false;
        boolean changed=false;
        if(e.isJsonArray()){for(JsonElement option:e.getAsJsonArray())changed|=raiseIngredient(items,option,minimum);return changed;}
        if(e.isJsonObject()){
            JsonObject o=e.getAsJsonObject();if(o.has("item"))return raiseIngredient(items,o.get("item"),minimum);if(o.has("tag"))return raiseIngredient(items,new JsonPrimitive("#"+o.get("tag").getAsString()),minimum);return false;
        }
        String id=e.getAsString();
        if(!id.startsWith("#")){JsonObject entry=items.get(id);return entry!=null&&raise(entry,minimum+remainder(items,id));}
        for(var holder:BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM,Identifier.parse(id.substring(1))))) {
            JsonObject entry=items.get(BuiltInRegistries.ITEM.getKey(holder.value()).toString());if(entry!=null)changed|=raise(entry,minimum+remainder(items,BuiltInRegistries.ITEM.getKey(holder.value()).toString()));
        }
        return changed;
    }
    private static boolean raise(JsonObject entry,double perItem){
        long price=(long)Math.ceil(perItem*entry.get("quantity").getAsInt()-1e-8);
        if(price>XpMath.MAX_POINTS)throw new IllegalArgumentException("Balanced default exceeds XP limit: "+entry.get("id"));
        if(price>entry.get("buyXp").getAsLong()){entry.addProperty("buyXp",price);return true;}
        return false;
    }
    private static double ingredient(Map<String,JsonObject> items,JsonElement e){
        if(e==null||e.isJsonNull())return Double.POSITIVE_INFINITY;
        if(e.isJsonArray()){double best=Double.POSITIVE_INFINITY;for(JsonElement option:e.getAsJsonArray())best=Math.min(best,ingredient(items,option));return best;}
        if(e.isJsonObject()){
            JsonObject o=e.getAsJsonObject();if(o.has("item"))return unit(items,o.get("item").getAsString());if(o.has("tag"))return ingredient(items,new JsonPrimitive("#"+o.get("tag").getAsString()));return Double.POSITIVE_INFINITY;
        }
        String id=e.getAsString();if(!id.startsWith("#"))return unit(items,id)-remainder(items,id);
        double best=Double.POSITIVE_INFINITY;
        for(var holder:BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM,Identifier.parse(id.substring(1)))))best=Math.min(best,unit(items,BuiltInRegistries.ITEM.getKey(holder.value()).toString())-remainder(items,BuiltInRegistries.ITEM.getKey(holder.value()).toString()));
        return best;
    }
    private static double remainder(Map<String,JsonObject> items,String id){
        var item=BuiltInRegistries.ITEM.getOptional(Identifier.parse(id));if(item.isEmpty())return 0;
        var remainder=item.get().getCraftingRemainder();if(remainder==null)return 0;
        var stack=remainder.create();double price=unit(items,BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());return Double.isFinite(price)?price*stack.getCount():0;
    }
    private static double unit(Map<String,JsonObject> items,String id){
        JsonObject o=items.get(id.contains(":")?id:"minecraft:"+id);return o==null?Double.POSITIVE_INFINITY:o.get("buyXp").getAsDouble()/o.get("quantity").getAsInt();
    }
    private static void minimum(Map<String,JsonObject> items,String id,double perItem){
        JsonObject o=items.get("minecraft:"+id);if(o!=null&&Double.isFinite(perItem))o.addProperty("buyXp",Math.max(o.get("buyXp").getAsLong(),(long)Math.ceil(perItem*o.get("quantity").getAsInt())));
    }
}
