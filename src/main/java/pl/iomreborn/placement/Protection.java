package pl.iomreborn.placement;

import org.bukkit.Bukkit;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Collection;
import java.util.function.Consumer;

/**
 * Asks the protection plugins (WorldGuard, GriefPrevention, Lands...) whether a player may change item frames.
 * Hanging or taking down a poster changes many frames, but the server only asks them about the frame that was
 * clicked or hit. For every other frame they get the event a click or a hit on it would cause, and the frame may
 * only be changed if none of them cancelled it. The plugin's own listener ignores these events
 * ({@link #isCheck}). Main thread only.
 */
public final class Protection {

    private final Consumer<Event> events;
    /** The event being sent right now, if any. */
    private Event check;

    public Protection() {
        this(event -> Bukkit.getPluginManager().callEvent(event));
    }

    Protection(Consumer<Event> events) {
        this.events = events;
    }

    /** True for the event this class is sending, so the plugin's own listener leaves it alone. */
    public boolean isCheck(Event event) {
        return event == check;
    }

    /** Whether the player may put a map in every frame, as with a right-click. {@code checked} is skipped. */
    public boolean mayPlace(Player player, EquipmentSlot hand, Collection<ItemFrame> frames, ItemFrame checked) {
        for (ItemFrame frame : frames) {
            if (frame != checked && !allowed(new PlayerInteractEntityEvent(player, frame, hand))) {
                return false;
            }
        }
        return true;
    }

    /** Whether the player may take the map out of every frame, as with a hit. {@code checked} is skipped. */
    public boolean mayTakeOut(Player player, Collection<ItemFrame> frames, ItemFrame checked) {
        for (ItemFrame frame : frames) {
            if (frame != checked && !allowed(hit(player, frame))) {
                return false;
            }
        }
        return true;
    }

    /**
     * The event a hit on the frame causes. Paper marked this constructor for removal: on a server without it, the
     * event of a right-click is sent instead, which protection plugins check the same way in most setups.
     */
    private static Event hit(Player player, ItemFrame frame) {
        try {
            return new EntityDamageByEntityEvent(player, frame, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1.0);
        } catch (LinkageError removed) {
            return new PlayerInteractEntityEvent(player, frame);
        }
    }

    private boolean allowed(Event event) {
        check = event;
        try {
            events.accept(event);
        } finally {
            check = null;
        }
        return !((Cancellable) event).isCancelled();
    }
}
