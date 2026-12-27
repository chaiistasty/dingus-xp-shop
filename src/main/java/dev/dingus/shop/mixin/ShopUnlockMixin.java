package dev.dingus.shop.mixin;
import dev.dingus.shop.ShopAccess;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe both sides of XP changes so an immediate spend cannot erase the milestone. */
@Mixin(value=ServerPlayer.class,remap=false)
public abstract class ShopUnlockMixin {
    @Inject(method={"giveExperiencePoints","giveExperienceLevels","setExperienceLevels","onEnchantmentPerformed"},at={@At("HEAD"),@At("RETURN")})
    private void dingus$recordShopUnlock(CallbackInfo callback){ShopAccess.observe((ServerPlayer)(Object)this);}
}
