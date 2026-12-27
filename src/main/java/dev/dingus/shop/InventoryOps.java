package dev.dingus.shop;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Simulates the 36 accessible inventory slots before committing any transaction. */
public final class InventoryOps {
    private InventoryOps() {}
    public static List<ItemStack> snapshot(ServerPlayer p) {
        List<ItemStack> slots = new ArrayList<>(36);
        for (int i=0;i<36;i++) slots.add(p.getInventory().getItem(i).copy());
        return slots;
    }
    public static boolean add(List<ItemStack> slots, ItemStack item, int count) {
        if (count < 1) return false;
        for (int i=0;i<slots.size() && count>0;i++) {
            ItemStack current=slots.get(i);
            if (!current.isEmpty() && ItemStack.isSameItemSameComponents(current,item)) {
                int moved=Math.min(count, Math.max(0,current.getMaxStackSize()-current.getCount()));
                current.grow(moved);count-=moved;
            }
        }
        for (int i=0;i<slots.size() && count>0;i++) if(slots.get(i).isEmpty()) {
            int moved=Math.min(count,item.getMaxStackSize());
            slots.set(i,item.copyWithCount(moved));count-=moved;
        }
        return count==0;
    }
    public static boolean same(List<ItemStack> a,List<ItemStack> b) {
        if(a.size()!=b.size())return false;
        for(int i=0;i<a.size();i++)if(!ItemStack.matches(a.get(i),b.get(i)))return false;
        return true;
    }
    static void write(ServerPlayer p,List<ItemStack> slots) {
        for(int i=0;i<36;i++)p.getInventory().setItem(i,slots.get(i).copy());
        p.getInventory().setChanged();
    }
    static void sync(ServerPlayer p) {
        p.inventoryMenu.broadcastChanges();
        if(p.containerMenu!=p.inventoryMenu)p.containerMenu.broadcastChanges();
    }
    public static void apply(ServerPlayer p,List<ItemStack> slots) {write(p,slots);sync(p);}
}
