package dev.dingus.shop;

import com.google.gson.*;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import dev.dingus.shop.mixin.NativePlayerSaveAccessor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

/** World-scoped escrow. A durable prepared record precedes every player mutation. */
public final class AuctionHouse {
    private static final String MARKER_ID="dingus_xp_shop:auction_transaction";
    private static final AttachmentType<String> MARKER=AttachmentRegistry.create(
        Identifier.parse(MARKER_ID),builder->builder.persistent(Codec.STRING).copyOnDeath());
    private static final int MAX_FILE_BYTES=32*1024*1024, MAX_ITEM_BYTES=1024*1024;
    private static final String PAUSED="Auctions paused after a storage error. Assets remain recorded; contact the server owner.";
    private final MinecraftServer server;
    private final Path file;
    private State state=new State();
    private boolean paused;

    public static void initialize(){} // Force registration before loading player saves.
    public record Listing(UUID id,UUID seller,String sellerName,ItemStack item,long minimum,long endsAt,
                          UUID bidder,String bidderName,long bid,long revision){
        public Listing{item=item.copy();}
        @Override public ItemStack item(){return item.copy();}
    }
    private static final class Claim {
        long xp;
        final List<ItemStack> items=new ArrayList<>();
        Claim copy(){Claim c=new Claim();c.xp=xp;for(ItemStack i:items)c.items.add(i.copy());return c;}
    }
    private static final class State {
        final Map<UUID,Listing> listings=new LinkedHashMap<>();
        final Map<UUID,Claim> claims=new LinkedHashMap<>();
        State copy(){State s=new State();s.listings.putAll(listings);claims.forEach((id,c)->s.claims.put(id,c.copy()));return s;}
        Claim claim(UUID id){return claims.computeIfAbsent(id,k->new Claim());}
    }

    public AuctionHouse(MinecraftServer server,Path directory)throws IOException{
        this.server=server;file=directory.resolve("dingus-auctions.json");Files.createDirectories(directory);
        if(Files.exists(file)){
            try{
                JsonObject root=readJson(file);if(integer(root,"version",1,1)!=1)throw new IOException("Unsupported auction ledger version");
                state=decodeState(object(root,"state"));
                if(root.has("prepared")){
                    JsonObject op=object(root,"prepared");String transaction=uuid(op,"transaction").toString();
                    UUID player=uuid(op,"player");String name=string(op,"name",256);State after=decodeState(object(op,"after"));
                    // Load raw offline player data, never construct or register a fake player.
                    Optional<CompoundTag> saved=offlinePlayerData(player,name);
                    if(saved.isPresent()&&transaction.equals(marker(saved.get())))state=after;
                    persist(state,null);
                }
            }catch(Exception e){throw new IOException("Auction ledger could not be recovered safely: "+file,e);}
        }
    }

    public List<Listing> listings(long now){tick(now);return List.copyOf(state.listings.values());}
    public Listing find(UUID id){return state.listings.get(id);}
    public List<ItemStack> claimItems(UUID player){Claim c=state.claims.get(player);return c==null?List.of():c.items.stream().map(ItemStack::copy).toList();}
    public long claimXp(UUID player){Claim c=state.claims.get(player);return c==null?0:c.xp;}

    private String allowed(ServerPlayer p,boolean unlock){
        if(!server.isSameThread())return "Auction operations must run on the server thread.";
        if(paused)return PAUSED;
        if(!p.isAlive()||p.isSpectator())return "Auctions require a living player outside spectator mode.";
        if(DingusShop.instance().trades().session(p)!=null)return "Finish your active trade first.";
        return unlock?ShopAccess.denial(p):null;
    }
    public String create(ServerPlayer p,int slot,int count,long minimum,long duration,long now){
        String error=allowed(p,true);if(error!=null)return error;tick(now);if(paused)return PAUSED;
        if(slot<0||slot>=36||count<1)return "Choose an owned inventory stack and positive item count.";
        ItemStack owned=p.getInventory().getItem(slot);
        if(owned.isEmpty()||count>owned.getCount()||count>owned.getMaxStackSize())return "You do not own that item count.";
        if(minimum<1||minimum>XpMath.MAX_POINTS)return "Minimum bid is outside the supported XP range.";
        if(duration<1000||duration>86400000||now<0||now>Long.MAX_VALUE-duration)return "Duration must be 1 second to 24 hours.";
        try{decodeItem(encodeItem(owned.copyWithCount(count)));}catch(RuntimeException e){return "This item's component data cannot be safely auctioned.";}
        if(state.listings.size()>=1000)return "The auction house is full.";
        if(state.listings.values().stream().filter(l->l.seller().equals(p.getUUID())).count()>=5)return "You already have 5 active listings.";
        State after=state.copy();UUID id=UUID.randomUUID();
        after.listings.put(id,new Listing(id,p.getUUID(),p.getGameProfile().name(),owned.copyWithCount(count),minimum,now+duration,null,"",0,0));
        List<ItemStack> slots=InventoryOps.snapshot(p);slots.get(slot).shrink(count);
        return transact(p,after,slots,Experience.points(p));
    }
    public String bid(ServerPlayer p,UUID id,long expectedRevision,long amount,long now){
        String error=allowed(p,true);if(error!=null)return error;tick(now);if(paused)return PAUSED;
        Listing l=state.listings.get(id);if(l==null||now<0||now>=l.endsAt())return "This auction has ended.";
        if(l.revision()!=expectedRevision)return "This auction changed. Refresh its bid.";
        if(l.seller().equals(p.getUUID()))return "You cannot bid on your own auction.";
        if(amount<l.minimum()||amount<=l.bid()||amount>XpMath.MAX_POINTS)return "Bid must meet the minimum and exceed the current bid.";
        boolean ownBid=p.getUUID().equals(l.bidder());long debit=ownBid?amount-l.bid():amount;
        long balance=Experience.points(p);if(debit>balance)return "You do not have enough XP for that bid.";
        State after=state.copy();
        try{
            if(l.bidder()!=null&&!ownBid)after.claim(l.bidder()).xp=Math.addExact(after.claim(l.bidder()).xp,l.bid());
            after.listings.put(id,new Listing(id,l.seller(),l.sellerName(),l.item(),l.minimum(),l.endsAt(),p.getUUID(),p.getGameProfile().name(),amount,Math.incrementExact(l.revision())));
        }catch(ArithmeticException e){return "Auction accounting capacity reached.";}
        return transact(p,after,InventoryOps.snapshot(p),balance-debit);
    }
    public String cancel(ServerPlayer p,UUID id,long now){
        String error=allowed(p,false);if(error!=null)return error;tick(now);if(paused)return PAUSED;
        Listing l=state.listings.get(id);if(l==null)return "This auction has ended.";
        if(!l.seller().equals(p.getUUID()))return "Only the seller can cancel this auction.";
        if(l.bidder()!=null)return "An auction with a bid cannot be cancelled.";
        State after=state.copy();after.listings.remove(id);after.claim(l.seller()).items.add(l.item());
        return ledgerOnly(after);
    }
    public String claim(ServerPlayer p){
        String error=allowed(p,false);if(error!=null)return error;
        Claim c=state.claims.get(p.getUUID());if(c==null||c.xp==0&&c.items.isEmpty())return "You have no auction claims.";
        List<ItemStack> slots=InventoryOps.snapshot(p);
        List<ItemStack> remaining=new ArrayList<>();boolean receivedItem=false;
        for(ItemStack item:c.items){
            // add may partially change its input on failure; discard that simulation entirely.
            List<ItemStack> trial=slots.stream().map(ItemStack::copy).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            if(InventoryOps.add(trial,item,item.getCount())){slots=trial;receivedItem=true;}else remaining.add(item.copy());
        }
        long balance=Experience.points(p),receivedXp=Math.min(c.xp,XpMath.MAX_POINTS-balance);
        if(!receivedItem&&receivedXp==0)return "Make inventory space or spend XP first. Your claims are retained.";
        State after=state.copy();Claim retained=after.claim(p.getUUID());retained.xp=c.xp-receivedXp;retained.items.clear();retained.items.addAll(remaining);
        if(retained.xp==0&&retained.items.isEmpty())after.claims.remove(p.getUUID());
        return transact(p,after,slots,balance+receivedXp);
    }
    public void tick(long now){
        if(paused||!server.isSameThread()||now<0)return;
        State after=null;
        try{
            for(Listing l:state.listings.values())if(l.endsAt()<=now){
                if(after==null)after=state.copy();after.listings.remove(l.id());
                after.claim(l.bidder()==null?l.seller():l.bidder()).items.add(l.item());
                if(l.bidder()!=null){Claim seller=after.claim(l.seller());seller.xp=Math.addExact(seller.xp,l.bid());}
            }
            if(after!=null)ledgerOnly(after);
        }catch(ArithmeticException e){pause(e);}
    }

    private String ledgerOnly(State after){
        try{persist(after,null);state=after;return null;}catch(Exception e){pause(e);return PAUSED;}
    }
    private String transact(ServerPlayer p,State after,List<ItemStack> inventory,long xp){
        String transaction=UUID.randomUUID().toString();JsonObject prepared=new JsonObject();
        prepared.addProperty("transaction",transaction);prepared.addProperty("player",p.getUUID().toString());prepared.addProperty("name",p.getGameProfile().name());
        try{
            prepared.add("after",encodeState(after));persist(state,prepared);
            InventoryOps.write(p,inventory);Experience.set(p,xp);((AttachmentTarget)p).setAttached(MARKER,transaction);
            ((NativePlayerSaveAccessor)server.getPlayerList()).dingus$auctionPlayerDataStorage().save(p);
            // Native save logs failures instead of throwing. Verify the exact current .dat before committing.
            Path playerFile=server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(p.getUUID()+".dat");
            CompoundTag saved=NbtIo.readCompressed(playerFile,NbtAccounter.uncompressedQuota());
            if(!transaction.equals(marker(saved)))throw new IOException("Player transaction marker did not save");
            forceFile(playerFile);forceDirectory(playerFile.getParent());
            persist(after,null);state=after;InventoryOps.sync(p);return null;
        }catch(Exception e){
            // Never roll back an uncertain save: the prepared record and player marker decide after restart.
            pause(e);InventoryOps.sync(p);return PAUSED;
        }
    }
    private void pause(Exception e){paused=true;System.err.println("Dingus auctions paused; retain ledger for recovery: "+e);}
    private static String marker(CompoundTag tag){return tag.getCompoundOrEmpty("fabric:attachments").getStringOr(MARKER_ID,"");}
    private Optional<CompoundTag> offlinePlayerData(UUID player,String name)throws IOException{
        Path current=server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(player+".dat");
        Path previous=current.resolveSibling(player+".dat_old");
        Path selected=Files.exists(current)?current:Files.exists(previous)?previous:null;
        // Vanilla load swallows read failures and tries .dat_old. An unreadable current save is
        // uncertain, rather than evidence that this transaction never reached disk.
        CompoundTag raw=selected==null?null:NbtIo.readCompressed(selected,NbtAccounter.uncompressedQuota());
        Optional<CompoundTag> loaded=server.getPlayerList().loadPlayerData(new NameAndId(player,name));
        if(raw!=null&&(loaded.isEmpty()||!marker(raw).equals(marker(loaded.get()))))throw new IOException("Uncertain offline auction player save");
        return loaded;
    }

    private JsonObject encodeState(State s){
        JsonObject encoded=new JsonObject();JsonArray listings=new JsonArray();
        for(Listing l:s.listings.values()){
            JsonObject o=new JsonObject();o.addProperty("id",l.id().toString());o.addProperty("seller",l.seller().toString());o.addProperty("sellerName",l.sellerName());o.add("item",encodeItem(l.item()));
            o.addProperty("minimum",l.minimum());o.addProperty("endsAt",l.endsAt());o.addProperty("bid",l.bid());o.addProperty("revision",l.revision());
            if(l.bidder()!=null){o.addProperty("bidder",l.bidder().toString());o.addProperty("bidderName",l.bidderName());}listings.add(o);
        }
        encoded.add("listings",listings);JsonArray claims=new JsonArray();
        s.claims.forEach((id,c)->{JsonObject o=new JsonObject();o.addProperty("player",id.toString());o.addProperty("xp",c.xp);JsonArray items=new JsonArray();c.items.forEach(i->items.add(encodeItem(i)));o.add("items",items);claims.add(o);});
        encoded.add("claims",claims);return encoded;
    }
    private JsonElement encodeItem(ItemStack item){
        JsonElement encoded=ItemStack.CODEC.encodeStart(server.registryAccess().createSerializationContext(JsonOps.INSTANCE),item).getOrThrow();
        if(encoded.toString().getBytes(StandardCharsets.UTF_8).length>MAX_ITEM_BYTES)throw new IllegalArgumentException("Auction item data too large");
        return encoded;
    }
    private ItemStack decodeItem(JsonElement encoded){
        if(encoded==null||encoded.toString().getBytes(StandardCharsets.UTF_8).length>MAX_ITEM_BYTES)throw new IllegalArgumentException("Invalid auction item data");
        if(!encoded.isJsonObject())throw new IllegalArgumentException("Invalid escrow item object");
        if(encoded.getAsJsonObject().has("count"))integer(encoded.getAsJsonObject(),"count",1,Integer.MAX_VALUE);
        ItemStack item=ItemStack.CODEC.parse(server.registryAccess().createSerializationContext(JsonOps.INSTANCE),encoded).getOrThrow();
        if(item.isEmpty()||item.getCount()<1||item.getCount()>item.getMaxStackSize())throw new IllegalArgumentException("Invalid escrow item count");return item;
    }
    private State decodeState(JsonObject encoded){
        State s=new State();JsonArray listings=array(encoded,"listings");if(listings.size()>1000)throw new IllegalArgumentException("Too many auction listings");
        Map<UUID,Integer> sellers=new HashMap<>();
        for(JsonElement element:listings){
            JsonObject o=element.getAsJsonObject();UUID id=uuid(o,"id"),seller=uuid(o,"seller");long minimum=integer(o,"minimum",1,XpMath.MAX_POINTS);
            UUID bidder=o.has("bidder")?uuid(o,"bidder"):null;long bid=integer(o,"bid",0,XpMath.MAX_POINTS);
            if(bidder==null?bid!=0:bid<minimum||seller.equals(bidder))throw new IllegalArgumentException("Invalid auction bid");
            if(sellers.merge(seller,1,Integer::sum)>5)throw new IllegalArgumentException("Seller limit exceeded");
            Listing l=new Listing(id,seller,string(o,"sellerName",256),decodeItem(o.get("item")),minimum,integer(o,"endsAt",0,Long.MAX_VALUE),bidder,bidder==null?"":string(o,"bidderName",256),bid,integer(o,"revision",0,Long.MAX_VALUE));
            if(s.listings.put(id,l)!=null)throw new IllegalArgumentException("Duplicate auction ID");
        }
        for(JsonElement element:array(encoded,"claims")){
            JsonObject o=element.getAsJsonObject();UUID id=uuid(o,"player");Claim c=new Claim();c.xp=integer(o,"xp",0,Long.MAX_VALUE);for(JsonElement item:array(o,"items"))c.items.add(decodeItem(item));
            if(s.claims.put(id,c)!=null)throw new IllegalArgumentException("Duplicate claim owner");
        }return s;
    }
    private void persist(State s,JsonObject prepared)throws IOException{
        JsonObject root=new JsonObject();root.addProperty("version",1);root.add("state",encodeState(s));if(prepared!=null)root.add("prepared",prepared);
        byte[] bytes=root.toString().getBytes(StandardCharsets.UTF_8);if(bytes.length>MAX_FILE_BYTES)throw new IOException("Auction ledger capacity reached");
        Path temp=Files.createTempFile(file.getParent(),"dingus-auctions-",".tmp");
        try{
            try(FileChannel channel=FileChannel.open(temp,StandardOpenOption.WRITE)){ByteBuffer buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining())channel.write(buffer);channel.force(true);}
            if(Files.exists(file)){Path backup=file.resolveSibling(file.getFileName()+".bak");Files.copy(file,backup,StandardCopyOption.REPLACE_EXISTING);forceFile(backup);}
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);forceDirectory(file.getParent());
        }finally{Files.deleteIfExists(temp);}
    }
    private static void forceFile(Path path)throws IOException{try(FileChannel c=FileChannel.open(path,StandardOpenOption.WRITE)){c.force(true);}}
    private static void forceDirectory(Path path)throws IOException{try(FileChannel c=FileChannel.open(path,StandardOpenOption.READ)){c.force(true);}}
    private static JsonObject readJson(Path path)throws IOException{if(Files.size(path)>MAX_FILE_BYTES)throw new IOException("Oversized auction ledger");return JsonParser.parseString(Files.readString(path)).getAsJsonObject();}
    private static JsonObject object(JsonObject o,String key){JsonElement e=o.get(key);if(e==null||!e.isJsonObject())throw new IllegalArgumentException("Missing object: "+key);return e.getAsJsonObject();}
    private static JsonArray array(JsonObject o,String key){JsonElement e=o.get(key);if(e==null||!e.isJsonArray())throw new IllegalArgumentException("Missing array: "+key);return e.getAsJsonArray();}
    private static String string(JsonObject o,String key,int max){JsonElement e=o.get(key);if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isString())throw new IllegalArgumentException("Invalid string: "+key);String v=e.getAsString();if(v.length()>max)throw new IllegalArgumentException("Oversized string: "+key);return v;}
    private static UUID uuid(JsonObject o,String key){String v=string(o,key,36);UUID id=UUID.fromString(v);if(!id.toString().equals(v))throw new IllegalArgumentException("Invalid UUID: "+key);return id;}
    private static long integer(JsonObject o,String key,long min,long max){JsonElement e=o.get(key);if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("Invalid number: "+key);long value=e.getAsBigDecimal().longValueExact();if(value<min||value>max)throw new IllegalArgumentException("Invalid range: "+key);return value;}
}
