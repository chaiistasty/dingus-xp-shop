package dev.dingus.shop;

/** Integer XP thresholds; currency amounts are whole points, never live level deductions. */
public final class XpMath {
    public static final long MAX_POINTS = Integer.MAX_VALUE;
    private XpMath() {}
    public static long levelPoints(int level) {
        if (level < 0 || level > 1_000_000) throw new IllegalArgumentException("Invalid XP level");
        long n = level;
        if (level <= 16) return n * n + 6 * n;
        if (level <= 31) return (5 * n * n - 81 * n + 720) / 2;
        return (9 * n * n - 325 * n + 4440) / 2;
    }
    public static int barSize(int level) {
        return Math.toIntExact(levelPoints(level + 1) - levelPoints(level));
    }
    public static int levelAt(long points) {
        if (points < 0 || points > MAX_POINTS) throw new IllegalArgumentException("XP outside supported range");
        int lo = 0, hi = 1_000_000;
        while (lo < hi) {
            int mid = lo + (hi - lo + 1) / 2;
            if (levelPoints(mid) <= points) lo = mid; else hi = mid - 1;
        }
        return lo;
    }
    public static long sale(long buyPrice, int bundle, int count) {
        if (buyPrice < 1 || buyPrice > MAX_POINTS || bundle < 1 || count < 1)
            throw new IllegalArgumentException("Invalid market quantity or price");
        try { return Math.multiplyExact(buyPrice, count) / (2L * bundle); }
        catch (ArithmeticException e) { throw new IllegalArgumentException("Market total too large", e); }
    }
}
