package dev.dingus.shop;
import java.util.*;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Prices and capacity are checked before inventory or XP changes. null means success. */
public final class ShopService {
    private final Supplier<Catalogue> catalogue;
    public ShopService(Supplier<Catalogue> catalogue){this.catalogue=catalogue;}
    private String available(ServerPlayer p,Catalogue.Offer offer){
        if(!p.isAlive()||p.isSpectator())return "You must be alive in survival to shop.";
        String locked=ShopAccess.denial(p);if(locked!=null)return locked;
        if(offer==null||catalogue.get().find(offer.id())!=offer)return "The shop changed. Reopen it to see current prices.";
        return null;
    }
    public String buy(ServerPlayer p,Catalogue.Offer offer,int bundles){
        String error=available(p,offer);if(error!=null)return error;
        if(bundles<1||bundles>64)return "Choose between 1 and 64 bundles.";
        return buyItems(p,offer,offer.quantity()*bundles);
    }
    public static long purchasePrice(Catalogue.Offer offer,int count){
        if(count<1||count>2304)throw new IllegalArgumentException("Choose between 1 and 2,304 items.");
        return (offer.buyXp()*count+offer.quantity()-1)/offer.quantity();
    }
    public String buyItems(ServerPlayer p,Catalogue.Offer offer,int count){
        String error=available(p,offer);if(error!=null)return error;
        if(count<1||count>2304)return "Choose between 1 and 2,304 items.";
        long cost=purchasePrice(offer,count),xp=Experience.points(p);
        if(cost>xp)return "You need "+ReadOnlyMenu.number(cost-xp)+" more XP.";
        List<ItemStack> inventory=InventoryOps.snapshot(p);
        if(!InventoryOps.add(inventory,offer.template(),count))return "Make room in your inventory first.";
        InventoryOps.write(p,inventory);Experience.set(p,xp-cost);InventoryOps.sync(p);return null;
    }
    public String sell(ServerPlayer p,int slot,int count){
        if(slot<0||slot>=36||count<1)return "Choose an inventory item and a positive quantity.";
        ItemStack item=p.getInventory().getItem(slot);Catalogue.Offer offer=catalogue.get().match(item);
        if(offer==null)return "This item cannot be sold. Use an undamaged, unmodified shop item; empty containers first.";
        String error=available(p,offer);if(error!=null)return error;
        if(item.getCount()<count)return "That item quantity changed. Please select it again.";
        long xp=Experience.points(p), payout=offer.resale(count);
        if(payout<1)return "Select more items for a payout of at least 1 XP.";
        if(xp>XpMath.MAX_POINTS-payout)return "Your XP balance is too high to receive this payout.";
        List<ItemStack> inventory=InventoryOps.snapshot(p);inventory.get(slot).shrink(count);
        InventoryOps.write(p,inventory);Experience.set(p,xp+payout);InventoryOps.sync(p);return null;
    }
    public String sellMatching(ServerPlayer p,Catalogue.Offer offer,int count){
        String error=available(p,offer);if(error!=null)return error;
        if(count<1||count>2304)return "Choose a positive inventory quantity.";
        List<ItemStack> inventory=InventoryOps.snapshot(p);int remaining=count;
        for(ItemStack item:inventory)if(catalogue.get().match(item)==offer){int amount=Math.min(remaining,item.getCount());item.shrink(amount);remaining-=amount;if(remaining==0)break;}
        if(remaining!=0)return "Your items changed. Select the sale again.";
        long xp=Experience.points(p),payout=offer.resale(count);
        if(payout<1)return "Select more items for a payout of at least 1 XP.";
        if(xp>XpMath.MAX_POINTS-payout)return "Your XP balance is too high to receive this payout.";
        InventoryOps.write(p,inventory);Experience.set(p,xp+payout);InventoryOps.sync(p);return null;
    }
    public int count(ServerPlayer p,Catalogue.Offer offer){
        int count=0;for(int i=0;i<36;i++){ItemStack item=p.getInventory().getItem(i);if(catalogue.get().match(item)==offer)count+=item.getCount();}return count;
    }
}
