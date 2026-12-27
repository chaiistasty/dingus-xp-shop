package dev.dingus.shop;
import java.lang.reflect.*;
import java.util.*;
import java.nio.file.*;
import com.mojang.authlib.GameProfile;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.server.network.*;
import net.minecraft.world.item.*;
import net.minecraft.world.inventory.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;

/** Runs real inventories, commands, vanilla menu clicks and XP on a dedicated server. */
public final class ServerChecks implements ModInitializer {
    int assertions;
    final List<String> regressionFailures=new ArrayList<>();
    final List<ServerPlayer> players=new ArrayList<>();
    final Map<UUID,String> screenTitles=new HashMap<>();
    MinecraftServer server;
    Object mod,cat,shop;
    void check(boolean ok,String name){assertions++;if(!ok){if(Boolean.getBoolean("dingus.collect.regressions"))regressionFailures.add(name);else throw new AssertionError(name);}}
    static Object invoke(Object target,String method,Object...args)throws Exception {
        Class<?> type=target instanceof Class<?> c?c:target.getClass();
        for(Method m:type.getMethods())if(m.getName().equals(method)&&m.getParameterCount()==args.length){
            try{return m.invoke(target instanceof Class<?>?null:target,args);}
            catch(IllegalArgumentException wrongOverload){}
            catch(InvocationTargetException e){if(e.getCause() instanceof Exception ex)throw ex;throw e;}
        }
        throw new AssertionError("Missing method: "+type.getSimpleName()+"."+method);
    }
    static Object stat(String clazz,String method,Object...args)throws Exception{return invoke(Class.forName("dev.dingus.shop."+clazz),method,args);}
    long xp(ServerPlayer p)throws Exception{return ((Number)stat("Experience","points",p)).longValue();}
    void xp(ServerPlayer p,long points)throws Exception{stat("Experience","set",p,points);}
    ItemStack stack(Object offer)throws Exception{return (ItemStack)invoke(offer,"stack");}
    Object offer(String id)throws Exception{Object o=invoke(cat,"find",id);check(o!=null,"Catalogue has "+id);return o;}
    void reset(ServerPlayer p)throws Exception{p.closeContainer();p.getInventory().clearContent();xp(p,100000L);}
    ServerPlayer player(String name)throws Exception {
        GameProfile profile=new GameProfile(UUID.randomUUID(),name);
        ServerPlayer p=new ServerPlayer(server,server.overworld(),profile,ClientInformation.createDefault());
        p.connection=new ServerGamePacketListenerImpl(server,new Connection(PacketFlow.SERVERBOUND),p,CommonListenerCookie.createInitial(profile,false)){
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet){
                if(packet instanceof net.minecraft.network.protocol.game.ClientboundOpenScreenPacket opened)screenTitles.put(p.getUUID(),opened.getTitle().getString());
                super.send(packet);
            }
        };
        server.getPlayerList().getPlayers().add(p);
        byId().put(p.getUUID(),p);players.add(p);return p;
    }
    @SuppressWarnings("unchecked") Map<UUID,ServerPlayer> byId()throws Exception {
        Class<?> c=server.getPlayerList().getClass();
        while(c!=null){try{Field f=c.getDeclaredField("playersByUUID");f.setAccessible(true);return (Map<UUID,ServerPlayer>)f.get(server.getPlayerList());}catch(NoSuchFieldException e){c=c.getSuperclass();}}
        throw new AssertionError("Player registry not found");
    }
    public void onInitialize(){ServerLifecycleEvents.SERVER_STARTED.register(s->{server=s;try{
        check(server.getCommands().getDispatcher().getRoot().getChild("shop")!=null,"Shop command is not implemented");
        mod=stat("DingusShop","instance");cat=invoke(mod,"catalogue");shop=invoke(mod,"shop");
        unlockChecks();
        shopChecks();
        if(Boolean.getBoolean("dingus.trade.checks"))tradeChecks();
        AuctionChecks.run(this);
        AuctionUiChecks.run(this);
        SidebarChecks.run(this);
        System.out.println(regressionFailures.isEmpty()?"DINGUS_SHOP_PASS "+assertions+" assertions":"DINGUS_SHOP_FAIL "+regressionFailures);
    }catch(Throwable e){e.printStackTrace();System.out.println("DINGUS_SHOP_FAIL "+e);}finally{
        for(ServerPlayer p:players){try{p.closeContainer();server.getPlayerList().getPlayers().remove(p);byId().remove(p.getUUID());}catch(Exception e){e.printStackTrace();}}
        server.halt(false);
    }});}
    ServerPlayer loadedPlayer(GameProfile profile,net.minecraft.nbt.CompoundTag saved){
        ServerPlayer restored=new ServerPlayer(server,server.overworld(),profile,ClientInformation.createDefault());
        restored.connection=new ServerGamePacketListenerImpl(server,new Connection(PacketFlow.SERVERBOUND),restored,CommonListenerCookie.createInitial(profile,false));
        restored.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING,server.registryAccess(),saved));
        return restored;
    }
    void unlockChecks()throws Exception {
        ServerPlayer locked=player("LockedShop");xp(locked,1394);long before=xp(locked);
        server.getCommands().getDispatcher().execute("shop",locked.createCommandSourceStack());
        check(locked.containerMenu==locked.inventoryMenu,"Shop stays locked one XP below level30");
        check(xp(locked)==before,"Locked command never charges XP");
        check(stat("ShopAccess","denial",locked).toString().contains("30"),"Locked message explains level30 requirement");
        server.getCommands().getDispatcher().execute("shop search diamond",locked.createCommandSourceStack());
        check(locked.containerMenu==locked.inventoryMenu,"Search cannot bypass shop unlock");
        for(String mode:List.of("buy","sell")){
            check(server.getCommands().getDispatcher().execute("shop quantity \"minecraft:totem_of_undying\" 1".replace("quantity ","quantity "+mode+" "),locked.createCommandSourceStack())==0,"Quantity "+mode+" command rejected while locked");
            check(locked.containerMenu==locked.inventoryMenu,"Quantity "+mode+" opens no locked menu");
        }
        Object totem=offer("minecraft:totem_of_undying");locked.getInventory().setItem(0,new ItemStack(Items.TOTEM_OF_UNDYING));
        check(invoke(shop,"buyItems",locked,totem,1)!=null,"Service rejects locked purchase");
        check(invoke(shop,"sell",locked,0,1)!=null&&invoke(shop,"sellMatching",locked,totem,1)!=null,"Services reject locked sales");
        check(xp(locked)==1394&&locked.getInventory().getItem(0).getCount()==1,"Locked transactions preserve inventory and XP");
        ServerPlayer trader=player("LockedTrader");xp(trader,0);
        Object trades=invoke(mod,"trades");check(invoke(trades,"request",locked,trader)==null,"Player trading remains available below level30");invoke(trades,"cancel",locked,"Fixture cancellation");
        ServerPlayer quick=player("QuickSpend");xp(quick,1394);quick.giveExperiencePoints(1);quick.giveExperiencePoints(-1395);
        check(xp(quick)==0&&stat("ShopAccess","denial",quick)==null,"Immediate XP gain and spend preserves level30 milestone");
        ServerPlayer setter=player("SetterSpend");xp(setter,1395);xp(setter,0);
        check(stat("ShopAccess","denial",setter)==null,"Exact XP setter milestone persists before any shop command");
        ServerPlayer enchant=player("EnchantSpend");enchant.giveExperienceLevels(30);enchant.onEnchantmentPerformed(new ItemStack(Items.DIAMOND_SWORD),30);
        check(enchant.experienceLevel==0&&stat("ShopAccess","denial",enchant)==null,"Level gain and immediate enchantment keeps unlock");
        xp(locked,1395);
        check(stat("ShopAccess","denial",locked)==null&&xp(locked)==1395,"Reaching level30 unlocks without spending XP");
        xp(locked,0);server.getCommands().getDispatcher().execute("shop",locked.createCommandSourceStack());
        check(locked.containerMenu.getType()==MenuType.GENERIC_9x6,"Unlock remains after XP falls to zero");locked.closeContainer();
        check(invoke(shop,"sellMatching",locked,totem,1)==null&&xp(locked)==((Number)invoke(totem,"buyXp")).longValue()/2,"Unlocked player can sell below level30");
        locked.getInventory().clearContent();xp(locked,0);
        ServerPlayer respawn=new ServerPlayer(server,server.overworld(),locked.getGameProfile(),ClientInformation.createDefault());
        respawn.connection=locked.connection;
        respawn.restoreFrom(locked,false);
        // Fabric's persistent attachment transfer runs AFTER_RESPAWN, after vanilla restoreFrom.
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.invoker().afterRespawn(locked,respawn,false);
        check(respawn.experienceLevel==0&&stat("ShopAccess","denial",respawn)==null,"Shop unlock survives vanilla restore plus Fabric death/respawn callback");
        Path marker=Path.of("../unlock-probe.json");
        if(Files.exists(marker)){
            var previous=com.google.gson.JsonParser.parseString(Files.readString(marker)).getAsJsonObject();
            GameProfile profile=new GameProfile(UUID.fromString(previous.get("id").getAsString()),previous.get("name").getAsString());
            var saved=server.getPlayerList().loadPlayerData(new net.minecraft.server.players.NameAndId(profile)).orElseThrow();
            ServerPlayer afterRestart=loadedPlayer(profile,saved);
            check(afterRestart.experienceLevel==0&&stat("ShopAccess","denial",afterRestart)==null,"Zero-XP unlock survives a real dedicated-server restart");
            System.out.println("UNLOCK_RESTART_PASS");
        }
        server.getPlayerList().saveAll();
        var saved=server.getPlayerList().loadPlayerData(new net.minecraft.server.players.NameAndId(locked.getGameProfile())).orElseThrow();
        ServerPlayer reconnect=loadedPlayer(locked.getGameProfile(),saved);
        check(reconnect.experienceLevel==0&&stat("ShopAccess","denial",reconnect)==null,"Unlock saved to player file and restored on reconnect");
        var probe=new com.google.gson.JsonObject();probe.addProperty("id",locked.getUUID().toString());probe.addProperty("name",locked.getGameProfile().name());Files.writeString(marker,probe.toString());
        System.out.println("UNLOCK_CHECKS_COMPLETE");
    }
    void shopChecks()throws Exception {
        List<?> offers=(List<?>)invoke(cat,"offers");
        check(offers.size()>=300,"Hundreds of offers");
        check(invoke(cat,"find","minecraft:dragon_egg")==null,"Dragon egg excluded");
        check(invoke(cat,"find","minecraft:command_block")==null,"Command blocks excluded");
        String[] ids={"minecraft:totem_of_undying","minecraft:netherite_chestplate","book:mending:1"};
        long[] prices={10670,47520,12895};
        for(int i=0;i<ids.length;i++){Object o=offer(ids[i]);check(((Number)invoke(o,"buyXp")).longValue()>=prices[i],"Minimum price "+ids[i]);check(((Number)invoke(o,"quantity")).intValue()==1,"Anchor price applies to one item: "+ids[i]);}
        check(!stack(offer("book:mending:1")).getOrDefault(DataComponents.STORED_ENCHANTMENTS,net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty(),"Mending book actually enchanted");
        check(stack(offer("potion:healing")).get(DataComponents.POTION_CONTENTS)!=null,"Potion has real effects");
        check(!stack(offer("gear:netherite_chestplate")).getEnchantments().isEmpty(),"Enchanted gear has enchantments");
        RebalanceChecks.run(server,(Catalogue)cat);
        economyChecks();
        quantityChecks();
        ServerPlayer p=player("ShopTest");reset(p);
        for(long value:new long[]{0,1,351,352,393,394,549,550,1394,1395,1506,1507,1627,1628,12894,12895,100000,1_000_000_001L,2147483647L}){
            xp(p,value);check(xp(p)==value,"Exact XP bar roundtrip "+value);check(p.totalExperience==value,"Total XP consistent "+value);
        }
        reset(p);Object totem=offer("minecraft:totem_of_undying");long totemPrice=((Number)invoke(totem,"buyXp")).longValue();
        check(invoke(shop,"buy",p,totem,1)==null,"Buy succeeds");check(xp(p)==100000-totemPrice,"Exact buy debit");
        check(p.getInventory().getItem(0).is(Items.TOTEM_OF_UNDYING),"Real totem delivered");
        check(invoke(shop,"sell",p,0,1)==null,"Sell succeeds");check(xp(p)==100000-totemPrice+totemPrice/2,"50 percent resale");check(p.getInventory().getItem(0).isEmpty(),"Sold item removed");
        reset(p);xp(p,549);check(invoke(shop,"buy",p,totem,1)!=null,"Insufficient XP rejected");check(xp(p)==549&&p.getInventory().isEmpty(),"Rejected buy unchanged");
        reset(p);for(int i=0;i<36;i++)p.getInventory().setItem(i,new ItemStack(Items.COBBLESTONE,64));
        check(invoke(shop,"buy",p,totem,1)!=null,"Full inventory rejected");check(xp(p)==100000&&p.getInventory().getItem(0).getCount()==64,"Capacity failure unchanged");
        reset(p);ItemStack named=new ItemStack(Items.TOTEM_OF_UNDYING);named.set(DataComponents.CUSTOM_NAME,Component.literal("Keep me"));p.getInventory().setItem(0,named);
        check(invoke(shop,"sell",p,0,1)!=null,"Renamed items refused");check(xp(p)==100000&&p.getInventory().getItem(0)==named,"Refused sale unchanged");
        reset(p);for(int i=0;i<10;i++)p.getInventory().setItem(i,new ItemStack(Items.WHEAT,64));Object wheat=offer("minecraft:wheat");
        check(invoke(shop,"sellMatching",p,wheat,640)==null,"Aggregate grain sale");check(xp(p)==100000+((Number)invoke(wheat,"buyXp")).longValue()*5&&p.getInventory().isEmpty(),"Ten stacks grain resale is exactly half purchase price");
        reset(p);p.getInventory().setItem(0,stack(offer("book:mending:1")));
        check(invoke(shop,"sell",p,0,1)==null&&xp(p)==100000+((Number)invoke(offer("book:mending:1"),"buyXp")).longValue()/2,"Exact enchanted book resale");
        reset(p);server.getCommands().getDispatcher().execute("shop",p.createCommandSourceStack());
        check(p.containerMenu.getType()==MenuType.GENERIC_9x6,"Vanilla six-row chest menu");
        AbstractContainerMenu menu=p.containerMenu;
        for(ContainerInput input:ContainerInput.values())for(int button:new int[]{0,1,2,8,40}){
            menu.clicked(31,button,input,p);check(menu.getSlot(31).getItem().is(Items.TOTEM_OF_UNDYING)&&menu.getCarried().isEmpty()&&p.getInventory().isEmpty()&&xp(p)==100000,"Preview protected: "+input+"/"+button);
        }
        // Browse an offer, open its confirmation, and replay the confirm on the old menu.
        stat("ShopMenu","browse",p,"Valuables",0,"");menu=p.containerMenu;
        int pos=-1;for(int i=0;i<54;i++)if(menu.getSlot(i).getItem().is(Items.TOTEM_OF_UNDYING))pos=i;
        check(pos>=0,"Totem visible in Valuables");menu.clicked(pos,0,ContainerInput.PICKUP,p);
        check(menu!=p.containerMenu,"Navigation invalidates old container ID");
        menu.clicked(31,0,ContainerInput.PICKUP,p);check(xp(p)==100000,"Stale browse clicks cannot confirm a purchase");
        menu=p.containerMenu;menu.clicked(31,0,ContainerInput.PICKUP,p);menu.clicked(31,0,ContainerInput.PICKUP,p);
        check(xp(p)==100000-totemPrice&&p.getInventory().getItem(0).is(Items.TOTEM_OF_UNDYING),"Confirmation cannot replay");
        check(ItemStack.isSameItemSameComponents(p.getInventory().getItem(0),new ItemStack(Items.TOTEM_OF_UNDYING)),"Bought item has exactly vanilla components, with no menu name/lore");
        p.closeContainer();
        Path config=Path.of("config/dingus-xp-shop.json");String saved=Files.readString(config);
        var malformed=com.google.gson.JsonParser.parseString(saved).getAsJsonObject();
        malformed.getAsJsonArray("entries").get(0).getAsJsonObject().addProperty("quantity",new java.math.BigDecimal("4294967297"));
        Files.writeString(config,malformed.toString());
        check(!(Boolean)invoke(mod,"reload"),"Overflow quantity rejected without narrowing");check(invoke(mod,"catalogue")==cat,"Overflow edit retains last valid catalogue");
        malformed=com.google.gson.JsonParser.parseString(saved).getAsJsonObject();malformed.getAsJsonArray("entries").get(0).getAsJsonObject().addProperty("buyXp",new java.math.BigDecimal("1.9"));
        Files.writeString(config,malformed.toString());check(!(Boolean)invoke(mod,"reload"),"Fractional price rejected");
        Files.writeString(config,"{broken");
        check(!(Boolean)invoke(mod,"reload"),"Malformed config rejected");check(invoke(mod,"catalogue")==cat,"Last valid catalogue retained");Files.writeString(config,saved);
        if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("trade_experience")){
            reset(p);ServerPlayer payee=player("Payee");reset(payee);
            Class<?> helper=Class.forName("me.wheelershigley.www.trade_experience.helpers.ExperienceHelper");
            for(long value:new long[]{1,393,549,1394,1627,99450,100000}){xp(p,value);check(((Number)invoke(helper,"getExperiencePoints",p)).longValue()==value,"Existing XP mod sees the same balance "+value);}
            xp(p,100000);invoke(Class.forName("me.wheelershigley.www.trade_experience.Trade"),"performTrade",p,payee,100);
            check(xp(p)==99900&&xp(payee)==100100,"Existing XP payment interoperates exactly");
        }
        System.out.println("CATALOGUE_OFFERS "+offers.size());
    }
    String menuText(AbstractContainerMenu menu,int slot){
        ItemStack icon=menu.getSlot(slot).getItem();
        return icon.getHoverName().getString()+" " +icon.getOrDefault(DataComponents.LORE,net.minecraft.world.item.component.ItemLore.EMPTY).lines().stream().map(Component::getString).collect(java.util.stream.Collectors.joining(" | "));
    }
    void quantityChecks()throws Exception {
        ServerPlayer p=player("QuantityTest");reset(p);xp(p,1_000_000);
        Object wood=offer("minecraft:oak_planks");long bundle=((Number)invoke(wood,"buyXp")).longValue();int size=((Number)invoke(wood,"quantity")).intValue();
        stat("ShopMenu","browse",p,"",0,"oak planks");AbstractContainerMenu browse=p.containerMenu;int pos=-1;
        for(int i=0;i<54;i++)if(browse.getSlot(i).getItem().is(Items.OAK_PLANKS))pos=i;
        check(pos>=0,"Search shows oak planks");browse.clicked(pos,0,ContainerInput.PICKUP,p);
        check(p.containerMenu.getSlot(22).getItem().getHoverName().getString().contains("Quantity: "+size),"Selected item count visible in preview title");
        AbstractContainerMenu old=p.containerMenu;old.clicked(20,0,ContainerInput.PICKUP,p);
        check(menuText(p.containerMenu,22).contains("Quantity: "+(size-1)),"Minus button changes one actual item, not one bundle");
        check(old!=p.containerMenu,"Quantity edit rejects stale menu clicks");
        check(menuText(p.containerMenu,30).contains("Set quantity"),"Exact-quantity button exists");
        net.minecraft.server.dialog.Dialog dialog=(net.minecraft.server.dialog.Dialog)invoke(p.containerMenu,"quantityDialog");
        check(dialog.common().inputs().size()==1&&dialog.common().inputs().get(0).control() instanceof net.minecraft.server.dialog.input.TextInput,"Native vanilla text input for item count");
        var ops=server.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        var encoded=net.minecraft.server.dialog.Dialog.DIRECT_CODEC.encodeStart(ops,dialog).getOrThrow();
        var decoded=net.minecraft.server.dialog.Dialog.DIRECT_CODEC.parse(ops,encoded).getOrThrow();
        check(decoded.common().inputs().size()==1,"Quantity dialog survives vanilla serialization");
        check(decoded.common().afterAction()==net.minecraft.server.dialog.DialogAction.CLOSE,"Invalid dialog commands cannot leave client waiting for a response");
        var confirm=(net.minecraft.server.dialog.ConfirmationDialog)dialog;
        var action=confirm.yesButton().action().orElseThrow().createAction(Map.of("quantity",net.minecraft.server.dialog.action.Action.ValueGetter.of("17"))).orElseThrow();
        check(action instanceof net.minecraft.network.chat.ClickEvent.RunCommand,"Quantity dialog submits ordinary player command");
        p.containerMenu.clicked(30,0,ContainerInput.PICKUP,p);
        check(xp(p)==1_000_000&&p.getInventory().isEmpty(),"Opening quantity input transfers nothing");
        server.getCommands().getDispatcher().execute(((net.minecraft.network.chat.ClickEvent.RunCommand)action).command().replaceFirst("^/",""),p.createCommandSourceStack());
        long price=(bundle*17+size-1)/size;
        check(p.containerMenu.getSlot(22).getItem().getHoverName().getString().contains("Quantity: 17"),"Typed quantity counts items, including partial stacks");
        check(menuText(p.containerMenu,31).contains("17 items")&&menuText(p.containerMenu,22).contains(price+" XP"),"Confirmation and price match exact count");
        check(menuText(p.containerMenu,22).contains("from zero")&&menuText(p.containerMenu,49).contains("After purchase")&&menuText(p.containerMenu,49).contains(net.minecraft.ChatFormatting.stripFormatting(String.format(java.util.Locale.ROOT,"%,d",1_000_000-price))),"Cost and remaining balance show levels and points");
        p.containerMenu.clicked(31,0,ContainerInput.PICKUP,p);
        check(p.getInventory().getItem(0).getCount()==17&&xp(p)==1_000_000-price,"Partial-stack purchase delivers exact quantity and debits rounded-up price");
        reset(p);xp(p,1_000_000);check(invoke(shop,"buyItems",p,wood,130)==null,"Exact purchase across multiple stacks");
        int count=0;for(int i=0;i<36;i++)count+=p.getInventory().getItem(i).getCount();
        check(count==130&&xp(p)==1_000_000-(bundle*130+size-1)/size,"Multi-stack purchase quantity and price");
        for(int invalid:new int[]{0,-1,2305,Integer.MAX_VALUE}){long before=xp(p);check(invoke(shop,"buyItems",p,wood,invalid)!=null&&xp(p)==before,"Invalid exact quantity cannot debit XP: "+invalid);}
        reset(p);xp(p,1_000_000);xp(p,price-1);check(invoke(shop,"buyItems",p,wood,17)!=null&&p.getInventory().isEmpty()&&xp(p)==price-1,"Exact partial purchase rejects insufficient XP atomically");
        reset(p);xp(p,1_000_000);for(int i=0;i<36;i++)p.getInventory().setItem(i,new ItemStack(Items.COBBLESTONE,64));
        check(invoke(shop,"buyItems",p,wood,17)!=null&&xp(p)==1_000_000,"Exact purchase rejects full inventory atomically");
        reset(p);xp(p,1_000_000);p.getInventory().setItem(0,new ItemStack(Items.OAK_PLANKS,64));p.getInventory().setItem(1,new ItemStack(Items.OAK_PLANKS,64));
        server.getCommands().getDispatcher().execute("shop quantity sell \"minecraft:oak_planks\" 73",p.createCommandSourceStack());
        p.getInventory().setItem(1,ItemStack.EMPTY);
        p.containerMenu.clicked(20,0,ContainerInput.PICKUP,p);
        check(screenTitles.get(p.getUUID()).startsWith("Sell 64 •")&&menuText(p.containerMenu,22).contains("Quantity: 64"),"Changed inventory keeps heading and sale preview consistent");
        p.getInventory().setItem(1,new ItemStack(Items.OAK_PLANKS,64));
        server.getCommands().getDispatcher().execute("shop quantity sell \"minecraft:oak_planks\" 73",p.createCommandSourceStack());
        long payout=((Number)invoke(wood,"resale",73)).longValue();
        check(menuText(p.containerMenu,22).contains("Quantity: 73")&&menuText(p.containerMenu,49).contains("After sale")&&menuText(p.containerMenu,49).contains(String.format(java.util.Locale.ROOT,"%,d",1_000_000+payout)),"Sale preview shows exact quantity and resulting XP");
        p.containerMenu.clicked(31,0,ContainerInput.PICKUP,p);
        check(((Number)invoke(shop,"count",p,wood)).intValue()==55&&xp(p)==1_000_000+payout,"Typed sale removes exact count with 50 percent payout");
        AbstractContainerMenu current=p.containerMenu;
        check(server.getCommands().getDispatcher().execute("shop quantity sell \"minecraft:oak_planks\" 56",p.createCommandSourceStack())==0&&p.containerMenu==current,"Typed sale exceeding owned items rejected");
        check(server.getCommands().getDispatcher().execute("shop quantity buy \"absent:item\" 1",p.createCommandSourceStack())==0,"Unlisted offer cannot be selected by dialog command");
        for(String bad:new String[]{"0","-1","2305","word","1.5","99999999999999999999"}){
            long before=xp(p);int owned=((Number)invoke(shop,"count",p,wood)).intValue();
            try{server.getCommands().getDispatcher().execute("shop quantity buy \"minecraft:oak_planks\" "+bad,p.createCommandSourceStack());}catch(com.mojang.brigadier.exceptions.CommandSyntaxException expected){}
            check(xp(p)==before&&((Number)invoke(shop,"count",p,wood)).intValue()==owned,"Invalid dialog quantity moves nothing: "+bad);
        }
        check(stat("ReadOnlyMenu","levels",550L).toString().equals("20 levels from zero"),"Exact level threshold formatting");
        check(stat("ReadOnlyMenu","levels",551L).toString().contains("20 levels + 1/62 XP"),"Partial-level formatting is exact, not decimal levels");
        System.out.println("QUANTITY_CHECKS_COMPLETE");
    }
    double unit(String id)throws Exception {Object o=offer("minecraft:"+id);return ((Number)invoke(o,"buyXp")).doubleValue()/((Number)invoke(o,"quantity")).doubleValue();}
    long resale(String id,int count)throws Exception {Object o=offer("minecraft:"+id);return ((Number)invoke(o,"resale",count)).longValue();}
    void economyChecks()throws Exception {
        check(((Number)invoke(offer("potion:water"),"resale",64)).longValue()<=unit("glass_bottle")*64,"No water-bottle resale profit");
        long healingSale=((Number)invoke(offer("potion:healing"),"resale",3)).longValue();
        check(healingSale<=((Number)invoke(offer("potion:awkward"),"buyXp")).longValue()*3+unit("glistering_melon_slice"),"No brewing resale profit");
        check(resale("netherite_ingot",576)<=unit("netherite_block")*64,"No netherite-block unpacking profit");
        for(String n:List.of("coal","lapis_lazuli","redstone")){String block=n.equals("lapis_lazuli")?"lapis_block":n+"_block";check(resale(n,576)<=unit(block)*64,"No storage-block profit: "+block);}
        for(String n:List.of("raw_iron","raw_gold","raw_copper"))check(resale(n,576)<=unit(n+"_block")*64,"No raw-metal-block profit: "+n);
        check(resale("bread",64)<=unit("wheat")*192,"No wheat-to-bread profit");
        check(resale("honey_block",1)+resale("glass_bottle",4)<=unit("honey_bottle")*4,"Crafted honey block and returned bottles cannot mint XP");
        check(resale("bucket",1)<=unit("milk_bucket"),"Drinking milk cannot mint XP from returned bucket");
        check(resale("oak_stairs",128)<=unit("oak_planks")*192,"No wood stairs profit");
        check(resale("oak_slab",128)<=unit("oak_planks")*64,"No wood slab profit");
        check(resale("glass_pane",512)<=unit("glass")*192,"No glass pane profit");
        check(resale("wooden_shovel",64)<=unit("oak_planks")*64+unit("stick")*128,"No wooden tool profit");
        check(resale("oak_stairs",64)<=unit("oak_log")*24,"No multi-step log-to-planks-to-stairs profit");
        check(resale("wooden_shovel",64)<=unit("oak_log")*32,"No multi-step log-to-planks-and-sticks-to-tools profit");
        check(resale("iron_ingot",64)<=unit("raw_iron")*64+unit("coal")*8,"No low-cost smelting output profit");
        check(resale("gold_ingot",64)<=unit("raw_gold")*64+unit("coal")*8,"No raw gold smelting profit");
        check(invoke(cat,"find","minecraft:netherite_upgrade_smithing_template")==null,"NPC stock cannot supply the exploration template for a netherite upgrade");
    }
    void tradeChecks()throws Exception {
        check(server.getCommands().getDispatcher().getRoot().getChild("trade")!=null,"Trade command is not implemented");
        Object trades=invoke(mod,"trades");ServerPlayer a=player("Alice"),b=player("Bob");
        reset(a);reset(b);
        check(invoke(trades,"request",a,a)!=null,"Self-trade rejected");
        check(invoke(trades,"request",a,b)==null,"Trade request created");
        check(invoke(trades,"accept",b,a)==null,"Trade request accepted");
        Object session=invoke(trades,"session",a);check(session!=null&&invoke(trades,"session",b)==session,"Both players share one session");
        a.getInventory().setItem(0,new ItemStack(Items.DIAMOND,3));b.getInventory().setItem(0,new ItemStack(Items.GOLD_INGOT,8));
        check(invoke(trades,"offer",a,0,3)==null&&invoke(trades,"offer",b,0,8)==null,"Items offered without escrow");
        check(a.getInventory().getItem(0).getCount()==3&&b.getInventory().getItem(0).getCount()==8,"Offers remain owned before commit");
        check(invoke(trades,"setXp",a,550L)==null&&invoke(trades,"setXp",b,25L)==null,"XP offered");
        check(invoke(trades,"confirm",a)==null,"First confirmation");check(a.getInventory().getItem(0).is(Items.DIAMOND)&&xp(a)==100000,"One confirmation moves nothing");
        check(invoke(trades,"confirm",b)==null,"Second confirmation completes");
        check(a.getInventory().getItem(0).is(Items.GOLD_INGOT)&&a.getInventory().getItem(0).getCount()==8,"Alice receives Bob item");
        check(b.getInventory().getItem(0).is(Items.DIAMOND)&&b.getInventory().getItem(0).getCount()==3,"Bob receives Alice item");
        check(xp(a)==99475&&xp(b)==100525,"XP exchange conserves points");
        check(invoke(trades,"session",a)==null&&invoke(trades,"confirm",b)!=null,"Completed exchange cannot replay");

        reset(a);reset(b);invoke(trades,"request",a,b);invoke(trades,"accept",b,a);
        a.getInventory().setItem(0,new ItemStack(Items.DIAMOND,2));b.getInventory().setItem(0,new ItemStack(Items.GOLD_INGOT,2));
        invoke(trades,"offer",a,0,1);invoke(trades,"offer",b,0,1);invoke(trades,"confirm",a);
        session=invoke(trades,"session",a);check((Boolean)invoke(session,"confirmed",a),"Accepted indicator");
        AbstractContainerMenu stale=b.containerMenu;
        invoke(trades,"offer",b,0,2);check(!(Boolean)invoke(session,"confirmed",a),"Offer edit clears both confirmations");
        check(stale!=b.containerMenu,"Changed trade gets fresh container IDs");
        stale.clicked(49,0,ContainerInput.PICKUP,b);check(!(Boolean)invoke(session,"confirmed",b),"Stale confirm packet ignored");
        invoke(trades,"confirm",a);a.getInventory().getItem(0).shrink(1);
        check(invoke(trades,"confirm",b)!=null,"Inventory mutation clears old consent");
        check(b.getInventory().getItem(0).is(Items.GOLD_INGOT)&&xp(a)==100000&&xp(b)==100000,"Changed-state failure moves nothing");
        invoke(trades,"cancel",a,"Test cancellation");

        reset(a);reset(b);invoke(trades,"request",a,b);invoke(trades,"accept",b,a);
        invoke(trades,"setXp",a,100L);invoke(trades,"confirm",a);xp(a,99999L);
        check(invoke(trades,"confirm",b)!=null,"External XP payment invalidates confirmation");
        check(xp(a)==99999&&xp(b)==100000,"External balance preserved");invoke(trades,"cancel",a,"Test cancellation");

        reset(a);reset(b);for(int i=0;i<36;i++){a.getInventory().setItem(i,new ItemStack(Items.COBBLESTONE,64));b.getInventory().setItem(i,new ItemStack(Items.DIRT,64));}
        invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,64);invoke(trades,"offer",b,0,64);
        invoke(trades,"confirm",a);check(invoke(trades,"confirm",b)==null,"Removing outgoing items frees space");
        check(a.getInventory().getItem(0).is(Items.DIRT)&&b.getInventory().getItem(0).is(Items.COBBLESTONE),"Full-inventory swap succeeds");
        reset(b);b.getInventory().setItem(0,new ItemStack(Items.TOTEM_OF_UNDYING));
        invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,1);invoke(trades,"offer",b,0,1);
        invoke(trades,"confirm",a);check(invoke(trades,"confirm",b)!=null,"Full-inventory partial swap rejected");
        check(a.getInventory().getItem(0).getCount()==64&&b.getInventory().getItem(0).is(Items.TOTEM_OF_UNDYING),"Failed swap leaves all items owned");invoke(trades,"cancel",a,"Test cancellation");

        reset(a);reset(b);ItemStack custom=new ItemStack(Items.CHEST);custom.set(DataComponents.CUSTOM_NAME,Component.literal("Treasure"));custom.set(DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND,7))));
        a.getInventory().setItem(0,custom);invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,1);invoke(trades,"confirm",a);invoke(trades,"confirm",b);
        check(ItemStack.matches(custom,b.getInventory().getItem(0)),"Trades preserve container contents and custom components");
        reset(a);reset(b);ItemStack described=new ItemStack(Items.DIAMOND_SWORD);described.set(DataComponents.LORE,new net.minecraft.world.item.component.ItemLore(List.of(Component.literal("Original item description"))));
        a.getInventory().setItem(0,described);invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,1);
        check(b.containerMenu.getSlot(14).getItem().get(DataComponents.LORE).lines().stream().anyMatch(l->l.getString().equals("Original item description")),"Recipient can inspect original item lore before consenting");invoke(trades,"cancel",a,"Test cancellation");

        reset(a);reset(b);a.getInventory().setItem(0,new ItemStack(Items.EMERALD,9));invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,9);
        check(invoke(trades,"setXp",a,-1L)!=null&&invoke(trades,"setXp",a,100001L)!=null,"Negative or unfunded XP rejected");
        check(invoke(trades,"offer",a,0,10)!=null,"Unowned quantities rejected");
        if(net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("combatpersistence")){
            Class<?> persistence=Class.forName("com.pottersgame.SlottedInventory");
            List<?> snapshot=(List<?>)invoke(persistence,"snapshot",a);
            check(snapshot.size()==1&&((ItemStack)invoke(snapshot.get(0),"stack")).getCount()==9,"Combat snapshot includes real offer items, excludes every preview icon");
            List<?> encoded=(List<?>)invoke(persistence,"encodeAll",server.overworld(),snapshot);
            List<?> decoded=(List<?>)invoke(invoke(persistence,"decodeAll",server.overworld(),encoded),"items");
            check(decoded.size()==1&&((ItemStack)invoke(decoded.get(0),"stack")).getCount()==9,"Offered items survive combat-persistence encoding");
        }
        a.closeContainer();check(invoke(trades,"session",a)==null&&a.getInventory().getItem(0).getCount()==9&&b.getInventory().isEmpty(),"Closing cancels with original ownership");

        invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,9);
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.invoker().onPlayDisconnect(a.connection,server);
        check(invoke(trades,"session",a)==null&&a.getInventory().getItem(0).getCount()==9,"Disconnect cancels without escrow loss");
        invoke(trades,"request",a,b);invoke(trades,"accept",b,a);invoke(trades,"offer",a,0,9);
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.invoker().afterDeath(a,server.overworld().damageSources().generic());
        check(invoke(trades,"session",a)==null&&a.getInventory().getItem(0).getCount()==9,"Death callback cancels without phantom delivery");
        invoke(trades,"request",a,b);invoke(trades,"tick",System.currentTimeMillis()+60001L);
        check(invoke(trades,"accept",b,a)!=null,"Expired request cannot be accepted");
        System.out.println("TRADE_CHECKS_COMPLETE");
    }
}
