package dev.dingus.shop;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.Unpooled;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** Real server-player XP and vanilla packet capture, without a connected network client. */
public final class SidebarChecks {
    private SidebarChecks() {}

    static void call(String method, Object value) throws Exception {
        try {
            Class<?> sidebar=Class.forName("dev.dingus.shop.XpSidebar");
            if(value==null) sidebar.getMethod(method).invoke(null);
            else sidebar.getMethod(method,value instanceof ServerPlayer?ServerPlayer.class:net.minecraft.server.MinecraftServer.class).invoke(null,value);
        } catch(ClassNotFoundException missing) {
            throw new AssertionError("Private XP sidebar is not implemented",missing);
        } catch(InvocationTargetException failed) {
            if(failed.getCause() instanceof Exception ex) throw ex;
            throw failed;
        }
    }

    static List<Packet<?>> capture(ServerChecks s, ServerPlayer p) {
        List<Packet<?>> packets=new ArrayList<>();
        p.connection=new ServerGamePacketListenerImpl(s.server,new Connection(PacketFlow.SERVERBOUND),p,
            CommonListenerCookie.createInitial(p.getGameProfile(),false)) {
            @Override public void send(Packet<?> packet) { packets.add(packet); }
        };
        return packets;
    }

    static List<Packet<?>> sidebarPackets(List<Packet<?>> packets) {
        return packets.stream().filter(p -> p instanceof ClientboundSetObjectivePacket
            || p instanceof ClientboundSetDisplayObjectivePacket || p instanceof ClientboundSetScorePacket
            || p instanceof ClientboundResetScorePacket).toList();
    }

    static void score(ServerChecks s,List<Packet<?>> packets,String owner,int value) {
        var matches=packets.stream().filter(p -> p instanceof ClientboundSetScorePacket score
            && score.owner().equals(owner) && score.objectiveName().equals("dingus_xp") && score.score()==value).toList();
        s.check(matches.size()==1,"Private sidebar sends exact "+owner+" value "+value);
    }

    public static void run(ServerChecks s) throws Exception {
        call("forgetAll",null);
        ServerPlayer a=s.player("SidebarA"),b=s.player("SidebarB");
        List<Packet<?>> pa=capture(s,a),pb=capture(s,b);
        s.xp(a,0);s.xp(b,1395);call("forgetAll",null);pa.clear();pb.clear();
        call("update",a);
        List<Packet<?>> first=sidebarPackets(pa);
        s.check(first.size()==4,"Initial sidebar sends one objective, display and two private rows");
        s.check(first.get(0) instanceof ClientboundSetObjectivePacket objective
            && objective.getObjectiveName().equals("dingus_xp") && objective.getMethod()==0
            && objective.getDisplayName().getString().equals("Dingus • XP"),"Private objective is created before scores");
        s.check(first.get(1) instanceof ClientboundSetDisplayObjectivePacket display
            && display.getSlot()==DisplaySlot.SIDEBAR && display.getObjectiveName().equals("dingus_xp"),"Private objective uses right sidebar");
        score(s,first,"XP points",0);score(s,first,"Current level",0);
        s.check(sidebarPackets(pb).isEmpty(),"One player's sidebar sends no balance packets to another player");
        s.check(s.server.getScoreboard().getObjective("dingus_xp")==null,"Private objective never enters global scoreboard");
        pa.clear();call("update",a);s.check(sidebarPackets(pa).isEmpty(),"Unchanged balance emits no packets");

        pa.clear();s.xp(a,352);a.totalExperience=99999;call("update",a);
        score(s,sidebarPackets(pa),"XP points",352);score(s,sidebarPackets(pa),"Current level",16);
        s.check(sidebarPackets(pa).size()==2,"Live balance changes send scores without recreating objective");
        pa.clear();s.xp(a,393);call("update",a);
        s.check(sidebarPackets(pa).size()==1,"Progress-only change sends only XP row");score(s,sidebarPackets(pa),"XP points",393);
        pa.clear();s.xp(a,394);call("update",a);
        score(s,sidebarPackets(pa),"XP points",394);score(s,sidebarPackets(pa),"Current level",17);
        pa.clear();s.xp(a,2147483647L);call("update",a);
        score(s,sidebarPackets(pa),"XP points",2147483647);score(s,sidebarPackets(pa),"Current level",21863);

        // Native codecs must round-trip our objective/row packets for vanilla clients.
        for(Packet<?> packet:sidebarPackets(pa)) {
            RegistryFriendlyByteBuf buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),s.server.registryAccess());
            try {
                if(packet instanceof ClientboundSetScorePacket score) {
                    ClientboundSetScorePacket.STREAM_CODEC.encode(buffer,score);
                    ClientboundSetScorePacket decoded=ClientboundSetScorePacket.STREAM_CODEC.decode(buffer);
                    s.check(decoded.owner().equals(score.owner())&&decoded.objectiveName().equals(score.objectiveName())
                        &&decoded.score()==score.score(),"Native sidebar score serialization retains exact balance");
                }
            } finally { buffer.release(); }
        }
        RegistryFriendlyByteBuf buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(),s.server.registryAccess());
        try {
            var objective=(ClientboundSetObjectivePacket)first.get(0);
            ClientboundSetObjectivePacket.STREAM_CODEC.encode(buffer,objective);
            var decoded=ClientboundSetObjectivePacket.STREAM_CODEC.decode(buffer);
            s.check(decoded.getObjectiveName().equals("dingus_xp")&&decoded.getDisplayName().getString().equals("Dingus • XP"),"Native objective serialization preserves title");
        } finally { buffer.release(); }

        pa.clear();pb.clear();a.experienceLevel=0;a.experienceProgress=0;a.totalExperience=0;call("tick",s.server);
        score(s,sidebarPackets(pa),"XP points",0);score(s,sidebarPackets(pa),"Current level",0);
        score(s,sidebarPackets(pb),"XP points",1395);score(s,sidebarPackets(pb),"Current level",30);
        pa.clear();pb.clear();call("tick",s.server);
        s.check(sidebarPackets(pa).isEmpty()&&sidebarPackets(pb).isEmpty(),"Fallback tick suppresses unchanged players");

        Objective existing=s.server.getScoreboard().addObjective("sidebar_other",ObjectiveCriteria.DUMMY,
            Component.literal("Existing"),ObjectiveCriteria.RenderType.INTEGER,false,null);
        Objective previous=s.server.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        try {
            s.server.getScoreboard().setDisplayObjective(DisplaySlot.SIDEBAR,existing);pa.clear();pb.clear();
            call("remove",a);
            var removal=sidebarPackets(pa);
            s.check(removal.stream().anyMatch(p -> p instanceof ClientboundSetObjectivePacket objective
                && objective.getObjectiveName().equals("dingus_xp")&&objective.getMethod()==1),"Removal clears only owned private objective");
            s.check(removal.stream().anyMatch(p -> p instanceof ClientboundSetDisplayObjectivePacket display
                && display.getSlot()==DisplaySlot.SIDEBAR&&display.getObjectiveName().equals("sidebar_other")),"Removal restores current global sidebar");
            s.check(s.server.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR)==existing
                &&s.server.getScoreboard().getObjective("sidebar_other")==existing,"Removal preserves unrelated global objective");
            s.check(sidebarPackets(pb).isEmpty(),"Removing one sidebar sends nothing to another player");
            pa.clear();call("remove",a);s.check(sidebarPackets(pa).isEmpty(),"Repeated removal is silent");
            call("update",a);s.check(sidebarPackets(pa).stream().anyMatch(p -> p instanceof ClientboundSetObjectivePacket o
                &&o.getMethod()==0),"Removal permits a fresh private objective");
        } finally {
            s.server.getScoreboard().setDisplayObjective(DisplaySlot.SIDEBAR,previous);
            s.server.getScoreboard().removeObjective(existing);
        }

        pa.clear();List<Packet<?>> reconnected=capture(s,a);call("update",a);
        s.check(sidebarPackets(reconnected).size()==4,"New connection for same UUID receives full initialization");
        GameProfile profile=new GameProfile(java.util.UUID.randomUUID(),"PreJoinSidebar");
        ServerPlayer preJoin=new ServerPlayer(s.server,s.server.overworld(),profile,ClientInformation.createDefault());
        call("update",preJoin);call("remove",preJoin);
        call("forgetAll",null);reconnected.clear();call("update",a);
        s.check(sidebarPackets(reconnected).size()==4,"Shutdown cleanup forgets stale display state");
        // A missed disconnect callback must not retain an old connection indefinitely.
        int index=s.server.getPlayerList().getPlayers().indexOf(a);
        s.server.getPlayerList().getPlayers().remove(a);
        try { call("tick",s.server); }
        finally { s.server.getPlayerList().getPlayers().add(index,a); }
        reconnected.clear();call("update",a);
        s.check(sidebarPackets(reconnected).size()==4,"Fallback evicts departed UUIDs before a later reconnect");
        call("remove",a);call("remove",b);call("forgetAll",null);
        System.out.println("SIDEBAR_CHECKS_COMPLETE");
    }
}
