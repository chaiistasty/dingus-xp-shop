package dev.dingus.shop;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** Vanilla scoreboard packets addressed only to their owner; all calls run on the server thread. */
public final class XpSidebar {
    private static final String ID="dingus_xp";
    // A plain private scoreboard cannot broadcast, persist, or alter the world's objectives.
    private static final Objective OBJECTIVE=new Objective(new Scoreboard(),ID,ObjectiveCriteria.DUMMY,
        Component.literal("Dingus • XP"),ObjectiveCriteria.RenderType.INTEGER,false,null);
    private static final Map<UUID,State> displays=new HashMap<>();
    private record State(ServerGamePacketListenerImpl connection,long points,int level) {}

    private XpSidebar() {}

    public static void update(ServerPlayer player) {
        if(player.connection==null) return; // XP can change before the play connection exists.
        long points=Experience.points(player);
        int level=player.experienceLevel;
        State previous=displays.get(player.getUUID());
        boolean first=previous==null || previous.connection()!=player.connection;
        if(first) {
            player.connection.send(new ClientboundSetObjectivePacket(OBJECTIVE,ClientboundSetObjectivePacket.METHOD_ADD));
            player.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR,OBJECTIVE));
        }
        if(first || previous.points()!=points) sendScore(player,"XP points",Math.toIntExact(points));
        if(first || previous.level()!=level) sendScore(player,"Current level",level);
        displays.put(player.getUUID(),new State(player.connection,points,level));
    }

    private static void sendScore(ServerPlayer player,String label,int value) {
        player.connection.send(new ClientboundSetScorePacket(label,ID,value,Optional.empty(),Optional.empty()));
    }

    public static void remove(ServerPlayer player) {
        State previous=displays.remove(player.getUUID());
        if(previous==null || player.connection==null || previous.connection()!=player.connection) return;
        player.connection.send(new ClientboundSetObjectivePacket(OBJECTIVE,ClientboundSetObjectivePacket.METHOD_REMOVE));
        Objective global=player.level().getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        player.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR,global));
    }

    /** One-second fallback supplied by the entrypoint; evicts departed players even if a callback was missed. */
    public static void tick(MinecraftServer server) {
        Set<UUID> online=new HashSet<>();
        for(ServerPlayer player:server.getPlayerList().getPlayers()) {
            if(player.connection==null) continue;
            online.add(player.getUUID());
            update(player);
        }
        displays.keySet().retainAll(online);
    }

    public static void forgetAll() {
        displays.clear();
    }
}
