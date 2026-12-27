package dev.dingus.shop.mixin;

import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Save only the player whose auction assets changed. */
@Mixin(PlayerList.class)
public interface NativePlayerSaveAccessor {
    @Accessor("playerIo") PlayerDataStorage dingus$auctionPlayerDataStorage();
}
