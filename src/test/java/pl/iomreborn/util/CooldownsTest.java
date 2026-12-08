package pl.iomreborn.util;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CooldownsTest {

    private long now = 123_456_789L;
    private final Cooldowns cooldowns = new Cooldowns(() -> now);

    private void advance(long millis) {
        now += TimeUnit.MILLISECONDS.toNanos(millis);
    }

    @Test
    void countsDownTheWholeSecondsLeft() {
        UUID player = UUID.randomUUID();
        assertEquals(0, cooldowns.remainingSeconds(player), "nothing to wait for at first");
        cooldowns.start(player, 5);
        assertEquals(5, cooldowns.remainingSeconds(player));
        advance(200);
        assertEquals(5, cooldowns.remainingSeconds(player), "4.8 s are shown as 5 s");
        advance(3900);
        assertEquals(1, cooldowns.remainingSeconds(player));
        advance(900);
        assertEquals(0, cooldowns.remainingSeconds(player));
        assertEquals(0, cooldowns.size(), "a finished wait is forgotten");
    }

    @Test
    void eachPlayerWaitsForThemselves() {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        cooldowns.start(first, 10);
        advance(4000);
        cooldowns.start(second, 10);
        assertEquals(6, cooldowns.remainingSeconds(first));
        assertEquals(10, cooldowns.remainingSeconds(second));
    }

    @Test
    void zeroSecondsMeansNoWaiting() {
        UUID player = UUID.randomUUID();
        cooldowns.start(player, 0);
        assertEquals(0, cooldowns.remainingSeconds(player));
        assertEquals(0, cooldowns.size());
    }

    @Test
    void playersWhoNeverComeBackAreForgotten() {
        for (int i = 0; i < 200; i++) {
            cooldowns.start(UUID.randomUUID(), 1);
            assertTrue(cooldowns.size() <= 64, "expired waits are removed instead of piling up");
            advance(2000);
        }
    }
}
