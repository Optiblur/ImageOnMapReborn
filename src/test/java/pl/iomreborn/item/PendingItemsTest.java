package pl.iomreborn.item;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PendingItemsTest {

    @Test
    void keepsAtMostTheLimitForEachPlayer() {
        PendingItems pending = new PendingItems();
        UUID player = UUID.randomUUID();
        for (int i = 0; i < PendingItems.MAX_PER_PLAYER; i++) {
            assertTrue(pending.add(player, new ItemStack(Material.FILLED_MAP)));
        }
        assertFalse(pending.add(player, new ItemStack(Material.FILLED_MAP)), "one item too many is not kept");
        assertEquals(PendingItems.MAX_PER_PLAYER, pending.size(player));

        UUID other = UUID.randomUUID();
        assertTrue(pending.add(other, new ItemStack(Material.FILLED_MAP)), "the limit is for each player");
        assertEquals(1, pending.size(other));
    }
}
