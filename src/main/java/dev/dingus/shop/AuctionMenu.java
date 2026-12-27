package dev.dingus.shop;
import java.util.*;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.action.*;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.*;

/** Vanilla auction screens only review drafts; explicit confirmation performs the transfer. */
public final class AuctionMenu extends ReadOnlyMenu {
    private enum View {BROWSE,MINE,SELL,CREATE,BID,CLAIMS}
    private record Draft(int slot,ItemStack item,int count,long minimum,long duration,long expires){
        Draft{item=item.copy();}
    }
    private static final Map<UUID,Draft> DRAFTS=new HashMap<>();
    private static final int[] CELLS={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private View view=View.BROWSE;
    private int page;
    private String query="";
    private UUID auction;
    private Draft draft;
    private long bid,quotedXp;
    private AuctionHouse.Listing quote;
    private boolean submitted;
    private final Map<Integer,Runnable> actions=new HashMap<>();
    private final AuctionHouse house;
    private AuctionMenu(int id,ServerPlayer p){super(id,p);house=DingusShop.instance().auctions();}
    private static String allowed(ServerPlayer p,boolean claims){
        if(!p.isAlive()||p.isSpectator())return "You must be alive in survival to use auctions.";
        return claims?null:ShopAccess.denial(p);
    }
    public static void open(ServerPlayer p){open(p,View.BROWSE,"",null,null,0,0);}
    public static void search(ServerPlayer p,String query){open(p,View.BROWSE,query,null,null,0,0);}
    public static void mine(ServerPlayer p){open(p,View.MINE,"",null,null,0,0);}
    public static void claims(ServerPlayer p){open(p,View.CLAIMS,"",null,null,0,0);}
    private static void open(ServerPlayer p,View v,String query,UUID id,Draft draft,long bid,int page){
        String error=allowed(p,v==View.CLAIMS);if(error!=null){message(p,error,true);return;}
        p.connection.send(ClientboundClearDialogPacket.INSTANCE);
        p.openMenu(new SimpleMenuProvider((container,inv,player)->{
            AuctionMenu menu=new AuctionMenu(container,p);menu.view=v;menu.query=query;menu.auction=id;
            menu.draft=draft;menu.bid=bid;menu.page=Math.max(0,page);menu.render();return menu;
        },Component.literal("Dingus • Auction Bazaar")));
    }
    private void refresh(){open(owner,view,query,auction,draft,bid,page);}
    private void go(View next){open(owner,next,query,null,null,0,0);}
    public static void forget(ServerPlayer p){DRAFTS.remove(p.getUUID());}
    public static void forgetAll(){DRAFTS.clear();}
    public static void tick(long now){DRAFTS.entrySet().removeIf(e->e.getValue().expires<now);}
    public static long duration(String input){
        if(input==null||!input.matches("[0-9]{1,6}[smhd]"))throw new IllegalArgumentException("Use a duration such as 30m, 2h or 1d (up to 24 hours).");
        long n=Long.parseLong(input.substring(0,input.length()-1));
        long multiplier=switch(input.charAt(input.length()-1)){case 's'->1000L;case 'm'->60000L;case 'h'->3600000L;default->86400000L;};
        long ms=n*multiplier;if(ms<1000||ms>86400000)throw new IllegalArgumentException("Duration must be between 1 second and 24 hours.");return ms;
    }
    public static String heldOffer(ServerPlayer p,long minimum,String duration,int count){
        return prepare(p,p.getInventory().getSelectedSlot(),count,minimum,duration);
    }
    private static String prepare(ServerPlayer p,int slot,int count,long minimum,String duration){
        String locked=allowed(p,false);if(locked!=null)return locked;
        if(slot<0||slot>=36)return "Choose a real inventory item.";
        ItemStack item=p.getInventory().getItem(slot);
        if(item.isEmpty()||count<1||count>item.getCount())return "Choose a quantity of an item you currently own.";
        if(minimum<1||minimum>XpMath.MAX_POINTS)return "Starting bid must be a positive whole XP amount.";
        long time;try{time=duration(duration);}catch(IllegalArgumentException e){return e.getMessage();}
        Draft draft=new Draft(slot,item,count,minimum,time,System.currentTimeMillis()+300000);
        DRAFTS.put(p.getUUID(),draft);open(p,View.CREATE,"",null,draft,0,0);return null;
    }
    public static String configure(ServerPlayer p,int count,long minimum,String duration){
        Draft old=DRAFTS.get(p.getUUID());if(old==null||old.expires<System.currentTimeMillis())return "Listing draft expired. Choose the item again.";
        ItemStack current=p.getInventory().getItem(old.slot);
        if(!ItemStack.isSameItemSameComponents(current,old.item))return "That inventory item changed. Choose it again before listing.";
        return prepare(p,old.slot,count,minimum,duration);
    }
    public static String bidPreview(ServerPlayer p,String id,long amount){
        String locked=allowed(p,false);if(locked!=null)return locked;
        UUID uuid;try{uuid=UUID.fromString(id);}catch(IllegalArgumentException e){return "Invalid auction ID.";}
        AuctionHouse.Listing listing=DingusShop.instance().auctions().find(uuid);
        if(listing==null||listing.endsAt()<=System.currentTimeMillis())return "That auction has ended.";
        if(listing.seller().equals(p.getUUID()))return "You cannot bid on your own auction.";
        long minimum=listing.bidder()==null?listing.minimum():listing.bid()+1;
        if(amount<minimum||amount>XpMath.MAX_POINTS)return "Bid at least "+number(minimum)+" XP.";
        open(p,View.BID,"",uuid,null,amount,0);return null;
    }
    private void action(int slot,ItemStack icon,Runnable callback){put(slot,icon);actions.put(slot,callback);}
    private void button(int slot,Item item,String title,Runnable callback,String...lore){action(slot,icon(item,title,lore),callback);}
    @Override protected void onClick(int slot,int button){if(!submitted){Runnable run=actions.get(slot);if(run!=null)run.run();}}
    private static String remaining(long millis){long s=Math.max(0,millis)/1000;return s/3600+"h "+s/60%60+"m "+s%60+"s";}
    private void render(){
        clear();frame();actions.clear();balance();
        button(45,Items.COMPASS,"Browse auctions",()->go(View.BROWSE));
        button(46,Items.PAPER,"My auctions",()->go(View.MINE));
        button(48,Items.GOLD_INGOT,"Create auction",()->go(View.SELL),"Choose an inventory item.","No listing fee • up to 24 hours");
        button(50,Items.HOPPER,"Claim items / XP",()->go(View.CLAIMS),"Refunds, winning items and proceeds stay here.","Claims survive logout and server restart.");
        button(53,Items.BARRIER,"Close",owner::closeContainer);
        long now=System.currentTimeMillis();
        switch(view){
            case BROWSE,MINE->{
                List<AuctionHouse.Listing> listings=house.listings(now).stream().filter(l->(view!=View.MINE||l.seller().equals(owner.getUUID()))&&(query.isEmpty()||l.item().getHoverName().getString().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))))
                    .sorted(Comparator.comparingLong(AuctionHouse.Listing::endsAt).thenComparing(l->l.id().toString())).toList();
                int pages=Math.max(1,(listings.size()+27)/28);page=Math.min(page,pages-1);
                for(int i=0;i<28&&page*28+i<listings.size();i++){
                    var listing=listings.get(page*28+i);ItemStack item=listing.item();long price=listing.bidder()==null?listing.minimum():listing.bid();
                    action(CELLS[i],icon(item,item.getHoverName(),"Quantity: "+item.getCount()+" items • seller: "+listing.sellerName(),(listing.bidder()==null?"Starting bid: ":"Highest bid: ")+number(price)+" XP",levels(price),"Ends in "+remaining(listing.endsAt()-now),"Click to review • auction: "+listing.id()),()->{
                        auction=listing.id();bid=listing.bidder()==null?listing.minimum():listing.bid()+1;view=View.BID;refresh();
                    });
                }
                if(listings.isEmpty())put(22,icon(Items.PAPER,"No auctions yet","Create one from your inventory."));
                if(page>0)button(47,Items.ARROW,"Previous page",()->{page--;refresh();});
                if(page+1<pages)button(51,Items.ARROW,"Next page",()->{page++;refresh();});
                put(4,icon(Items.CLOCK,(view==View.MINE?"My auctions":"Player auction bazaar"),"Page "+(page+1)+" / "+pages,"Search: /auction search <item name>","Bid with XP points • seller receives the full winning bid"));
            }
            case SELL->{
                for(int i=0;i<36;i++){
                    ItemStack item=owner.getInventory().getItem(i);if(item.isEmpty())continue;int slot=i;
                    action(9+i,icon(item,item.getHoverName(),"Owned: "+item.getCount()+" items","Click to choose quantity, price and duration."),()->{
                        String error=prepare(owner,slot,item.getCount(),100,"1h");if(error!=null)message(owner,error,true);
                    });
                }
                put(4,icon(Items.CHEST,"Choose an item to auction","Your real items stay owned until you confirm.","Maximum 5 active auctions per player."));
            }
            case CREATE->createDetails(now);
            case BID->bidDetails(now);
            case CLAIMS->{
                List<ItemStack> items=house.claimItems(owner.getUUID());long xp=house.claimXp(owner.getUUID());
                int pages=Math.max(1,(items.size()+27)/28);page=Math.min(page,pages-1);
                for(int i=0;i<28&&page*28+i<items.size();i++){ItemStack item=items.get(page*28+i);put(CELLS[i],icon(item,item.getHoverName(),"Claim quantity: "+item.getCount(),"Click Claim available to collect."));}
                put(4,icon(Items.EXPERIENCE_BOTTLE,"Claimable XP: "+number(xp),levels(xp),"Includes outbid refunds and completed sale proceeds."));
                button(52,Items.EMERALD,"Claim available",()->{
                    submitted=true;String error=house.claim(owner);message(owner,error==null?"Available auction items and XP claimed. Any remainder stays safe here.":error,error!=null);submitted=false;refresh();
                },"Full inventories and XP limits leave unclaimed assets here.");
                if(page>0)button(47,Items.ARROW,"Previous claims",()->{page--;refresh();});
                if(page+1<pages)button(51,Items.ARROW,"Next claims",()->{page++;refresh();});
                if(items.isEmpty()&&xp==0)put(22,icon(Items.PAPER,"Nothing to claim yet"));
            }
        }
        broadcastChanges();
    }
    private void createDetails(long now){
        if(draft==null||draft.expires<now){put(22,icon(Items.BARRIER,"Draft expired","Choose your inventory item again."));return;}
        put(22,icon(draft.item.copyWithCount(draft.count),Component.literal(draft.count+" items • "+draft.item.getHoverName().getString()),
            "Starting bid: "+number(draft.minimum)+" XP",levels(draft.minimum),"Duration: "+remaining(draft.duration),"Your item is held safely after confirmation."));
        button(30,Items.NAME_TAG,"Set quantity / price / duration",()->showForm(listingDialog()),"Type an exact quantity, XP price and duration.");
        button(31,Items.EMERALD,"CONFIRM AUCTION • "+draft.count+" items",()->{
            ItemStack current=owner.getInventory().getItem(draft.slot);
            if(!ItemStack.isSameItemSameComponents(current,draft.item)||current.getCount()<draft.count){message(owner,"Your selected item changed. Choose it again.",true);go(View.SELL);return;}
            submitted=true;String error=house.create(owner,draft.slot,draft.count,draft.minimum,draft.duration,System.currentTimeMillis());
            if(error!=null){submitted=false;message(owner,error,true);refresh();return;}
            DRAFTS.remove(owner.getUUID());message(owner,"Auction created. Your item is held until a sale or return. Use /auction mine to view it.",false);owner.closeContainer();
        },"Quantity: "+draft.count+" items","Starting XP bid: "+number(draft.minimum),"Listing costs 0 XP; your balance stays "+number(Experience.points(owner))+" XP.",levels(Experience.points(owner)));
    }
    private void bidDetails(long now){
        quote=house.find(auction);
        if(quote==null||quote.endsAt()<=now){put(22,icon(Items.CLOCK,"Auction ended","Check claims for winning items, refunds or proceeds."));return;}
        long minimum=quote.bidder()==null?quote.minimum():quote.bid()+1;
        bid=Math.max(bid,minimum);quotedXp=Experience.points(owner);
        long debit=quote.bidder()!=null&&quote.bidder().equals(owner.getUUID())?bid-quote.bid():bid;
        long after=quotedXp-debit;
        put(22,icon(quote.item(),quote.item().getHoverName(),"Quantity: "+quote.item().getCount()+" items","Seller: "+quote.sellerName(),"Ends in "+remaining(quote.endsAt()-now),"Highest bidder: "+(quote.bidderName()==null?"none":quote.bidderName()),"Bid: "+number(bid)+" XP • "+levels(bid)));
        if(quote.seller().equals(owner.getUUID())){
            button(31,Items.BARRIER,"Cancel unsold auction",()->{
                submitted=true;String error=house.cancel(owner,auction,System.currentTimeMillis());
                if(error!=null){message(owner,error,true);submitted=false;refresh();return;}
                message(owner,"Auction cancelled. Collect your returned item in claims.",false);go(View.CLAIMS);
            },quote.bidder()==null?"Returns your item to claims.":"An auction with bids cannot be cancelled.");return;
        }
        button(30,Items.NAME_TAG,"Set exact XP bid",()->showForm(bidDialog()),"Minimum next bid: "+number(minimum)+" XP");
        put(49,icon(Items.EXPERIENCE_BOTTLE,after<0?"Need "+number(-after)+" more XP":"After bid: "+number(after)+" XP",after<0?"Bid exceeds your spendable balance.":levels(after),"Your escrow is refunded if another player outbids you."));
        button(31,Items.EMERALD,"CONFIRM BID • "+number(bid)+" XP",()->{
            if(Experience.points(owner)!=quotedXp){message(owner,"Your XP changed. Review the updated bid balance.",true);refresh();return;}
            submitted=true;String error=house.bid(owner,auction,quote.revision(),bid,System.currentTimeMillis());
            if(error!=null){message(owner,error,true);submitted=false;refresh();return;}
            message(owner,"Bid placed: "+number(bid)+" XP. Your bid is held until outbid or auction completion.",false);owner.closeContainer();
        },"Quantity: "+quote.item().getCount()+" items","Escrow now: "+number(debit)+" XP • "+levels(debit),after<0?"Insufficient XP":"After bid: "+number(after)+" XP • "+levels(after),"Click once to confirm.");
    }
    public Dialog listingDialog(){
        var inputs=List.of(new Input("count",new TextInput(200,Component.literal("Number of items"),true,Integer.toString(draft.count),4,Optional.empty())),
            new Input("xp",new TextInput(200,Component.literal("Starting bid (XP points)"),true,Long.toString(draft.minimum),10,Optional.empty())),
            new Input("duration",new TextInput(200,Component.literal("Duration: 30m, 2h, 1d"),true,(draft.duration/1000)+"s",8,Optional.empty())));
        return form("Create auction",inputs,"auction configure $(count) $(xp) $(duration)","auction configure "+draft.count+" "+draft.minimum+" "+draft.duration/1000+"s","Apply returns to a fresh review. Nothing is listed until you confirm.");
    }
    public Dialog bidDialog(){return form("Set XP bid",List.of(new Input("xp",new TextInput(200,Component.literal("Your full bid (XP points)"),true,Long.toString(bid),10,Optional.empty()))),
        "auction bid "+com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(auction.toString())+" $(xp)","auction bid "+com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(auction.toString())+" "+bid,"Bid applies to the entire listed quantity. Apply returns to confirmation.");}
    private static Dialog form(String title,List<Input> inputs,String submit,String back,String help){
        var common=new CommonDialogData(Component.literal(title),Optional.empty(),true,false,DialogAction.CLOSE,List.of(new PlainMessage(Component.literal(help),300)),inputs);
        var template=ParsedTemplate.CODEC.parse(JsonOps.INSTANCE,new JsonPrimitive(submit)).getOrThrow();
        return new ConfirmationDialog(common,new ActionButton(new CommonButtonData(Component.literal("Review"),150),Optional.of(new CommandTemplate(template))),new ActionButton(new CommonButtonData(Component.literal("Back"),150),Optional.of(new StaticAction(new ClickEvent.RunCommand(back)))));
    }
    private void showForm(Dialog form){owner.closeContainer();owner.openDialog(Holder.direct(form));}
}
