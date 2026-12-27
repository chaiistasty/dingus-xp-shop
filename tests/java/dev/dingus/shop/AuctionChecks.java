package dev.dingus.shop;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;

/** Real server escrow, persistence, capacity and validation checks. */
public final class AuctionChecks {
    private AuctionChecks(){}
    static Object call(Object house,String name,Object...args)throws Exception{return ServerChecks.invoke(house,name,args);}
    static UUID id(Object listing)throws Exception{return (UUID)call(listing,"id");}
    static long revision(Object listing)throws Exception{return ((Number)call(listing,"revision")).longValue();}
    @SuppressWarnings("unchecked") static List<Object> listings(Object house,long now)throws Exception{return (List<Object>)call(house,"listings",now);}
    public static void run(ServerChecks s)throws Exception{
        Class<?> type=Class.forName("dev.dingus.shop.AuctionHouse");
        s.check(type.getMethod("initialize")!=null,"Auction marker registration exists before player load");
        Path dir=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/auction-checks-"+UUID.randomUUID());
        Object house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        ServerPlayer seller=s.player("AuctionSeller"),a=s.player("AuctionBidA"),b=s.player("AuctionBidB");
        s.reset(seller);s.reset(a);s.reset(b);long now=10_000L;
        ServerPlayer locked=s.player("AuctionLocked");s.xp(locked,0);locked.getInventory().setItem(0,new ItemStack(Items.DIAMOND));
        s.check(call(house,"create",locked,0,1,1L,1000L,now)!=null&&locked.getInventory().getItem(0).is(Items.DIAMOND),"Posting requires permanent level30 unlock");
        ItemStack custom=new ItemStack(Items.CHEST);custom.set(DataComponents.CUSTOM_NAME,Component.literal("Auction treasure"));
        custom.set(DataComponents.CONTAINER,net.minecraft.world.item.component.ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND,7))));seller.getInventory().setItem(0,custom.copy());
        s.check(call(house,"create",seller,0,1,100L,1000L,now)==null,"Auction posting escrows custom item");
        s.check(seller.getInventory().getItem(0).isEmpty()&&s.xp(seller)==100000,"Posting removes item without charging XP");
        Object l=listings(house,now).getFirst();UUID auction=id(l);long rev=revision(l);
        s.check(call(house,"bid",locked,auction,rev,100L,now).toString().contains("locked"),"Bidding requires unlock before checking balance");
        ItemStack preview=(ItemStack)call(l,"item");preview.setCount(42);
        s.check(((ItemStack)call(call(house,"find",auction),"item")).getCount()==1,"Auction previews cannot mutate escrow");
        s.check(call(house,"bid",seller,auction,rev,100L,now)!=null,"Seller cannot bid own listing");
        s.check(call(house,"bid",a,auction,rev,99L,now)!=null,"Minimum bid enforced");
        s.check(call(house,"bid",a,auction,rev,100L,now)==null&&s.xp(a)==99900,"Bid escrows actual XP immediately");
        s.check(call(house,"bid",b,auction,rev,200L,now)!=null&&s.xp(b)==100000,"Stale quote cannot debit XP");
        l=call(house,"find",auction);rev=revision(l);
        s.check(call(house,"bid",b,auction,rev,100L,now)!=null&&s.xp(b)==100000,"Equal/duplicate bid cannot debit another player");
        s.check(call(house,"bid",b,auction,rev,200L,now)==null&&s.xp(b)==99800,"Higher bid escrows replacement XP");
        s.check(((Number)call(house,"claimXp",a.getUUID())).longValue()==100,"Outbid refund remains claimable");
        s.check(call(house,"cancel",seller,auction,now)!=null,"Cannot cancel after bid");
        house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(((Number)call(house,"claimXp",a.getUUID())).longValue()==100,"Refund survives ledger reload");
        call(house,"tick",now+1000);
        s.check(call(house,"find",auction)==null&&((Number)call(house,"claimXp",seller.getUUID())).longValue()==200,"Expiry awards full proceeds with no fee");
        s.check(((List<?>)call(house,"claimItems",b.getUUID())).size()==1,"Winner receives item claim");
        for(int slot=0;slot<36;slot++)b.getInventory().setItem(slot,new ItemStack(Items.COBBLESTONE,64));
        s.check(call(house,"claim",b)!=null&&((List<?>)call(house,"claimItems",b.getUUID())).size()==1,"Full inventory retains entire item claim");
        b.getInventory().clearContent();s.check(call(house,"claim",b)==null&&ItemStack.matches(custom,b.getInventory().getItem(0)),"Claims preserve custom components and contents");
        s.check(call(house,"claim",a)==null&&s.xp(a)==100000,"Outbid refund claims exactly once");
        s.xp(seller,Class.forName("dev.dingus.shop.XpMath").getField("MAX_POINTS").getLong(null));
        s.check(call(house,"claim",seller)!=null&&((Number)call(house,"claimXp",seller.getUUID())).longValue()==200,"Balance cap retains proceeds");
        s.xp(seller,0);s.check(call(house,"claim",seller)==null&&s.xp(seller)==200,"Unlocked zero-XP player can claim proceeds");
        seller.getInventory().setItem(0,new ItemStack(Items.EMERALD,8));
        for(long duration:new long[]{0,999,86400001L,Long.MAX_VALUE})s.check(call(house,"create",seller,0,1,1L,duration,now)!=null,"Invalid duration moves nothing: "+duration);
        for(long minimum:new long[]{0,-1,Long.MAX_VALUE})s.check(call(house,"create",seller,0,1,minimum,1000L,now)!=null,"Invalid minimum moves nothing: "+minimum);
        s.check(seller.getInventory().getItem(0).getCount()==8,"Invalid auction inputs preserve inventory");
        s.check(call(house,"create",seller,0,2,1L,86400000L,now)==null,"24-hour maximum duration accepted");
        l=listings(house,now).getFirst();auction=id(l);
        s.check(call(house,"cancel",a,auction,now)!=null,"Wrong owner cannot cancel");
        s.check(call(house,"cancel",seller,auction,now)==null&&((List<?>)call(house,"claimItems",seller.getUUID())).size()==1,"Unsold cancellation returns item claim");
        s.check(call(house,"create",seller,0,1,1L,1000L,now)==null,"Unsold expiry fixture posted");
        call(house,"tick",now+1000);s.check(listings(house,now+1000).isEmpty()&&((List<?>)call(house,"claimItems",seller.getUUID())).size()==2,"Unsold expiry returns escrow without online seller dependence");
        // Seller capacity and secure-trade rejection.
        s.check(call(house,"claim",seller)==null,"Unsold claims return to inventory");s.reset(seller);seller.getInventory().setItem(0,new ItemStack(Items.DIAMOND,6));
        for(int i=0;i<5;i++)s.check(call(house,"create",seller,0,1,1L,1000L,now)==null,"Seller listing limit fixture "+i);
        s.check(call(house,"create",seller,0,1,1L,1000L,now)!=null&&seller.getInventory().getItem(0).getCount()==1,"Sixth listing rejected without inventory change");
        Object trades=ServerChecks.invoke(s.mod,"trades");ServerChecks.invoke(trades,"request",a,b);ServerChecks.invoke(trades,"accept",b,a);
        l=listings(house,now).getFirst();s.check(call(house,"bid",a,id(l),revision(l),1L,now)!=null,"Bidding forbidden during active secure trade");
        a.getInventory().setItem(0,new ItemStack(Items.EMERALD));s.check(call(house,"create",a,0,1,1L,1000L,now)!=null,"Posting forbidden during active secure trade");ServerChecks.invoke(trades,"cancel",a,"Auction fixture finished");
        recoveryChecks(s,type,custom,now);
        failureChecks(s,type,now);
        increaseChecks(s,type,now);
        restartChecks(s,type,custom);
        System.out.println("AUCTION_CHECKS_COMPLETE");
    }
    static void recoveryChecks(ServerChecks s,Class<?> type,ItemStack custom,long now)throws Exception{
        Path dir=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/auction-recovery-"+UUID.randomUUID());
        Object house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        ServerPlayer p=s.player("AuctionRecover");s.reset(p);p.getInventory().setItem(0,custom.copy());
        s.check(call(house,"create",p,0,1,10L,1000L,now)==null,"Crash recovery fixture performs native player save");
        Path ledger=dir.resolve("dingus-auctions.json");var complete=com.google.gson.JsonParser.parseString(Files.readString(ledger)).getAsJsonObject();
        var empty=new com.google.gson.JsonObject();empty.add("listings",new com.google.gson.JsonArray());empty.add("claims",new com.google.gson.JsonArray());
        var raw=s.server.getPlayerList().loadPlayerData(new net.minecraft.server.players.NameAndId(p.getGameProfile())).orElseThrow();
        String transaction=raw.getCompoundOrEmpty("fabric:attachments").getStringOr("dingus_xp_shop:auction_transaction","");
        s.check(!transaction.isEmpty(),"Native player data includes auction transaction attachment");
        var prepared=new com.google.gson.JsonObject();prepared.addProperty("transaction",transaction);prepared.addProperty("player",p.getUUID().toString());prepared.addProperty("name",p.getGameProfile().name());prepared.add("after",complete.get("state").deepCopy());
        var crash=new com.google.gson.JsonObject();crash.addProperty("version",1);crash.add("state",empty);crash.add("prepared",prepared);Files.writeString(ledger,crash.toString());
        house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(listings(house,now).size()==1&&p.getInventory().getItem(0).isEmpty(),"Prepared operation commits from matching offline player marker");
        s.check(!com.google.gson.JsonParser.parseString(Files.readString(ledger)).getAsJsonObject().has("prepared"),"Recovered committed journal is durably cleared");
        // Emulate crash before mutation: prior native save has a different marker and retains the asset.
        p.getInventory().setItem(0,custom.copy());Object storage=ServerChecks.invoke(s.server.getPlayerList(),"dingus$auctionPlayerDataStorage");ServerChecks.invoke(storage,"save",p);
        prepared.addProperty("transaction",UUID.randomUUID().toString());Files.writeString(ledger,crash.toString());
        house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(listings(house,now).isEmpty()&&ItemStack.matches(custom,p.getInventory().getItem(0)),"Prepared operation without player marker is discarded without activating escrow");
        Path playerFile=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR).resolve(p.getUUID()+".dat");byte[] playerBytes=Files.readAllBytes(playerFile);
        try{
            Files.writeString(playerFile,"unreadable compressed player data");Files.writeString(ledger,crash.toString());boolean uncertain=false;
            try{type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);}catch(java.lang.reflect.InvocationTargetException expected){uncertain=expected.getCause() instanceof java.io.IOException;}
            s.check(uncertain&&com.google.gson.JsonParser.parseString(Files.readString(ledger)).getAsJsonObject().has("prepared"),"Unreadable player after-state fails closed and retains prepared journal rather than guessing from backup");
        }finally{Files.write(playerFile,playerBytes);}
        // Malformed accounting must fail closed; a backup cannot silently revive older assets.
        var invalid=complete.deepCopy();invalid.getAsJsonObject("state").getAsJsonArray("listings").get(0).getAsJsonObject().addProperty("minimum",1.5);Files.writeString(ledger,invalid.toString());
        boolean failed=false;try{type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);}catch(java.lang.reflect.InvocationTargetException expected){failed=expected.getCause() instanceof java.io.IOException;}
        s.check(failed,"Fractional persisted XP is rejected without loading backup ledger");
        var many=complete.deepCopy();var entries=new com.google.gson.JsonArray();
        for(int i=0;i<1000;i++){var listing=complete.getAsJsonObject("state").getAsJsonArray("listings").get(0).getAsJsonObject().deepCopy();listing.addProperty("id",UUID.randomUUID().toString());listing.addProperty("seller",UUID.randomUUID().toString());entries.add(listing);}
        many.getAsJsonObject("state").add("listings",entries);Files.writeString(ledger,many.toString());
        house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(listings(house,now).size()==1000&&call(house,"create",p,0,1,10L,1000L,now)!=null&&ItemStack.matches(custom,p.getInventory().getItem(0)),"1000 total listing cap preserves rejected item");
        // A claim is legal even for a player who has never unlocked posting or bidding.
        ServerPlayer locked=s.player("LockedClaim");s.xp(locked,0);var claim=new com.google.gson.JsonObject();claim.addProperty("player",locked.getUUID().toString());claim.addProperty("xp",20);var items=new com.google.gson.JsonArray();items.add(complete.getAsJsonObject("state").getAsJsonArray("listings").get(0).getAsJsonObject().get("item").deepCopy());claim.add("items",items);var claims=new com.google.gson.JsonArray();claims.add(claim);
        var claimState=new com.google.gson.JsonObject();claimState.add("listings",new com.google.gson.JsonArray());claimState.add("claims",claims);var claimRoot=new com.google.gson.JsonObject();claimRoot.addProperty("version",1);claimRoot.add("state",claimState);Files.writeString(ledger,claimRoot.toString());
        house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(call(house,"claim",locked)==null&&s.xp(locked)==20&&ItemStack.matches(custom,locked.getInventory().getItem(0)),"Never-unlocked player can claim saved XP and items");
        long max=Class.forName("dev.dingus.shop.XpMath").getField("MAX_POINTS").getLong(null);locked.getInventory().clearContent();s.xp(locked,0);
        claim.addProperty("xp",max+20);items=new com.google.gson.JsonArray();
        for(int i=0;i<37;i++){ItemStack item=custom.copy();item.set(DataComponents.CUSTOM_NAME,Component.literal("Distinct overflow claim "+i));items.add(ItemStack.CODEC.encodeStart(s.server.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE),item).getOrThrow());}
        claim.add("items",items);Files.writeString(ledger,claimRoot.toString());house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(call(house,"claim",locked)==null&&s.xp(locked)==max&&((Number)call(house,"claimXp",locked.getUUID())).longValue()==20&&((List<?>)call(house,"claimItems",locked.getUUID())).size()==1,"Partial claim caps XP and fits36 distinct stacks while retaining remainder");
        s.check(call(house,"claim",locked)!=null&&((List<?>)call(house,"claimItems",locked.getUUID())).size()==1,"Full repeated claim cannot duplicate a retained item");
        locked.getInventory().clearContent();s.xp(locked,0);s.check(call(house,"claim",locked)==null&&s.xp(locked)==20&&((List<?>)call(house,"claimItems",locked.getUUID())).isEmpty(),"Partial remainder remains claimable after freeing space and XP room");
        locked.getInventory().setItem(0,new ItemStack(Items.DIAMOND,63));for(int i=1;i<36;i++)locked.getInventory().setItem(i,new ItemStack(Items.COBBLESTONE,64));s.xp(locked,0);
        claim.addProperty("xp",1);items=new com.google.gson.JsonArray();items.add(ItemStack.CODEC.encodeStart(s.server.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE),new ItemStack(Items.DIAMOND,64)).getOrThrow());claim.add("items",items);Files.writeString(ledger,claimRoot.toString());house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        s.check(call(house,"claim",locked)==null&&s.xp(locked)==1&&locked.getInventory().getItem(0).getCount()==63&&((ItemStack)((List<?>)call(house,"claimItems",locked.getUUID())).getFirst()).getCount()==64,"Failed partial stack simulation is discarded while a separate XP claim commits");
    }
    static void failureChecks(ServerChecks s,Class<?> type,long now)throws Exception{
        Path dir=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/auction-write-failure-"+UUID.randomUUID());
        Object house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        Files.createDirectory(dir.resolve("dingus-auctions.json")); // Exact ledger path is unwritable as a regular file.
        ServerPlayer p=s.player("AuctionNoWrite");s.reset(p);p.getInventory().setItem(0,new ItemStack(Items.DIAMOND));
        s.check(call(house,"create",p,0,1,1L,1000L,now)!=null&&p.getInventory().getItem(0).is(Items.DIAMOND)&&s.xp(p)==100000,"Failed prepared write never touches inventory or XP");
        s.check(listings(house,now).isEmpty(),"Failed prepared write activates no auction");
    }
    static void restartChecks(ServerChecks s,Class<?> type,ItemStack custom)throws Exception{
        Path data=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data");
        Path dir=data.resolve("auction-restart-check"),probe=data.resolve("auction-restart-probe.json");
        Object house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        if(Files.exists(probe)){
            var previous=com.google.gson.JsonParser.parseString(Files.readString(probe)).getAsJsonObject();
            var profile=new com.mojang.authlib.GameProfile(UUID.fromString(previous.get("seller").getAsString()),previous.get("name").getAsString());
            var saved=s.server.getPlayerList().loadPlayerData(new net.minecraft.server.players.NameAndId(profile)).orElseThrow();
            ServerPlayer restored=s.loadedPlayer(profile,saved);UUID id=UUID.fromString(previous.get("listing").getAsString());
            Object listing=call(house,"find",id);
            s.check(listing!=null&&ItemStack.matches(custom,(ItemStack)call(listing,"item")),"Escrow custom components survive a real server restart");
            s.check(restored.getInventory().getItem(0).isEmpty(),"Real restart preserves native player item removal");
            call(house,"tick",((Number)call(listing,"endsAt")).longValue());
            s.check(((List<?>)call(house,"claimItems",profile.id())).size()==1,"Offline expired item remains claimable after process restart");
            s.check(call(house,"claim",restored)==null&&ItemStack.matches(custom,restored.getInventory().getItem(0)),"Restart claim moves saved escrow exactly once");
            System.out.println("AUCTION_RESTART_PASS");
        }
        ServerPlayer p=s.player("AuctionRestart");s.reset(p);p.getInventory().setItem(0,custom.copy());long now=System.currentTimeMillis();
        s.check(call(house,"create",p,0,1,10L,86400000L,now)==null,"Next process persistence probe posted");
        Object listing=listings(house,now).stream().filter(l->{try{return call(l,"seller").equals(p.getUUID());}catch(Exception e){throw new RuntimeException(e);}}).findFirst().orElseThrow();
        var next=new com.google.gson.JsonObject();next.addProperty("seller",p.getUUID().toString());next.addProperty("name",p.getGameProfile().name());next.addProperty("listing",id(listing).toString());Files.writeString(probe,next.toString());
    }
    static void increaseChecks(ServerChecks s,Class<?> type,long now)throws Exception{
        Path dir=s.server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/auction-increase-"+UUID.randomUUID());
        Object house=type.getConstructor(net.minecraft.server.MinecraftServer.class,Path.class).newInstance(s.server,dir);
        ServerPlayer seller=s.player("IncreaseSeller"),a=s.player("IncreaseBidA"),b=s.player("IncreaseBidB");s.reset(seller);s.reset(a);s.reset(b);
        ServerChecks.stat("ShopAccess","denial",a);s.xp(a,150);seller.getInventory().setItem(0,new ItemStack(Items.DIAMOND));
        s.check(call(house,"create",seller,0,1,100L,1000L,now)==null,"Incremental bid fixture posted");Object l=listings(house,now).getFirst();UUID id=id(l);
        s.check(call(house,"bid",a,id,revision(l),100L,now)==null&&s.xp(a)==50,"Initial bid leaves only enough XP for the increase");
        l=call(house,"find",id);s.check(call(house,"bid",a,id,revision(l),150L,now)==null&&s.xp(a)==0,"Current highest bidder pays only the 50-XP increase");
        l=call(house,"find",id);s.check(((Number)call(l,"bid")).longValue()+s.xp(a)==150&&((Number)call(house,"claimXp",a.getUUID())).longValue()==0,"Own bid increase conserves XP without manufacturing a refund");
        s.check(call(house,"bid",b,id,revision(l),175L,now)==null&&((Number)call(house,"claimXp",a.getUUID())).longValue()==150,"Subsequent outbid refunds the full increased escrow");
        s.check(call(house,"claim",a)==null&&s.xp(a)==150,"Raised bidder recovers exactly the initial balance");
        seller.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);seller.getInventory().setItem(0,new ItemStack(Items.EMERALD));
        s.check(call(house,"create",seller,0,1,1L,1000L,now)!=null&&seller.getInventory().getItem(0).is(Items.EMERALD),"Backend rejects spectator posting without transferring assets");
        seller.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);seller.setHealth(0);
        s.check(call(house,"create",seller,0,1,1L,1000L,now)!=null&&seller.getInventory().getItem(0).is(Items.EMERALD),"Backend rejects dead-player posting without transferring assets");seller.setHealth(20);
    }
}
