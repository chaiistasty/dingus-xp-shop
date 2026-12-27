package dev.dingus.shop;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.inventory.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
/** Exercises actual vanilla menu clicks and commands; no transaction is performed by a form. */
public final class AuctionUiChecks {
    public static void main(String[] args)throws Exception {
        try{Class.forName("dev.dingus.shop.AuctionMenu");}catch(ClassNotFoundException absent){throw new AssertionError("Auction menu is not implemented",absent);}
    }
    public static void run(ServerChecks s)throws Exception {
        s.check(s.server.getCommands().getDispatcher().getRoot().getChild("auction")!=null,"Auction command registered");
        s.check(s.server.getCommands().getDispatcher().getRoot().getChild("ah")!=null,"Familiar auction alias registered");
        s.check(((Number)ServerChecks.stat("AuctionMenu","duration","1s")).longValue()==1000,"Auction duration accepts one second");
        s.check(((Number)ServerChecks.stat("AuctionMenu","duration","24h")).longValue()==86400000,"Auction duration accepts24hours");
        for(String bad:List.of("0s","25h","-1m","word","999999999999d")){
            boolean rejected=false;try{ServerChecks.stat("AuctionMenu","duration",bad);}catch(IllegalArgumentException expected){rejected=true;}
            s.check(rejected,"Invalid duration rejected: "+bad);
        }
        ServerPlayer seller=s.player("AuctionUI");s.reset(seller);
        s.check(s.server.getCommands().getDispatcher().execute("ah",seller.createCommandSourceStack())==1&&seller.containerMenu!=seller.inventoryMenu,"Bare /ah opens auction bazaar");seller.closeContainer();
        ItemStack named=new ItemStack(Items.DIAMOND,7);named.set(DataComponents.CUSTOM_NAME,Component.literal("Auction gems"));seller.getInventory().setItem(0,named);
        s.check(ServerChecks.stat("AuctionMenu","heldOffer",seller,1000L,"30m",3)==null,"Typed listing options open a confirmation");
        AbstractContainerMenu preview=seller.containerMenu;
        s.check(preview.getType()==MenuType.GENERIC_9x6&&s.menuText(preview,22).contains("3 items"),"Listing confirmation is vanilla and shows exact quantity");
        s.check(seller.getInventory().getItem(0).getCount()==7&&s.xp(seller)==100000,"Listing preview holds no assets");
        Object dialog=ServerChecks.invoke(preview,"listingDialog");
        var ops=s.server.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        var encoded=net.minecraft.server.dialog.Dialog.DIRECT_CODEC.encodeStart(ops,(net.minecraft.server.dialog.Dialog)dialog).getOrThrow();
        s.check(net.minecraft.server.dialog.Dialog.DIRECT_CODEC.parse(ops,encoded).getOrThrow().common().inputs().size()==3,"Listing form quantity/XP/duration uses serializable native fields");
        Object house=ServerChecks.invoke(s.mod,"auctions");
        int before=((List<?>)ServerChecks.invoke(house,"listings",System.currentTimeMillis())).size();
        preview.clicked(31,0,ContainerInput.PICKUP,seller);preview.clicked(31,0,ContainerInput.PICKUP,seller);
        s.check(seller.getInventory().getItem(0).getCount()==4&&((List<?>)ServerChecks.invoke(house,"listings",System.currentTimeMillis())).size()==before+1,"Listing confirm transfers exact count only once");
        Object listing=((List<?>)ServerChecks.invoke(house,"listings",System.currentTimeMillis())).stream().filter(o->{try{return ServerChecks.invoke(o,"seller").equals(seller.getUUID());}catch(Exception e){throw new RuntimeException(e);}}).findFirst().orElseThrow();
        s.check(ItemStack.isSameItemSameComponents((ItemStack)ServerChecks.invoke(listing,"item"),named),"Auction item retains custom name without menu decorations");
        UUID id=(UUID)ServerChecks.invoke(listing,"id");
        ServerPlayer bidder=s.player("AuctionUIBid");s.reset(bidder);
        s.server.getCommands().getDispatcher().execute("auction bid \""+id+"\" 1200",bidder.createCommandSourceStack());
        AbstractContainerMenu bidPreview=bidder.containerMenu;
        s.check(s.xp(bidder)==100000&&s.menuText(bidPreview,31).contains("1,200"),"Typed bid reviews XP before charging");
        bidPreview.clicked(31,0,ContainerInput.PICKUP,bidder);bidPreview.clicked(31,0,ContainerInput.PICKUP,bidder);
        s.check(s.xp(bidder)==98800&&((Number)ServerChecks.invoke(ServerChecks.invoke(house,"find",id),"bid")).longValue()==1200,"Bid confirmation escrows XP once");
        seller.getInventory().setItem(0,new ItemStack(Items.IRON_INGOT,2));
        ServerChecks.stat("AuctionMenu","heldOffer",seller,100L,"1h",1);preview=seller.containerMenu;
        seller.getInventory().setItem(0,new ItemStack(Items.GOLD_INGOT,2));preview.clicked(31,0,ContainerInput.PICKUP,seller);
        s.check(seller.getInventory().getItem(0).is(Items.GOLD_INGOT)&&seller.getInventory().getItem(0).getCount()==2,"Changed listing source requires a new review");
        ServerPlayer locked=s.player("AuctionUILock");s.xp(locked,0);s.server.getCommands().getDispatcher().execute("auction",locked.createCommandSourceStack());
        s.check(locked.containerMenu==locked.inventoryMenu,"Auction browsing requires permanent shop unlock");
        s.server.getCommands().getDispatcher().execute("auction claim",locked.createCommandSourceStack());
        s.check(locked.containerMenu.getType()==MenuType.GENERIC_9x6,"Owned claims can be inspected without shop unlock");
        for(ServerPlayer p:List.of(seller,bidder,locked))p.closeContainer();
        System.out.println("AUCTION_UI_CHECKS_COMPLETE");
    }
}
