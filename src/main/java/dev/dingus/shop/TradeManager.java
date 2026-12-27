package dev.dingus.shop;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Offers reference owned items. There is no escrow to lose on close, death or restart. */
public final class TradeManager {
    private record Request(ServerPlayer from,ServerPlayer to,long expires){}
    private record Approval(List<ItemStack> inventory,long xp){}
    public static final class Session {
        final ServerPlayer a,b;
        final long expires;
        final LinkedHashMap<Integer,ItemStack> aItems=new LinkedHashMap<>(),bItems=new LinkedHashMap<>();
        long aXp,bXp;
        Approval aApproval,bApproval;
        boolean refreshing,closed;
        Session(ServerPlayer a,ServerPlayer b){this.a=a;this.b=b;expires=System.currentTimeMillis()+300_000;}
        public ServerPlayer partner(ServerPlayer p){return p==a?b:a;}
        public boolean confirmed(ServerPlayer p){return p==a?aApproval!=null:bApproval!=null;}
        public long offeredXp(ServerPlayer p){return p==a?aXp:bXp;}
        public Map<Integer,ItemStack> offers(ServerPlayer p){
            LinkedHashMap<Integer,ItemStack> result=new LinkedHashMap<>();
            mine(p).forEach((slot,item)->result.put(slot,item.copy()));return Collections.unmodifiableMap(result);
        }
        private LinkedHashMap<Integer,ItemStack> mine(ServerPlayer p){return p==a?aItems:bItems;}
        private void clearApproval(){aApproval=null;bApproval=null;}
    }
    private final MinecraftServer server;
    private final Map<UUID,Session> sessions=new HashMap<>();
    private final Map<UUID,Request> requests=new HashMap<>();
    public TradeManager(MinecraftServer server){this.server=server;}
    public Session session(ServerPlayer p){return sessions.get(p.getUUID());}
    private boolean eligible(ServerPlayer p){return p!=null&&server.getPlayerList().getPlayer(p.getUUID())==p&&p.isAlive()&&!p.isSpectator();}
    public boolean pending(ServerPlayer from,ServerPlayer to){Request r=requests.get(from.getUUID());return r!=null&&r.to==to&&r.expires>=System.currentTimeMillis();}
    public String request(ServerPlayer from,ServerPlayer to){
        if(from==to)return "You cannot trade with yourself.";
        if(!eligible(from)||!eligible(to))return "Both players must be online and alive.";
        if(session(from)!=null||session(to)!=null)return "One of you is already trading.";
        if(!from.containerMenu.getCarried().isEmpty()||!to.containerMenu.getCarried().isEmpty())return "Put the item on your cursor into your inventory first.";
        if(requests.containsKey(from.getUUID()))return "You already have a pending request. Use /trade cancel to replace it.";
        if(requests.values().stream().filter(r->r.to==to).count()>=8)return "That player has too many pending requests.";
        requests.put(from.getUUID(),new Request(from,to,System.currentTimeMillis()+60_000));
        ReadOnlyMenu.message(to,from.getName().getString()+" wants to trade. Use /trade accept "+from.getName().getString()+" or open /trade. Request expires in 60 seconds.",false);
        ReadOnlyMenu.message(from,"Trade request sent to "+to.getName().getString()+". Waiting for acceptance.",false);
        return null;
    }
    public String accept(ServerPlayer to,ServerPlayer from){
        Request r=requests.get(from.getUUID());
        if(r==null||r.to!=to||r.expires<System.currentTimeMillis())return "No current request from that player.";
        if(!eligible(from)||!eligible(to))return "Both players must be online and alive.";
        if(session(from)!=null||session(to)!=null)return "One of you is already trading.";
        if(!from.containerMenu.getCarried().isEmpty()||!to.containerMenu.getCarried().isEmpty())return "Put the item on your cursor away first.";
        requests.entrySet().removeIf(e->e.getValue().from==from||e.getValue().to==from||e.getValue().from==to||e.getValue().to==to);
        Session s=new Session(from,to);sessions.put(from.getUUID(),s);sessions.put(to.getUUID(),s);refresh(s);return null;
    }
    public String decline(ServerPlayer to,ServerPlayer from){
        Request r=requests.get(from.getUUID());if(r==null||r.to!=to)return "No request from that player.";
        requests.remove(from.getUUID());ReadOnlyMenu.message(from,to.getName().getString()+" declined your trade request.",true);return null;
    }
    public String offer(ServerPlayer p,int slot,int count){
        Session s=session(p);if(s==null)return "You are not in a trade.";
        if(slot<0||slot>=36||count<0)return "Choose an owned inventory item.";
        if(count==0){s.mine(p).remove(slot);changed(s);return null;}
        ItemStack item=p.getInventory().getItem(slot);
        if(item.isEmpty()||count>item.getCount())return "You do not own that quantity.";
        s.mine(p).put(slot,item.copyWithCount(count));changed(s);return null;
    }
    public String setXp(ServerPlayer p,long amount){
        Session s=session(p);if(s==null)return "You are not in a trade.";
        if(amount<0||amount>XpMath.MAX_POINTS||amount>Experience.points(p))return "Offer a whole XP amount that you currently own.";
        if(p==s.a)s.aXp=amount;else s.bXp=amount;
        changed(s);return null;
    }
    private void changed(Session s){s.clearApproval();refresh(s);}
    private boolean offeredItemsValid(ServerPlayer p,Map<Integer,ItemStack> offers){
        for(var e:offers.entrySet()){
            ItemStack current=p.getInventory().getItem(e.getKey()),expected=e.getValue();
            if(current.getCount()<expected.getCount()||!ItemStack.isSameItemSameComponents(current,expected))return false;
        }
        return true;
    }
    private boolean approvalValid(ServerPlayer p,Approval a){return a==null||(a.xp==Experience.points(p)&&InventoryOps.same(a.inventory,InventoryOps.snapshot(p)));}
    private String validate(Session s){
        if(!eligible(s.a)||!eligible(s.b)||s.closed){cancel(s.a,"Trade cancelled because a player is unavailable.");return "A player is unavailable.";}
        if(!offeredItemsValid(s.a,s.aItems)||!offeredItemsValid(s.b,s.bItems)||s.aXp>Experience.points(s.a)||s.bXp>Experience.points(s.b)){
            cancel(s.a,"Offered items or XP changed. Nothing was transferred.");return "Offered items or XP changed. Start a new trade.";
        }
        if(!approvalValid(s.a,s.aApproval)||!approvalValid(s.b,s.bApproval)){
            changed(s);return "Inventory or XP changed. Both players must confirm again.";
        }
        return null;
    }
    public String confirm(ServerPlayer p){
        Session s=session(p);if(s==null)return "You are not in a trade.";
        String error=validate(s);if(error!=null)return error;
        if(s.aItems.isEmpty()&&s.bItems.isEmpty()&&s.aXp==0&&s.bXp==0)return "Add items or XP before confirming.";
        if(s.confirmed(p))return "You already confirmed. Waiting for the other player.";
        Approval approval=new Approval(InventoryOps.snapshot(p),Experience.points(p));
        if(p==s.a)s.aApproval=approval;else s.bApproval=approval;
        if(s.aApproval==null||s.bApproval==null){refresh(s);return null;}
        List<ItemStack> a=InventoryOps.snapshot(s.a),b=InventoryOps.snapshot(s.b);
        for(var item:s.aItems.entrySet())a.get(item.getKey()).shrink(item.getValue().getCount());
        for(var item:s.bItems.entrySet())b.get(item.getKey()).shrink(item.getValue().getCount());
        for(ItemStack item:s.bItems.values())if(!InventoryOps.add(a,item,item.getCount())){changed(s);return "Your inventory has no room. Both players must confirm again after making space.";}
        for(ItemStack item:s.aItems.values())if(!InventoryOps.add(b,item,item.getCount())){changed(s);return "The other inventory has no room. Both players must confirm again after making space.";}
        long aXp=Experience.points(s.a)-s.aXp+s.bXp,bXp=Experience.points(s.b)-s.bXp+s.aXp;
        if(aXp>XpMath.MAX_POINTS||bXp>XpMath.MAX_POINTS){changed(s);return "A receiving XP balance would be too high.";}
        // All failure-prone validation precedes this server-thread commit. No packets during writes.
        InventoryOps.write(s.a,a);InventoryOps.write(s.b,b);Experience.set(s.a,aXp);Experience.set(s.b,bXp);
        end(s);InventoryOps.sync(s.a);InventoryOps.sync(s.b);
        ReadOnlyMenu.message(s.a,"Trade complete. Your items and XP have been exchanged.",false);
        ReadOnlyMenu.message(s.b,"Trade complete. Your items and XP have been exchanged.",false);
        return null;
    }
    private void refresh(Session s){
        if(s.closed)return;s.refreshing=true;
        try{int aPage=s.a.containerMenu instanceof TradeMenu m?m.page():0;int bPage=s.b.containerMenu instanceof TradeMenu m?m.page():0;TradeMenu.open(s.a,s,aPage);TradeMenu.open(s.b,s,bPage);}
        finally{s.refreshing=false;}
    }
    private void end(Session s){
        s.closed=true;sessions.remove(s.a.getUUID());sessions.remove(s.b.getUUID());
        if(s.a.containerMenu instanceof TradeMenu m&&m.session()==s)s.a.closeContainer();
        if(s.b.containerMenu instanceof TradeMenu m&&m.session()==s)s.b.closeContainer();
    }
    public void cancel(ServerPlayer p,String reason){
        requests.entrySet().removeIf(e->e.getValue().from==p||e.getValue().to==p);
        Session s=session(p);if(s==null)return;end(s);
        ReadOnlyMenu.message(s.a,reason,false);ReadOnlyMenu.message(s.b,reason,false);
    }
    public void tick(long now){
        requests.entrySet().removeIf(e->e.getValue().expires<now||!eligible(e.getValue().from)||!eligible(e.getValue().to));
        for(Session s:new HashSet<>(sessions.values())){
            if(now>s.expires){cancel(s.a,"Trade timed out. Nothing was transferred.");continue;}
            validate(s);
        }
    }
    public void cancelAll(){for(Session s:new HashSet<>(sessions.values()))cancel(s.a,"Server stopping. Trade cancelled without transferring items or XP.");requests.clear();}
}
