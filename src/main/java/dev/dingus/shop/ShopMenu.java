package dev.dingus.shop;
import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.item.*;
import net.minecraft.core.Holder;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.action.*;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonPrimitive;

/** Browsing, buying and selling use the same familiar vanilla chest screen. */
public final class ShopMenu extends ReadOnlyMenu {
    private enum View{HOME,CATEGORIES,BROWSE,SELL,DETAIL,HELP}
    private View view=View.HOME;
    private String category="",search="";
    private int page,amount=1;
    private boolean selling,submitted;
    private Catalogue.Offer selected;
    private final Map<Integer,Runnable> actions=new HashMap<>();
    private final DingusShop mod;
    private static final int[] CELLS={10,11,12,13,14,15,16,19,20,21,22,23,24,25,28,29,30,31,32,33,34,37,38,39,40,41,42,43};
    private ShopMenu(int id,ServerPlayer owner){super(id,owner);mod=DingusShop.instance();render();}
    public static void open(ServerPlayer p){open(p,null,0,"");}
    public static void browse(ServerPlayer p,String category,int page,String search){open(p,category,page,search);}
    private static void open(ServerPlayer p,String cat,int page,String search){
        if(!p.isAlive()||p.isSpectator()){message(p,"You must be alive in survival to shop.",true);return;}
        String locked=ShopAccess.denial(p);if(locked!=null){message(p,locked,true);return;}
        p.openMenu(new SimpleMenuProvider((id,inv,player)->{
            ShopMenu menu=new ShopMenu(id,p);
            if(cat!=null){menu.view=View.BROWSE;menu.category=cat;menu.page=Math.max(0,page);menu.search=search;menu.render();}
            return menu;
        },Component.literal("Dingus • XP Shop")));
    }
    private void action(int slot,ItemStack icon,Runnable run){put(slot,icon);actions.put(slot,run);}
    private void button(int slot,Item item,String title,Runnable run,String...lore){action(slot,icon(item,title,lore),run);}
    private void go(View next){view=next;submitted=false;refresh();}
    /** A new container ID rejects old clicks after products, quantities or prices change. */
    private void refresh(){
        if(view==View.DETAIL)normalizeQuantity();
        owner.openMenu(new SimpleMenuProvider((id,inv,player)->{
            ShopMenu next=new ShopMenu(id,owner);
            next.view=view;next.category=category;next.search=search;next.page=page;
            next.amount=amount;next.selling=selling;next.selected=selected;next.render();return next;
        },title()));
    }
    private Component title(){
        if(view!=View.DETAIL)return Component.literal("Dingus • XP Shop");
        long total=selling?selected.resale(amount):ShopService.purchasePrice(selected,amount);
        return Component.literal((selling?"Sell ":"Buy ")+number(amount)+" • "+number(total)+" XP");
    }
    @Override protected void onClick(int slot,int button){
        if(submitted)return;
        Runnable action=actions.get(slot);if(action!=null){action.run();return;}
        if(view==View.SELL&&slot>=54&&slot<90)selectSale(getSlot(slot).getContainerSlot());
    }
    private void render(){
        clear();frame();actions.clear();balance();
        button(45,Items.COMPASS,"Main menu",()->go(View.HOME));
        button(53,Items.BARRIER,"Close shop",owner::closeContainer);
        switch(view){
            case HOME -> {
                button(20,Items.EMERALD,"BUY ITEMS",()->go(View.CATEGORIES),"Browse hundreds of products.","Fixed XP prices • click to explore");
                button(22,Items.GOLD_INGOT,"SELL ITEMS",()->go(View.SELL),"Earn 50% of the buy price.","Choose an item, then confirm the sale.");
                button(24,Items.BOOK,"HOW IT WORKS",()->go(View.HELP),"XP is your ordinary experience bar.","Trading: /trade <player>");
                var totem=DingusShop.instance().catalogue().find("minecraft:totem_of_undying");
                if(totem!=null)put(31,icon(Items.TOTEM_OF_UNDYING,"Totem = "+number(totem.buyXp())+" XP",levels(totem.buyXp()),"Prices reflect this season’s economy."));
                button(30,Items.CHEST,"AUCTION BAZAAR",()->AuctionMenu.open(owner),"Bid on items sold by other players.","Auctions last up to 24 hours.","Claims remain available after spending your XP.");
                button(47,Items.NAME_TAG,"SEARCH",()->{message(owner,"Search with /shop search <item name>",false);owner.closeContainer();},"Example: /shop search mending");
            }
            case CATEGORIES -> {
                List<String> cats=mod.catalogue().categories();
                for(int i=0;i<Math.min(cats.size(),CELLS.length);i++){
                    String c=cats.get(i);long count=mod.catalogue().offers().stream().filter(o->o.category().equals(c)).count();
                    button(CELLS[i],categoryIcon(c),c,()->{category=c;search="";page=0;go(View.BROWSE);},count+" products","Click to browse");
                }
                button(47,Items.NAME_TAG,"Search all items",()->{message(owner,"Use /shop search <item name>.",false);owner.closeContainer();});
            }
            case BROWSE -> {
                List<Catalogue.Offer> all=mod.catalogue().offers().stream().filter(o->(category.isEmpty()||o.category().equals(category))&&(search.isEmpty()||o.id().toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT).replace(' ','_'))||o.stack().getHoverName().getString().toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT)))).toList();
                int pages=Math.max(1,(all.size()+27)/28);page=Math.min(page,pages-1);
                for(int i=0;i<28&&page*28+i<all.size();i++){
                    Catalogue.Offer o=all.get(page*28+i);
                    action(CELLS[i],icon(o.stack(),o.stack().getHoverName(),"Buy "+o.quantity()+" for "+number(o.buyXp())+" XP",levels(o.buyXp()),"Sell same amount for "+number(o.resale(o.quantity()))+" XP",levels(o.resale(o.quantity())),"Click for quantity and confirmation"),()->{selected=o;amount=o.quantity();selling=false;go(View.DETAIL);});
                }
                if(all.isEmpty())put(22,icon(Items.PAPER,"No matching items","Try a shorter name with /shop search."));
                if(page>0)button(47,Items.ARROW,"Previous page",()->{page--;refresh();});
                if(page+1<pages)button(51,Items.ARROW,"Next page",()->{page++;refresh();});
                put(48,icon(Items.PAPER,(search.isEmpty()?category:"Search: "+search),"Page "+(page+1)+" / "+pages,all.size()+" products"));
            }
            case SELL -> {
                for(int i=0;i<36;i++){
                    ItemStack item=owner.getInventory().getItem(i);if(item.isEmpty())continue;
                    Catalogue.Offer o=mod.catalogue().match(item);int slot=i;
                    action(9+i,icon(item,item.getHoverName(),o==null?"Not sellable: modified, damaged or unlisted":"Sell "+item.getCount()+" items for "+number(o.resale(item.getCount()))+" XP",o==null?"":levels(o.resale(item.getCount())),"Click to review • items stay in your inventory"),()->selectSale(slot));
                }
                put(4,icon(Items.GOLD_INGOT,"Select an item to sell","Sell price = 50%, rounded down.","Empty containers and use undamaged items."));
            }
            case DETAIL -> details();
            case HELP -> {
                put(20,icon(Items.EXPERIENCE_BOTTLE,"Fixed XP prices","20 levels from zero = 550 XP.","Cost stays 550 XP at every player level.","Your levels and progress update naturally."));
                put(22,icon(Items.GOLD_INGOT,"Buying & selling","Review quantities before confirming.","Selling returns 50% of market value.","Full inventories cannot receive purchases."));
                put(24,icon(Items.CHEST,"Player trading","/trade opens the online-player list.","/trade <player> sends a request.","Offer items and XP, then both confirm."));
            }
        }
        broadcastChanges();
    }
    private void selectSale(int slot){
        ItemStack item=owner.getInventory().getItem(slot);Catalogue.Offer o=mod.catalogue().match(item);
        if(o==null){message(owner,"That item cannot be sold. It must match a shop product exactly and be undamaged; empty containers first.",true);return;}
        selected=o;amount=item.getCount();selling=true;go(View.DETAIL);
    }
    public static String quantity(ServerPlayer p,String id,boolean selling,int count){
        String locked=ShopAccess.denial(p);if(locked!=null)return locked;
        DingusShop mod=DingusShop.instance();Catalogue.Offer offer=mod.catalogue().find(id);
        if(offer==null)return "That product is no longer available. Reopen the shop.";
        if(!p.isAlive()||p.isSpectator())return "You must be alive in survival to shop.";
        int max=selling?mod.shop().count(p,offer):2304;
        if(count<1||count>max)return "Choose between 1 and "+number(max)+" items.";
        p.connection.send(ClientboundClearDialogPacket.INSTANCE);
        p.openMenu(new SimpleMenuProvider((container,inv,player)->{
            ShopMenu menu=new ShopMenu(container,p);menu.view=View.DETAIL;menu.selected=offer;
            menu.category=offer.category();menu.amount=count;menu.selling=selling;menu.render();return menu;
        },Component.literal((selling?"Sell ":"Buy ")+number(count)+" • "+number(selling?offer.resale(count):ShopService.purchasePrice(offer,count))+" XP")));
        return null;
    }
    public Dialog quantityDialog(){
        String command="shop quantity "+(selling?"sell":"buy")+" "+com.mojang.brigadier.arguments.StringArgumentType.escapeIfRequired(selected.id())+" ";
        int max=selling?mod.shop().count(owner,selected):2304;
        var common=new CommonDialogData(Component.literal("Set item quantity"),Optional.empty(),true,false,DialogAction.CLOSE,
            List.of(new PlainMessage(Component.literal(selected.stack().getHoverName().getString()+" • 1–"+number(max)+" items. Enter the number of individual items, not stacks. Apply returns to the shop for confirmation."),300)),
            List.of(new Input("quantity",new TextInput(200,Component.literal("Number of items"),true,Integer.toString(amount),4,Optional.empty()))));
        var template=ParsedTemplate.CODEC.parse(JsonOps.INSTANCE,new JsonPrimitive(command+"$(quantity)")).getOrThrow();
        return new ConfirmationDialog(common,
            new ActionButton(new CommonButtonData(Component.literal("Apply quantity"),150),Optional.of(new CommandTemplate(template))),
            new ActionButton(new CommonButtonData(Component.literal("Back"),150),Optional.of(new StaticAction(new net.minecraft.network.chat.ClickEvent.RunCommand(command+amount)))));
    }
    private void normalizeQuantity(){
        int max=selling?mod.shop().count(owner,selected):2304;
        amount=Math.max(1,Math.min(amount,Math.max(1,max)));
    }
    private void details(){
        int max=selling?mod.shop().count(owner,selected):2304;
        normalizeQuantity();
        int count=amount;
        long total=selling?selected.resale(count):ShopService.purchasePrice(selected,count);
        ItemStack preview=selected.template().copyWithCount(Math.min(count,selected.template().getMaxStackSize()));
        put(22,icon(preview,Component.literal("Quantity: "+number(count)+" • "+selected.stack().getHoverName().getString()),
            "Quantity: "+number(count)+" items",(selling?"Receive: ":"Cost: ")+number(total)+" XP",levels(total),
            selling?"50% of market price, rounded down":"Partial stacks priced proportionally, rounded up"));
        long current=Experience.points(owner),after=selling?current+total:current-total;
        String afterTitle=after<0?"Need "+number(-after)+" more XP":after>XpMath.MAX_POINTS?"XP limit exceeded":(selling?"After sale: ":"After purchase: ")+number(after)+" XP";
        put(49,icon(Items.EXPERIENCE_BOTTLE,afterTitle,
            "Now: "+number(current)+" XP • "+levels(current),after<0?"You cannot afford this quantity.":levels(after)));
        button(20,Items.STAINED_GLASS_PANE.red(),"− 1 item",()->{amount=Math.max(1,amount-1);refresh();},"Selected: "+number(count)+" items");
        button(24,Items.STAINED_GLASS_PANE.lime(),"+ 1 item",()->{amount=Math.min(Math.max(1,max),amount+1);refresh();},"Selected: "+number(count)+" items");
        button(29,Items.PAPER,selling?"All matching items":"Maximum affordable items",()->{amount=selling?Math.max(1,max):(int)Math.max(1,Math.min(max,current*selected.quantity()/selected.buyXp()));refresh();});
        button(30,Items.NAME_TAG,"Set quantity",()->{Dialog dialog=quantityDialog();owner.closeContainer();owner.openDialog(Holder.direct(dialog));},"Type the exact number of items.","Current quantity: "+number(count));
        button(33,Items.PAPER,"+ 64 items",()->{amount=Math.min(Math.max(1,max),amount+64);refresh();});
        button(31,selling?Items.GOLD_INGOT:Items.EMERALD,(selling?"SELL ":"BUY ")+number(count)+" items • "+number(total)+" XP",()->{
            submitted=true;
            String error=selling?mod.shop().sellMatching(owner,selected,count):mod.shop().buyItems(owner,selected,count);
            if(error!=null){message(owner,error,true);submitted=false;refresh();return;}
            message(owner,(selling?"Sold ":"Bought ")+number(count)+" × "+selected.stack().getHoverName().getString()+" for "+number(total)+" XP ("+levels(total)+"). Balance: "+number(Experience.points(owner))+" XP ("+levels(Experience.points(owner))+").",false);
            owner.closeContainer();
        },"Quantity: "+number(count)+" items",(selling?"Receive: ":"Cost: ")+number(total)+" XP • "+levels(total),
            afterTitle,after<0?"Insufficient XP":levels(after),"Click once to confirm. Items and XP transfer immediately.");
        button(47,Items.ARROW,"Back",()->go(selling?View.SELL:View.BROWSE));
    }
    private static Item categoryIcon(String c){return switch(c){case "Building"->Items.BRICKS;case "Resources"->Items.DIAMOND;case "Farming"->Items.WHEAT;case "Food"->Items.APPLE;case "Tools"->Items.DIAMOND_PICKAXE;case "Weapons"->Items.DIAMOND_SWORD;case "Armour"->Items.DIAMOND_CHESTPLATE;case "Enchanted Books"->Items.ENCHANTED_BOOK;case "Enchanted Gear"->Items.NETHERITE_CHESTPLATE;case "Potions"->Items.POTION;case "Valuables"->Items.TOTEM_OF_UNDYING;default->Items.CHEST;};}
}
