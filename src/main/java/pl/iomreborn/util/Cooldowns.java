package pl.iomreborn.util;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** How long each player still has to wait before doing something again. Main thread only. */
public final class Cooldowns {

    /** Expired entries are removed once there are this many, so players who never come back are forgotten. */
    private static final int PRUNE_AT = 64;

    private final Map<UUID, Long> ends = new HashMap<>();
    private final LongSupplier clock;

    public Cooldowns() {
        this(System::nanoTime);
    }

    /** @param clock current time in nanoseconds, like {@link System#nanoTime()} */
    Cooldowns(LongSupplier clock) {
        this.clock = clock;
    }

    /** Makes the player wait {@code seconds} from now; 0 or less does nothing. */
    public void start(UUID player, int seconds) {
        if (seconds <= 0) {
            return;
        }
        long now = clock.getAsLong();
        if (ends.size() >= PRUNE_AT) {
            ends.values().removeIf(end -> end - now <= 0);
        }
        ends.put(player, now + TimeUnit.SECONDS.toNanos(seconds));
    }

    /** Seconds the player still has to wait, rounded up; 0 when they may go on. */
    public long remainingSeconds(UUID player) {
        Long end = ends.get(player);
        if (end == null) {
            return 0;
        }
        long left = end - clock.getAsLong();
        if (left <= 0) {
            ends.remove(player);
            return 0;
        }
        return (left + TimeUnit.SECONDS.toNanos(1) - 1) / TimeUnit.SECONDS.toNanos(1);
    }

    public void clear() {
        ends.clear();
    }

    int size() {
        return ends.size();
    }
}
