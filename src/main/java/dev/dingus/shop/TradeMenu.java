package dev.dingus.shop;
import java.util.*;
import java.util.function.IntConsumer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.*;

/** Separate offer columns, real item tooltips, and one confirmation per participant. */
public final class TradeMenu extends ReadOnlyMenu {
    private final TradeManager manager;
    private final TradeManager.Session session;
    private final Map<Integer,IntConsumer> actions=new HashMap<>();
    private int page;
    private static final int[] OWN={9,10,11,12,18,19,20,21,27,28,29,30,36,37,38,39};
    private static final int[] OTHER={14,15,16,17,23,24,25,26,32,33,34,35,41,42,43,44};
    private TradeMenu(int id,ServerPlayer p,TradeManager.Session session,int page){super(id,p);manager=DingusShop.instance().trades();this.session=session;this.page=page;render();}
    public TradeManager.Session session(){return session;}
    public int page(){return page;}
    public static void open(ServerPlayer p,TradeManager.Session s,int page){p.openMenu(new SimpleMenuProvider((id,inv,player)->new TradeMenu(id,p,s,page),Component.literal("Dingus • Trade")));}
    public static void selector(ServerPlayer p){
        TradeManager.Session s=DingusShop.instance().trades().session(p);
        if(s!=null){s.refreshing=true;try{open(p,s,0);}finally{s.refreshing=false;}}else open(p,null,0);
    }
    private void button(int slot,Item item,String title,IntConsumer action,String...lines){put(slot,icon(item,title,lines));actions.put(slot,action);}
    private void result(String error){if(error!=null)message(owner,error,true);}
    @Override protected void onClick(int slot,int button){
        IntConsumer action=actions.get(slot);if(action!=null){action.accept(button);return;}
        if(session!=null&&slot>=54&&slot<90){
            int inventory=getSlot(slot).getContainerSlot();ItemStack item=owner.getInventory().getItem(inventory);
            if(item.isEmpty())return;
            int offered=session.offers(owner).getOrDefault(inventory,ItemStack.EMPTY).getCount();
            result(manager.offer(owner,inventory,button==0?item.getCount():Math.min(item.getCount(),offered+1)));
        }
    }
    @Override protected void onClose(){if(session!=null&&!session.refreshing&&!session.closed)manager.cancel(owner,"Trade cancelled. All offered items and XP stayed with their owners.");}
    private void refreshPage(int next){
        if(session==null){open(owner,null,next);return;}
        session.refreshing=true;try{open(owner,session,next);}finally{session.refreshing=false;}
    }
    private void render(){
        clear();frame();
        if(session==null){selectorView();return;}
        ServerPlayer partner=session.partner(owner);
        put(2,icon(Items.CHEST,"YOUR OFFER",owner.getName().getString(),"Click your inventory to offer items.","Left: whole stack • right: one more"));
        put(6,icon(Items.ENDER_CHEST,partner.getName().getString()+"’S OFFER","Review their items and XP before confirming."));
        put(3,icon(Items.EXPERIENCE_BOTTLE,number(session.offeredXp(owner))+" XP offered","Your balance: "+number(Experience.points(owner))+" XP"));
        put(5,icon(Items.EXPERIENCE_BOTTLE,number(session.offeredXp(partner))+" XP from partner","Partner confirmed: "+(session.confirmed(partner)?"YES":"waiting")));
        for(int slot:new int[]{4,13,22,31,40})put(slot,icon(Items.STAINED_GLASS_PANE.black()," "));
        List<Map.Entry<Integer,ItemStack>> own=new ArrayList<>(session.offers(owner).entrySet()),other=new ArrayList<>(session.offers(partner).entrySet());
        int pages=Math.max(1,(Math.max(own.size(),other.size())+15)/16);page=Math.max(0,Math.min(page,pages-1));
        for(int i=0;i<16;i++){
            int index=page*16+i;
            if(index<own.size()){
                var e=own.get(index);ItemStack item=e.getValue();int inventory=e.getKey();
                put(OWN[i],icon(item,item.getHoverName(),"You offer "+item.getCount()+" items","Left: remove offer • right: offer one less"));
                actions.put(OWN[i],button->result(manager.offer(owner,inventory,button==0?0:item.getCount()-1)));
            }
            if(index<other.size()){ItemStack item=other.get(index).getValue();put(OTHER[i],icon(item,item.getHoverName(),"Partner offers "+item.getCount()+" items","You cannot edit their offer."));}
        }
        if(page>0)button(45,Items.ARROW,"Previous offer page",b->refreshPage(page-1));
        if(page+1<pages)button(46,Items.ARROW,"Next offer page",b->refreshPage(page+1));
        button(47,Items.EXPERIENCE_BOTTLE,"Adjust XP by 100",b->adjust(b==0?100:-100),"Left: add 100 • right: subtract 100","Precise amount: /trade xp <points>");
        button(48,Items.EXPERIENCE_BOTTLE,"Adjust XP by 550",b->adjust(b==0?550:-550),"Left: add 550 • right: subtract 550","550 XP = 20 levels from zero");
        button(49,session.confirmed(owner)?Items.STAINED_GLASS_PANE.lime():Items.EMERALD,session.confirmed(owner)?"CONFIRMED • waiting":"CONFIRM THIS EXCHANGE",b->result(manager.confirm(owner)),"Both players must confirm.","Editing any offer clears both confirmations.","Partner: "+(session.confirmed(partner)?"confirmed":"waiting"));
        button(50,Items.PAPER,"Clear XP offer",b->result(manager.setXp(owner,0)));
        button(51,Items.PAPER,"Offer all your XP",b->result(manager.setXp(owner,Experience.points(owner))),"Your whole current XP balance.");
        put(52,icon(Items.BOOK,"Offer page "+(page+1)+" / "+pages,"Items stay in your inventory until completion.","Closing either menu cancels the exchange."));
        button(53,Items.BARRIER,"CANCEL TRADE",b->manager.cancel(owner,"Trade cancelled. Nothing was transferred."));
        broadcastChanges();
    }
    private void adjust(long delta){result(manager.setXp(owner,Math.max(0,Math.min(Experience.points(owner),session.offeredXp(owner)+delta))));}
    private void selectorView(){
        List<ServerPlayer> online=owner.level().getServer().getPlayerList().getPlayers().stream().filter(p->p!=owner&&p.isAlive()&&!p.isSpectator()).sorted(Comparator.comparing(p->p.getName().getString())).toList();
        int pages=Math.max(1,(online.size()+27)/28);page=Math.max(0,Math.min(page,pages-1));
        int[] cells={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
        for(int i=0;i<28&&page*28+i<online.size();i++){
            ServerPlayer p=online.get(page*28+i);boolean request=manager.pending(p,owner);
            button(cells[i],request?Items.EMERALD:Items.PLAYER_HEAD,p.getName().getString(),b->{String error=request?(b==0?manager.accept(owner,p):manager.decline(owner,p)):manager.request(owner,p);result(error);if(error==null&&manager.session(owner)==null)owner.closeContainer();},request?"Incoming request • left click: accept":"Click to request an item and XP trade",request?"Right click: decline":"Requests expire after 60 seconds");
        }
        if(online.isEmpty())put(22,icon(Items.PAPER,"No other players online","Try again when a friend joins."));
        if(page>0)button(47,Items.ARROW,"Previous players",b->refreshPage(page-1));
        if(page+1<pages)button(51,Items.ARROW,"Next players",b->refreshPage(page+1));
        button(45,Items.BOOK,"Trade help",b->message(owner,"Click a player to request a trade. Incoming requests appear as emeralds. After acceptance, offer items and XP, then both confirm.",false));
        button(53,Items.BARRIER,"Close",b->owner.closeContainer());balance();broadcastChanges();
    }
}
