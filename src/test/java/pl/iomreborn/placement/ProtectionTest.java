package pl.iomreborn.placement;

import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtectionTest {

    /** A stand-in for a server object; the events only keep it, so nothing else has to work. */
    @SuppressWarnings("unchecked")
    private static <T> T fake(Class<T> type) {
        return (T) Proxy.newProxyInstance(ProtectionTest.class.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getSimpleName();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private final Player player = fake(Player.class);
    private final ItemFrame clicked = fake(ItemFrame.class);
    private final ItemFrame free = fake(ItemFrame.class);
    private final ItemFrame claimed = fake(ItemFrame.class);

    /** What the protection plugins were asked about. */
    private final List<Event> sent = new ArrayList<>();

    /** Protection plugins that refuse every change to the given frames. */
    private Protection refusing(Set<ItemFrame> protectedFrames) {
        return new Protection(event -> {
            sent.add(event);
            Entity target = event instanceof PlayerInteractEntityEvent click
                    ? click.getRightClicked() : ((EntityDamageByEntityEvent) event).getEntity();
            if (protectedFrames.contains(target)) {
                ((Cancellable) event).setCancelled(true);
            }
        });
    }

    @Test
    void asksAboutEveryFrameButTheClickedOne() {
        Protection protection = refusing(Set.of());
        assertTrue(protection.mayPlace(player, EquipmentSlot.OFF_HAND, List.of(clicked, free, claimed), clicked));
        assertEquals(2, sent.size(), "the click on the first frame was checked by the server already");
        PlayerInteractEntityEvent click = (PlayerInteractEntityEvent) sent.get(0);
        assertSame(player, click.getPlayer());
        assertSame(free, click.getRightClicked());
        assertEquals(EquipmentSlot.OFF_HAND, click.getHand(), "the same hand as the real click");

        sent.clear();
        assertTrue(protection.mayTakeOut(player, List.of(free, clicked, claimed), clicked));
        assertEquals(2, sent.size());
        EntityDamageByEntityEvent hit = (EntityDamageByEntityEvent) sent.get(0);
        assertSame(player, hit.getDamager(), "the protection plugins see who hits the frame");
        assertSame(free, hit.getEntity());
    }

    @Test
    void oneProtectedFrameStopsTheWholePoster() {
        Protection protection = refusing(Set.of(claimed));
        assertFalse(protection.mayPlace(player, EquipmentSlot.HAND, List.of(clicked, claimed, free), clicked));
        assertEquals(1, sent.size(), "no need to ask about the frames after a refused one");

        assertFalse(protection.mayTakeOut(player, List.of(clicked, free, claimed), clicked));
        assertTrue(protection.mayTakeOut(player, List.of(clicked, free), clicked));
        assertTrue(protection.mayPlace(player, EquipmentSlot.HAND, List.of(claimed), claimed),
                "the clicked frame itself is left to the server");
    }

    @Test
    void recognizesOnlyTheEventItIsSending() {
        List<Boolean> recognized = new ArrayList<>();
        Protection[] protection = new Protection[1];
        protection[0] = new Protection(event -> {
            sent.add(event);
            recognized.add(protection[0].isCheck(event));
        });
        protection[0].mayPlace(player, EquipmentSlot.HAND, List.of(free), clicked);
        protection[0].mayTakeOut(player, List.of(free), clicked);
        assertEquals(List.of(true, true), recognized, "the plugin's own listener can tell them apart");
        assertFalse(protection[0].isCheck(sent.get(0)), "but not once they have been sent");
        assertFalse(protection[0].isCheck(new PlayerInteractEntityEvent(player, free)), "nor real clicks");
    }
}
