package dev.dingus.shop;
import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.registries.*;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.*;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.enchantment.*;

/** Validated JSON catalogue. Templates are never exposed without a defensive copy. */
public final class Catalogue {
    public record Offer(String id,String category,int quantity,long buyXp,ItemStack template) {
        public Offer {template=template.copyWithCount(1);}
        @Override public ItemStack template(){return template.copy();}
        public ItemStack stack(){return template.copyWithCount(quantity);}
        public long resale(int count){return XpMath.sale(buyXp,quantity,count);}
    }
    private static final Gson JSON=new GsonBuilder().setPrettyPrinting().create();
    private final List<Offer> offers;
    private final Map<String,Offer> byId;
    private final Map<Item,List<Offer>> byItem;
    private Catalogue(List<Offer> entries) {
        offers=List.copyOf(entries);byId=new LinkedHashMap<>();byItem=new HashMap<>();
        for(Offer o:offers){if(byId.put(o.id,o)!=null)throw new IllegalArgumentException("Duplicate offer "+o.id);byItem.computeIfAbsent(o.template.getItem(),k->new ArrayList<>()).add(o);}
    }
    public List<Offer> offers(){return offers;}
    public Offer find(String id){return byId.get(id);}
    public List<String> categories(){return offers.stream().map(Offer::category).distinct().sorted().toList();}
    public Offer match(ItemStack stack) {
        if(stack.isEmpty() || stack.isDamaged())return null;
        for(Offer o:byItem.getOrDefault(stack.getItem(),List.of()))if(ItemStack.isSameItemSameComponents(stack,o.template))return o;
        return null;
    }
    public static Catalogue load(MinecraftServer server,Path file)throws IOException {
        try{return loadValidated(server,file);}catch(ArithmeticException invalidInteger){throw new IllegalArgumentException("Catalogue values must be exact supported integers",invalidInteger);}
    }
    private static Catalogue loadValidated(MinecraftServer server,Path file)throws IOException {
        if(!Files.exists(file)){
            Files.createDirectories(file.getParent());
            Files.writeString(file,JSON.toJson(defaults(server))+"\n",StandardOpenOption.CREATE_NEW);
        }
        if(Files.size(file)>4_000_000)throw new IllegalArgumentException("Catalogue exceeds 4 MB");
        JsonObject data=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if(data.get("schemaVersion").getAsBigDecimal().intValueExact()!=1)throw new IllegalArgumentException("Expected schemaVersion 1");
        int resale=data.get("resalePercent").getAsBigDecimal().intValueExact();
        int version=data.has("economyVersion")?data.get("economyVersion").getAsBigDecimal().intValueExact():1;
        boolean migrate=version==1;
        if((migrate&&resale!=75&&resale!=50)||(!migrate&&(version!=RebalancePolicy.ECONOMY_VERSION||resale!=50)))throw new IllegalArgumentException("Unsupported economyVersion/resalePercent");
        Catalogue valid=parse(server,data);
        if(!migrate)return valid;
        // Validate the complete original before making either a backup or a replacement.
        JsonObject updated=data.deepCopy();RebalancePolicy.apply(updated.getAsJsonArray("entries"));
        DefaultPriceBalance.balance(server,updated.getAsJsonArray("entries"));
        updated.addProperty("economyVersion",RebalancePolicy.ECONOMY_VERSION);updated.addProperty("resalePercent",50);
        valid=parse(server,updated);
        Path backup=file.resolveSibling(file.getFileName()+".economy-v1.bak");
        if(!Files.exists(backup))Files.copy(file,backup);
        Path temp=Files.createTempFile(file.toAbsolutePath().getParent(),"dingus-economy-",".tmp");
        try{Files.writeString(temp,JSON.toJson(updated)+"\n");Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}finally{Files.deleteIfExists(temp);}
        return valid;
    }
    private static Catalogue parse(MinecraftServer server,JsonObject data){
        JsonArray entries=data.getAsJsonArray("entries");
        if(entries.size()>5000)throw new IllegalArgumentException("Too many offers");
        List<Offer> offers=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(JsonElement element:entries){
            JsonObject entry=element.getAsJsonObject();
            String id=entry.get("id").getAsString();
            if(id.isBlank()||id.length()>128||!seen.add(id))throw new IllegalArgumentException("Invalid/duplicate offer id: "+id);
            int quantity=entry.get("quantity").getAsBigDecimal().intValueExact();long price=entry.get("buyXp").getAsBigDecimal().longValueExact();
            if(quantity<1||quantity>64||price<1||price>XpMath.MAX_POINTS)throw new IllegalArgumentException("Invalid quantity/price: "+id);
            if(entry.has("enabled")&&!entry.get("enabled").getAsBoolean())continue;
            if(RebalancePolicy.bannedEnchants(entry))continue;
            String category=entry.get("category").getAsString();
            if(category.isBlank()||category.length()>32)throw new IllegalArgumentException("Invalid category: "+id);
            Item item=BuiltInRegistries.ITEM.getOptional(Identifier.parse(entry.get("item").getAsString())).orElseThrow(()->new IllegalArgumentException("Unknown item: "+id));
            if(item==Items.AIR)throw new IllegalArgumentException("Air cannot be a product");
            ItemStack stack=new ItemStack(item);
            if(entry.has("enchants")){
                var registry=server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
                for(var enchant:entry.getAsJsonObject("enchants").entrySet()){
                    var holder=registry.get(Identifier.parse(enchant.getKey())).orElseThrow(()->new IllegalArgumentException("Unknown enchantment: "+enchant.getKey()));
                    int level=enchant.getValue().getAsBigDecimal().intValueExact();
                    if(level<1||level>holder.value().getMaxLevel())throw new IllegalArgumentException("Invalid enchantment level: "+id);
                    if(item!=Items.ENCHANTED_BOOK&&!holder.value().canEnchant(stack))throw new IllegalArgumentException("Enchantment incompatible with "+id);
                    stack.enchant(holder,level);
                }
            }
            if(entry.has("potion")){
                if(item!=Items.POTION&&item!=Items.SPLASH_POTION&&item!=Items.LINGERING_POTION&&item!=Items.TIPPED_ARROW)throw new IllegalArgumentException("Potion component on non-potion "+id);
                var potion=BuiltInRegistries.POTION.get(Identifier.parse(entry.get("potion").getAsString())).orElseThrow(()->new IllegalArgumentException("Unknown potion: "+id));
                stack.set(net.minecraft.core.component.DataComponents.POTION_CONTENTS,new PotionContents(potion));
            }
            if(quantity<1||quantity>stack.getMaxStackSize()||price<1||price>XpMath.MAX_POINTS)throw new IllegalArgumentException("Invalid quantity/price: "+id);
            for(Offer existing:offers)if(ItemStack.isSameItemSameComponents(stack,existing.template))throw new IllegalArgumentException("Duplicate item variant: "+id);
            offers.add(new Offer(id,category,quantity,price,stack));
        }
        if(offers.isEmpty())throw new IllegalArgumentException("Catalogue has no enabled products");
        offers.sort(Comparator.comparing(Offer::category).thenComparing(o->o.template.getHoverName().getString()).thenComparing(Offer::id));
        return new Catalogue(offers);
    }
    private static JsonObject entry(String id,String item,String category,int quantity,long price){
        JsonObject e=new JsonObject();e.addProperty("id",id);e.addProperty("item",item);e.addProperty("category",category);e.addProperty("quantity",quantity);e.addProperty("buyXp",price);e.addProperty("enabled",true);return e;
    }
    private static final Set<String> EXCLUDED=Set.of("air","dragon_egg","bedrock","barrier","light","structure_void","structure_block","jigsaw","command_block","chain_command_block","repeating_command_block","debug_stick","knowledge_book","spawner","trial_spawner","vault","end_portal_frame","budding_amethyst","reinforced_deepslate","petrified_oak_slab","test_block","test_instance_block","suspicious_sand","suspicious_gravel","enchanted_book","potion","splash_potion","lingering_potion","tipped_arrow");
    private static JsonObject defaults(MinecraftServer server) {
        JsonObject data=new JsonObject();data.addProperty("schemaVersion",1);data.addProperty("currency","xp_points");data.addProperty("resalePercent",50);data.addProperty("economyVersion",RebalancePolicy.ECONOMY_VERSION);
        JsonArray entries=new JsonArray();
        for(Item item:BuiltInRegistries.ITEM){
            Identifier id=BuiltInRegistries.ITEM.getKey(item);String n=id.getPath();
            if(!id.getNamespace().equals("minecraft")||EXCLUDED.contains(n)||n.endsWith("_spawn_egg")||n.startsWith("infested_")||n.endsWith("_wall_head")||n.endsWith("_wall_skull"))continue;
            ItemStack stack=new ItemStack(item);int quantity=Math.min(64,stack.getMaxStackSize());
            String category=category(n,item,stack);if(category.equals("Valuables"))quantity=1;long price=price(n,category,quantity);
            entries.add(entry(id.toString(),id.toString(),category,quantity,price));
        }
        var enchantments=server.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for(var en:enchantments.entrySet()){
            String id=en.getKey().identifier().toString();String name=en.getKey().identifier().getPath();
            if(!RebalancePolicy.allowedEnchantment(id)&&!name.endsWith("curse"))continue;
            for(int level=1;level<=en.getValue().getMaxLevel();level++){
                JsonObject e=entry("book:"+name+":"+level,"minecraft:enchanted_book","Enchanted Books",1,bookPrice(name,level));
                JsonObject ench=new JsonObject();ench.addProperty(id,level);e.add("enchants",ench);entries.add(e);
            }
        }
        for(var pot:BuiltInRegistries.POTION.entrySet()){
            String name=pot.getKey().identifier().getPath();
            if(!pot.getKey().identifier().getNamespace().equals("minecraft")||name.equals("empty"))continue;
            for(String item:List.of("potion","splash_potion","lingering_potion")){
                long cost=name.equals("water")||name.equals("mundane")||name.equals("thick")?12:120;
                if(name.startsWith("long_"))cost=180;if(name.startsWith("strong_"))cost=220;
                if(name.contains("turtle_master")||name.contains("wind_charged")||name.contains("weaving")||name.contains("oozing"))cost+=140;
                if(item.equals("splash_potion"))cost+=40;if(item.equals("lingering_potion"))cost+=120;
                JsonObject e=entry(item+":"+name,"minecraft:"+item,"Potions",1,cost);e.addProperty("potion",pot.getKey().identifier().toString());entries.add(e);
            }
        }
        for(String item:List.of("diamond_helmet","diamond_chestplate","diamond_leggings","diamond_boots","netherite_helmet","netherite_chestplate","netherite_leggings","netherite_boots","diamond_sword","netherite_sword","diamond_pickaxe","netherite_pickaxe","diamond_axe","netherite_axe","bow","crossbow","trident","mace","elytra")){
            String c=category(item,BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item)),new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(item))));
            long base=price(item,c,1);JsonObject ench=new JsonObject();ench.addProperty("minecraft:unbreaking",3);ench.addProperty("minecraft:mending",1);
            if(item.endsWith("helmet")||item.endsWith("chestplate")||item.endsWith("leggings")||item.endsWith("boots"))ench.addProperty("minecraft:protection",4);
            else if(item.endsWith("_sword")||item.endsWith("_axe"))ench.addProperty("minecraft:sharpness",5);
            else if(item.endsWith("pickaxe"))ench.addProperty("minecraft:efficiency",5);
            else if(item.equals("bow"))ench.addProperty("minecraft:power",5);
            else if(item.equals("crossbow"))ench.addProperty("minecraft:quick_charge",3);
            else if(item.equals("trident"))ench.addProperty("minecraft:loyalty",3);
            else if(item.equals("mace"))ench.addProperty("minecraft:density",5);
            long extra=0;for(var e:ench.entrySet())extra+=bookPrice(e.getKey().substring(10),e.getValue().getAsInt());
            JsonObject e=entry("gear:"+item,"minecraft:"+item,"Enchanted Gear",1,base+extra*3/4);e.add("enchants",ench);entries.add(e);
        }
        DefaultPriceBalance.legacyBaseline(server,entries);RebalancePolicy.apply(entries);DefaultPriceBalance.balance(server,entries);data.add("entries",entries);return data;
    }
    private static long bookPrice(String name,int level){
        if(name.equals("mending"))return 2045;
        if(name.equals("soul_speed")||name.equals("swift_sneak")||name.equals("wind_burst"))return XpMath.levelPoints(15+level*5);
        if(name.endsWith("curse"))return 120;
        return XpMath.levelPoints(5+level*4);
    }
    private static String category(String n,Item item,ItemStack stack){
        if(n.equals("totem_of_undying")||n.equals("heavy_core")||n.equals("elytra")||n.equals("nether_star")||n.equals("beacon")||n.contains("trial_key")||n.equals("enchanted_golden_apple"))return "Valuables";
        if(n.endsWith("helmet")||n.endsWith("chestplate")||n.endsWith("leggings")||n.endsWith("boots")||n.contains("horse_armor"))return "Armour";
        if(n.endsWith("sword")||n.equals("bow")||n.equals("crossbow")||n.equals("trident")||n.equals("mace")||n.contains("arrow")||n.equals("shield"))return "Weapons";
        if(stack.isDamageableItem())return "Tools";
        if(stack.has(net.minecraft.core.component.DataComponents.FOOD))return "Food";
        if(n.contains("seed")||n.equals("wheat")||n.equals("sugar_cane")||n.equals("cactus")||n.equals("bamboo")||n.equals("kelp")||n.equals("bone_meal")||n.endsWith("sapling")||n.endsWith("_egg"))return "Farming";
        if(n.contains("diamond")||n.contains("emerald")||n.contains("ingot")||n.contains("nugget")||n.contains("raw_")||n.contains("ore")||n.contains("scrap")||Set.of("coal","charcoal","quartz","lapis_lazuli","redstone","amethyst_shard","flint","leather","string","gunpowder","blaze_rod","blaze_powder","ender_pearl","slime_ball","magma_cream","ghast_tear","prismarine_shard","prismarine_crystals","feather").contains(n))return "Resources";
        if(item instanceof BlockItem)return "Building";
        return "Utility";
    }
    private static long price(String n,String c,int q){
        if(n.equals("totem_of_undying"))return 550;if(n.equals("heavy_core"))return 1395;if(n.equals("netherite_chestplate"))return 12895;
        if(n.equals("wheat"))return 22;
        Map<String,Long> special=Map.ofEntries(Map.entry("elytra",5500L),Map.entry("nether_star",5000L),Map.entry("beacon",5400L),Map.entry("enchanted_golden_apple",2400L),Map.entry("golden_apple",120L),Map.entry("mace",2100L),Map.entry("trident",1000L),Map.entry("experience_bottle",60L),Map.entry("dragon_breath",100L),Map.entry("end_crystal",900L),Map.entry("netherite_upgrade_smithing_template",4096L),Map.entry("netherite_ingot",8500L),Map.entry("netherite_scrap",2500L),Map.entry("diamond",100L),Map.entry("diamond_block",900L),Map.entry("emerald",70L),Map.entry("emerald_block",630L),Map.entry("iron_ingot",8L),Map.entry("iron_block",72L),Map.entry("gold_ingot",18L),Map.entry("gold_block",162L),Map.entry("copper_ingot",3L),Map.entry("copper_block",27L),Map.entry("iron_nugget",1L),Map.entry("gold_nugget",2L),Map.entry("ominous_trial_key",400L),Map.entry("trial_key",180L));
        if(special.containsKey(n))return special.get(n)*q;
        if(n.equals("netherite_block"))return 76500L*q;
        if(n.equals("cactus"))return 4L*q;
        if(n.endsWith("_ore")){
            String ore=n.replace("deepslate_","");
            if(ore.equals("diamond_ore"))return 400L*q;if(ore.equals("emerald_ore"))return 400L*q;
            if(ore.equals("lapis_ore"))return 160L*q;if(ore.equals("redstone_ore"))return 40L*q;
            if(ore.equals("copper_ore"))return 80L*q;if(ore.equals("nether_gold_ore"))return 64L*q;
            return 20L*q;
        }
        if(n.startsWith("netherite_"))return 11000;
        if(n.startsWith("diamond_")){int units=n.endsWith("helmet")?5:n.endsWith("chestplate")?8:n.endsWith("leggings")?7:n.endsWith("boots")?4:n.endsWith("sword")?2:3;return units*100L+20;}
        if(n.startsWith("iron_")&&(c.equals("Armour")||c.equals("Weapons")||c.equals("Tools")))return 90;
        if(n.startsWith("golden_")&&(c.equals("Armour")||c.equals("Weapons")||c.equals("Tools")))return 140;
        if(c.equals("Armour")||c.equals("Tools")||c.equals("Weapons"))return q==1?80:3L*q;
        if(c.equals("Food"))return 2L*q;
        if(c.equals("Farming"))return Math.max(8,q/2);
        if(c.equals("Resources"))return 4L*q;
        if(c.equals("Valuables"))return 400L*q;
        if(n.endsWith("_log")||n.endsWith("_wood")||n.endsWith("_stem")||n.endsWith("_hyphae"))return 2L*q;
        if(n.endsWith("_planks"))return Math.max(1,q/2);
        if(n.endsWith("_slab"))return Math.max(1,q/2);
        if(n.endsWith("_stairs"))return q*3L/2;
        if(n.endsWith("_shulker_box")||n.equals("shulker_box"))return 300;
        if(n.equals("shulker_shell"))return 120L*q;
        if(n.equals("obsidian"))return 4L*q;
        if(n.equals("ancient_debris"))return 2600L*q;
        if(n.equals("stick"))return Math.max(1,q/4);
        return c.equals("Building")?q:2L*q;
    }
}
