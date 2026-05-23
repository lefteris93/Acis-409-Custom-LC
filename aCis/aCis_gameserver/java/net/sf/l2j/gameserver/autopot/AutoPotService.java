package net.sf.l2j.gameserver.autopot;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import net.sf.l2j.Config;
import net.sf.l2j.gameserver.enums.ZoneId;
import net.sf.l2j.gameserver.handler.IItemHandler;
import net.sf.l2j.gameserver.handler.ItemHandler;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.item.instance.ItemInstance;
import net.sf.l2j.gameserver.model.item.kind.Item;
import net.sf.l2j.gameserver.model.item.kind.EtcItem;
import net.sf.l2j.commons.pool.ThreadPool;

public final class AutoPotService {
    private static final AutoPotService INSTANCE = new AutoPotService();

    public static AutoPotService getInstance() {
        return INSTANCE;
    }

    private final Map<Player, AutoPotState> _states = new ConcurrentHashMap<>();

    private AutoPotService() {
        long period = Math.max(100L, Config.AUTOPOT_MIN_CHECK_MS);
        ThreadPool.scheduleAtFixedRate(this::tick, period, period);
    }

    public void onPlayerLogin(Player player) {
        if (player == null) return;
        AutoPotState state = AutoPotState.load(player);
        _states.put(player, state);
    }

    public void onPlayerLogout(Player player) {
        if (player == null) return;
        AutoPotState state = _states.remove(player);
        if (state != null) {
            state.save(player);
        }
    }

    public AutoPotState getOrCreateState(Player player) {
        return _states.computeIfAbsent(player, p -> AutoPotState.load(p));
    }

    private void tick() {
        if (!Config.AUTOPOT_ENABLED) return;

        final long now = System.currentTimeMillis();
        for (Player player : _states.keySet().toArray(new Player[0])) {
            try {
                if (player == null || !player.isOnline()) {
                    _states.remove(player);
                    continue;
                }
                AutoPotState state = _states.get(player);
                if (state == null) continue;

                if ((now - state.getLastTick()) < 0) continue;
                state.setLastTick(now);

                if (!state.isAllowedToRunFor(player)) continue;
                if (isBlockedByContext(player)) continue;

                if (state.isEnabledCP()) maybeUseCp(player, state, now);
                if (state.isEnabledHP()) maybeUseHp(player, state, now);
                if (state.isEnabledMP()) maybeUseMp(player, state, now);

            } catch (Throwable t) {
                t.printStackTrace();
            }
        }
    }

    private boolean isBlockedByContext(Player player) {
        if (Config.AUTOPOT_BLOCK_IN_OLYMPIAD && player.isInOlympiadMode()) return true;
        //if (Config.AUTOPOT_BLOCK_IN_EVENTS && player.isInEvent()) return true;
        if (Config.AUTOPOT_BLOCK_IN_DUEL && player.isInDuel()) return true;
        if (Config.AUTOPOT_BLOCK_IN_PEACE && player.isInsideZone(ZoneId.PEACE)) return true;
        if (Config.AUTOPOT_BLOCK_IN_SIEGE && player.isInsideZone(ZoneId.SIEGE)) return true;
        if (Config.AUTOPOT_BLOCK_IF_STORE_OR_CRAFT && (player.isInStoreMode() || player.isCrafting())) return true;
        return false;
    }

    private void maybeUseHp(Player player, AutoPotState state, long now) {
        if (!state.canUseHpNow(now)) return;
        double hpPct = percent(player.getStatus().getHp(), player.getStatus().getMaxHp());
        if (hpPct > state.getHpPct()) return;

        ItemInstance item = findFirstUsable(player, Config.AUTOPOT_HP_ITEMS);
        if (item == null) return;

        if (useItem(player, item)) {
            state.markHpUsed(now);
        }
    }

    private void maybeUseCp(Player player, AutoPotState state, long now) {
        if (!state.canUseCpNow(now)) return;
        double cpPct = percent(player.getStatus().getCp(), player.getStatus().getMaxCp());
        if (cpPct > state.getCpPct()) return;

        ItemInstance item = findFirstUsable(player, Config.AUTOPOT_CP_ITEMS);
        if (item == null) return;

        if (useItem(player, item)) {
            state.markCpUsed(now);
        }
    }

    private void maybeUseMp(Player player, AutoPotState state, long now) {
        if (!state.canUseMpNow(now)) return;
        double mpPct = percent(player.getStatus().getMp(), player.getStatus().getMaxMp());
        if (mpPct > state.getMpPct()) return;

        ItemInstance item = findFirstUsable(player, Config.AUTOPOT_MP_ITEMS);
        if (item == null) return;

        if (useItem(player, item)) {
            state.markMpUsed(now);
        }
    }

    private static double percent(double cur, double max) {
        if (max <= 0) return 100.0;
        return (cur * 100.0) / max;
    }

    private ItemInstance findFirstUsable(Player player, List<Integer> ids) {
        if (ids == null || ids.isEmpty()) return null;
        for (int id : ids) {
            if (id <= 0) continue;
            ItemInstance ii = player.getInventory().getItemByItemId(id);
            if (ii == null || ii.getCount() <= 0) continue;
            if (!canUseNow(player)) continue;
            return ii;
        }
        return null;
    }

    private boolean canUseNow(Player player) {
        if (player.isAlikeDead() || player.isDead()) return false;
        if (player.isMuted()) return false;
        if (player.isOutOfControl()) return false;
        if (player.getCast().isCastingNow()) return false;
        return true;
    }

    private boolean useItem(Player player, ItemInstance itemInstance) {
        if (itemInstance == null) return false;

        Item item = itemInstance.getItem();
        if (!(item instanceof EtcItem)) {
            // continue; many potions are normal etc
        }

        IItemHandler handler = ItemHandler.getInstance().getHandler(itemInstance.getItem());
        if (handler == null) return false;

        try {
            handler.useItem(player, itemInstance, false);
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}
