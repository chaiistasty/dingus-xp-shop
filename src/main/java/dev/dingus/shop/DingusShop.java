package dev.dingus.shop;
import java.nio.file.Path;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.arguments.EntityArgument;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.Permissions;
import com.mojang.brigadier.arguments.StringArgumentType;

public final class DingusShop implements ModInitializer {
    private static DingusShop INSTANCE;
    private static final Logger LOG=LoggerFactory.getLogger("Dingus XP Shop");
    private MinecraftServer server;
    private Catalogue catalogue;
    private TradeManager trades;
    private AuctionHouse auctions;
    private int ticks;
    private final ShopService shop=new ShopService(()->catalogue);
    private final Path config=FabricLoader.getInstance().getConfigDir().resolve("dingus-xp-shop.json");
    public static DingusShop instance(){return INSTANCE;}
    public Catalogue catalogue(){return catalogue;}
    public ShopService shop(){return shop;}
    public TradeManager trades(){return trades;}
    public AuctionHouse auctions(){return auctions;}
    private int reply(ServerPlayer p,String error){if(error!=null)ReadOnlyMenu.message(p,error,true);return error==null?1:0;}
    public boolean reload(){
        try{Catalogue next=Catalogue.load(server,config);catalogue=next;LOG.info("Loaded {} XP shop offers",next.offers().size());return true;}
        catch(Exception e){LOG.error("Shop config rejected; retaining the last valid catalogue: {}",e.getMessage());return false;}
    }
    private com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> quantityCommand(String mode,boolean selling){
        return Commands.literal(mode).then(Commands.argument("offer",StringArgumentType.string())
            .then(Commands.argument("count",IntegerArgumentType.integer(1,2304)).executes(c->{
                ServerPlayer p=c.getSource().getPlayerOrException();
                return reply(p,ShopMenu.quantity(p,StringArgumentType.getString(c,"offer"),selling,IntegerArgumentType.getInteger(c,"count")));
            })));
    }
    @Override public void onInitialize(){
        INSTANCE=this;ShopAccess.initialize();AuctionHouse.initialize();
        ServerPlayConnectionEvents.JOIN.register((handler,sender,s)->{ShopAccess.observe(handler.player);XpSidebar.update(handler.player);});
        ServerLifecycleEvents.SERVER_STARTING.register(s->{server=s;trades=new TradeManager(s);try{auctions=new AuctionHouse(s,s.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data"));}catch(java.io.IOException e){throw new IllegalStateException("Cannot load Dingus auction ledger",e);}if(!reload())throw new IllegalStateException("Dingus XP Shop config invalid. Fix "+config+" before starting.");});
        ServerPlayConnectionEvents.DISCONNECT.register((handler,s)->{if(trades!=null)trades.cancel(handler.player,"A player disconnected. Trade cancelled without a transfer.");AuctionMenu.forget(handler.player);XpSidebar.remove(handler.player);});
        ServerLivingEntityEvents.AFTER_DEATH.register((entity,damage)->{if(trades!=null&&entity instanceof ServerPlayer p)trades.cancel(p,"A player died. Trade cancelled without a transfer.");});
        ServerTickEvents.END_SERVER_TICK.register(s->{if(trades!=null&&++ticks%20==0){long now=System.currentTimeMillis();trades.tick(now);auctions.tick(now);AuctionMenu.tick(now);XpSidebar.tick(s);}});
        ServerLifecycleEvents.SERVER_STARTED.register(s->auctions.tick(System.currentTimeMillis()));
        ServerLifecycleEvents.SERVER_STOPPING.register(s->{if(trades!=null)trades.cancelAll();AuctionMenu.forgetAll();XpSidebar.forgetAll();});
        CommandRegistrationCallback.EVENT.register((dispatcher,access,environment)->{
            dispatcher.register(Commands.literal("shop")
                .executes(c->{ShopMenu.open(c.getSource().getPlayerOrException());return 1;})
                .then(Commands.literal("search").then(Commands.argument("query",StringArgumentType.greedyString()).executes(c->{ShopMenu.browse(c.getSource().getPlayerOrException(),"",0,StringArgumentType.getString(c,"query"));return 1;})))
                .then(Commands.literal("quantity")
                    .then(quantityCommand("buy",false)).then(quantityCommand("sell",true)))
                .then(Commands.literal("reload").requires(c->c.permissions().hasPermission(Permissions.COMMANDS_ADMIN)).executes(c->{c.getSource().sendSystemMessage(ReadOnlyMenu.text(reload()?"XP shop reloaded.":"Config rejected. Last valid prices retained.",net.minecraft.ChatFormatting.YELLOW));return 1;})));
            var auctionNode=dispatcher.register(Commands.literal("auction")
                .executes(c->{AuctionMenu.open(c.getSource().getPlayerOrException());return 1;})
                .then(Commands.literal("search").then(Commands.argument("query",StringArgumentType.greedyString()).executes(c->{AuctionMenu.search(c.getSource().getPlayerOrException(),StringArgumentType.getString(c,"query"));return 1;})))
                .then(Commands.literal("mine").executes(c->{AuctionMenu.mine(c.getSource().getPlayerOrException());return 1;}))
                .then(Commands.literal("claim").executes(c->{AuctionMenu.claims(c.getSource().getPlayerOrException());return 1;}))
                .then(Commands.literal("sell").then(Commands.argument("xp",LongArgumentType.longArg(1,XpMath.MAX_POINTS))
                    .then(Commands.argument("duration",StringArgumentType.word()).executes(c->{ServerPlayer p=c.getSource().getPlayerOrException();return reply(p,AuctionMenu.heldOffer(p,LongArgumentType.getLong(c,"xp"),StringArgumentType.getString(c,"duration"),p.getMainHandItem().getCount()));})
                        .then(Commands.argument("count",IntegerArgumentType.integer(1,2304)).executes(c->reply(c.getSource().getPlayerOrException(),AuctionMenu.heldOffer(c.getSource().getPlayerOrException(),LongArgumentType.getLong(c,"xp"),StringArgumentType.getString(c,"duration"),IntegerArgumentType.getInteger(c,"count"))))))))
                .then(Commands.literal("configure").then(Commands.argument("count",IntegerArgumentType.integer(1,2304)).then(Commands.argument("xp",LongArgumentType.longArg(1,XpMath.MAX_POINTS)).then(Commands.argument("duration",StringArgumentType.word()).executes(c->reply(c.getSource().getPlayerOrException(),AuctionMenu.configure(c.getSource().getPlayerOrException(),IntegerArgumentType.getInteger(c,"count"),LongArgumentType.getLong(c,"xp"),StringArgumentType.getString(c,"duration"))))))))
                .then(Commands.literal("bid").then(Commands.argument("id",StringArgumentType.string()).then(Commands.argument("xp",LongArgumentType.longArg(1,XpMath.MAX_POINTS)).executes(c->reply(c.getSource().getPlayerOrException(),AuctionMenu.bidPreview(c.getSource().getPlayerOrException(),StringArgumentType.getString(c,"id"),LongArgumentType.getLong(c,"xp"))))))));
            dispatcher.register(Commands.literal("ah").executes(c->{AuctionMenu.open(c.getSource().getPlayerOrException());return 1;}).redirect(auctionNode));
            dispatcher.register(Commands.literal("trade")
                .executes(c->{TradeMenu.selector(c.getSource().getPlayerOrException());return 1;})
                .then(Commands.literal("accept").then(Commands.argument("player",EntityArgument.player()).executes(c->reply(c.getSource().getPlayerOrException(),trades.accept(c.getSource().getPlayerOrException(),EntityArgument.getPlayer(c,"player"))))))
                .then(Commands.literal("decline").then(Commands.argument("player",EntityArgument.player()).executes(c->reply(c.getSource().getPlayerOrException(),trades.decline(c.getSource().getPlayerOrException(),EntityArgument.getPlayer(c,"player"))))))
                .then(Commands.literal("xp").then(Commands.argument("amount",LongArgumentType.longArg(0,XpMath.MAX_POINTS)).executes(c->reply(c.getSource().getPlayerOrException(),trades.setXp(c.getSource().getPlayerOrException(),LongArgumentType.getLong(c,"amount"))))))
                .then(Commands.literal("cancel").executes(c->{trades.cancel(c.getSource().getPlayerOrException(),"Trade cancelled. Nothing was transferred.");c.getSource().sendSystemMessage(ReadOnlyMenu.text("Trade/request cancelled.",net.minecraft.ChatFormatting.YELLOW));return 1;}))
                .then(Commands.argument("player",EntityArgument.player()).executes(c->reply(c.getSource().getPlayerOrException(),trades.request(c.getSource().getPlayerOrException(),EntityArgument.getPlayer(c,"player"))))));
        });
    }
}
