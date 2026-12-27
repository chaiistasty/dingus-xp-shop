package dev.dingus.shop;
import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemLore;

/** Vanilla chest protocol, but no preview can ever enter an inventory. */
public abstract class ReadOnlyMenu extends ChestMenu {
    protected final ServerPlayer owner;
    protected boolean active=true;
    protected ReadOnlyMenu(int id,ServerPlayer owner){
        super(MenuType.GENERIC_9x6,id,owner.getInventory(),new SimpleContainer(54),6);
        this.owner=owner;
        for(int i=0;i<slots.size();i++){
            Slot old=slots.get(i);
            Slot locked=new Slot(old.container,old.getContainerSlot(),old.x,old.y){
                @Override public boolean mayPlace(ItemStack s){return false;}
                @Override public boolean mayPickup(Player p){return false;}
            };
            locked.index=i;slots.set(i,locked);
        }
    }
    @Override public final void clicked(int slot,int button,ContainerInput input,Player p){
        if(!active||p!=owner||owner.containerMenu!=this)return;
        if(input==ContainerInput.PICKUP&&(button==0||button==1)&&slot>=0&&slot<slots.size())onClick(slot,button);
        if(owner.containerMenu==this&&active)broadcastFullState();
    }
    protected abstract void onClick(int slot,int button);
    protected void onClose(){}
    @Override public final ItemStack quickMoveStack(Player p,int slot){return ItemStack.EMPTY;}
    @Override public boolean stillValid(Player p){return active&&p==owner&&owner.isAlive();}
    @Override public void removed(Player p){if(active){active=false;onClose();}super.removed(p);}
    protected void clear(){for(int i=0;i<54;i++)getContainer().setItem(i,ItemStack.EMPTY);}
    protected void put(int slot,ItemStack icon){getContainer().setItem(slot,icon);}
    protected void frame(){
        for(int i=0;i<54;i++)if(i<9||i>=45||i%9==0||i%9==8)put(i,icon(Items.STAINED_GLASS_PANE.gray()," "));
    }
    protected void balance(){put(49,icon(Items.EXPERIENCE_BOTTLE,"Your balance: "+number(Experience.points(owner))+" XP",levels(Experience.points(owner)),"Prices always use fixed XP points."));}
    public static String levels(long points){
        if(points<0||points>XpMath.MAX_POINTS)return "Exceeds the supported XP balance";
        int level=XpMath.levelAt(points);long progress=points-XpMath.levelPoints(level);
        return number(level)+" levels"+(progress==0?"":" + "+number(progress)+"/"+number(XpMath.barSize(level))+" XP")+" from zero";
    }
    public static String number(long n){return String.format(Locale.ROOT,"%,d",n);}
    public static Component text(String value,ChatFormatting color){return Component.literal(value).withStyle(color).withStyle(s->s.withItalic(false));}
    public static ItemStack icon(Item item,String title,String...lines){return icon(new ItemStack(item),Component.literal(title),lines);}
    public static ItemStack icon(ItemStack stack,Component title,String...lines){
        ItemStack copy=stack.copy();copy.set(DataComponents.CUSTOM_NAME,title.copy().withStyle(ChatFormatting.GOLD).withStyle(s->s.withItalic(false)));
        List<Component> lore=new ArrayList<>(stack.getOrDefault(DataComponents.LORE,ItemLore.EMPTY).lines());
        for(String line:lines)if(lore.size()<ItemLore.MAX_LINES)lore.add(text(line,ChatFormatting.GRAY));
        copy.set(DataComponents.LORE,new ItemLore(lore));return copy;
    }
    public static void message(ServerPlayer p,String text,boolean error){p.sendSystemMessage(text(text,error?ChatFormatting.RED:ChatFormatting.GREEN));}
}
