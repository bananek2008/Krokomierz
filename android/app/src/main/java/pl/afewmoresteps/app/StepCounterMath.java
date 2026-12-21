package pl.afewmoresteps.app;

/** Pure arithmetic for reconciling Android cumulative counter samples and detector fallback steps. */
public final class StepCounterMath {
    private StepCounterMath() { }

    public static long counterDelta(
            boolean initialized,
            long previous,
            long current,
            long storedBootCount,
            long currentBootCount,
            long pendingDetectorSteps,
            long pendingBootCount) {
        if (!initialized || previous < 0L || current < 0L) return 0L;

        boolean sameBoot = currentBootCount < 0L || storedBootCount < 0L ||
                currentBootCount == storedBootCount;
        long fallbackForThisBoot = currentBootCount < 0L || pendingBootCount < 0L ||
                pendingBootCount == currentBootCount ? Math.max(0L, pendingDetectorSteps) : 0L;

        long delta;
        if (!sameBoot || current < previous) {
            // The cumulative counter restarted. Count the new epoch only.
            delta = current - fallbackForThisBoot;
        } else {
            // Normal same-boot sample, minus fallback steps already committed locally.
            delta = current - previous - fallbackForThisBoot;
        }
        return Math.max(0L, delta);
    }
}
