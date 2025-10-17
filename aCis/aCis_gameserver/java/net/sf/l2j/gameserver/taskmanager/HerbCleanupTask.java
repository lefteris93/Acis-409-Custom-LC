package net.sf.l2j.gameserver.taskmanager;

import java.util.HashSet;
import java.util.Set;

import net.sf.l2j.Config;
import net.sf.l2j.commons.pool.ThreadPool;
import net.sf.l2j.gameserver.model.World;
import net.sf.l2j.gameserver.model.WorldObject;
import net.sf.l2j.gameserver.model.WorldRegion;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.item.instance.ItemInstance;
import net.sf.l2j.gameserver.model.item.kind.Item;
import net.sf.l2j.gameserver.enums.items.EtcItemType;

/**
 * Periodically removes herb items lying on the ground around online players.
 */
public final class HerbCleanupTask {

    private static final HerbCleanupTask INSTANCE = new HerbCleanupTask();

    private HerbCleanupTask() {
        if (!Config.HERB_CLEANUP_ENABLED)
            return;

        final long initialDelayMs = 30_000L; // 30s after GS start
        final long periodMs = Math.max(1, Config.HERB_CLEANUP_INTERVAL_MINUTES) * 60_000L;

        ThreadPool.scheduleAtFixedRate(this::cleanupTick, initialDelayMs, periodMs);
    }

    public static HerbCleanupTask getInstance() {
        return INSTANCE;
    }

    private void cleanupTick() {
        int removed = 0;

        final Set<WorldRegion> regions = new HashSet<>();

        for (Player pl : World.getInstance().getPlayers()) {
            final WorldRegion r = pl.getRegion();
            if (r == null)
                continue;

            regions.add(r);
            regions.addAll(r.getSurroundingRegions());
        }

        if (regions.isEmpty())
            return;

        for (WorldRegion reg : regions) {
            for (WorldObject obj : reg.getObjects()) {
                if (!(obj instanceof ItemInstance))
                    continue;

                final ItemInstance item = (ItemInstance) obj;
                final Item template = item.getItem();
                if (template == null)
                    continue;

                // ✅ Check if it’s a herb
                if (template.getItemType() == EtcItemType.HERB) {
                    item.decayMe(); // remove from world visually
                    World.getInstance().removeObject(item); // remove logically
                    removed++;
                }
            }
        }

        if (removed > 0)
            System.out.println("[HerbCleanupTask] Removed " + removed + " ground herbs.");
    }
}
