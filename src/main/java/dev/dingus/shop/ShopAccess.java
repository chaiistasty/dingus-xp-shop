package dev.dingus.shop;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/** Server-only player milestone, saved in vanilla player data and copied after death. */
public final class ShopAccess {
    private static final AttachmentType<Boolean> UNLOCKED=AttachmentRegistry.create(
        Identifier.fromNamespaceAndPath("dingus_xp_shop","unlocked"),
        builder->builder.persistent(Codec.BOOL).copyOnDeath());
    private ShopAccess(){}
    public static void initialize(){} // Register before any player data is loaded.
    public static void observe(ServerPlayer player){
        AttachmentTarget data=(AttachmentTarget)player;
        if(player.experienceLevel>=30&&!Boolean.TRUE.equals(data.getAttached(UNLOCKED))){
            data.setAttached(UNLOCKED,true);
            if(player.connection!=null)ReadOnlyMenu.message(player,"Shop unlocked permanently! You reached level 30. No XP was spent. Use /shop.",false);
        }
    }
    public static String denial(ServerPlayer player){
        observe(player);
        if(Boolean.TRUE.equals(((AttachmentTarget)player).getAttached(UNLOCKED)))return null;
        return "Shop locked: reach level 30 (1,395 XP from zero) to unlock it permanently. Current level: "+player.experienceLevel+".";
    }
}
