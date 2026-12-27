package dev.dingus.shop;
import net.minecraft.server.level.ServerPlayer;

/** Reconstructs the spendable bar; vanilla's historical totalExperience can be stale. */
public final class Experience {
    private Experience() {}
    public static long points(ServerPlayer p) {
        long base = XpMath.levelPoints(p.experienceLevel);
        long bar = Math.round((double)p.experienceProgress * XpMath.barSize(p.experienceLevel));
        long total = base + bar;
        if (total < 0 || total > XpMath.MAX_POINTS) throw new IllegalArgumentException("XP balance outside supported range");
        return total;
    }
    public static void set(ServerPlayer p, long points) {
        int level = XpMath.levelAt(points);
        p.setExperienceLevels(level);
        p.setExperiencePoints(Math.toIntExact(points - XpMath.levelPoints(level)));
        p.totalExperience = Math.toIntExact(points);
        XpSidebar.update(p);
    }
}
