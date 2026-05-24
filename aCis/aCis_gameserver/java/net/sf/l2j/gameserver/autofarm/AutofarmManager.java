package net.sf.l2j.gameserver.autofarm;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import net.sf.l2j.commons.pool.ThreadPool;
import net.sf.l2j.gameserver.enums.ZoneId;
import net.sf.l2j.gameserver.model.actor.Player;

public enum AutofarmManager {
    INSTANCE;
    
    private final Long iterationSpeedMs = 450L;
    
    private final ConcurrentHashMap<Integer, AutofarmPlayerRoutine> activeFarmers = new ConcurrentHashMap<>();
    private final ScheduledFuture<?> onUpdateTask = ThreadPool.scheduleAtFixedRate(onUpdate(), 1000, iterationSpeedMs);
    
    private Runnable onUpdate() {
        return () -> activeFarmers.forEach((objectId, autofarmPlayerRoutine) -> {
            final Player player = autofarmPlayerRoutine.getPlayer();
            if (!canUseAutofarm(player, false)) {
                stopFarm(player, false);
                return;
            }
            autofarmPlayerRoutine.executeRoutine();
        });
    }

    public boolean canUseAutofarm(Player player, boolean sendMessage) {
        if (player == null)
            return false;

        String reason = null;

        if (!player.isOnline())
            reason = "You cannot autofarm while offline.";
        else if (player.isDead() || player.isAlikeDead())
            reason = "You cannot autofarm while dead.";
        else if (player.isInOlympiadMode())
            reason = "You cannot autofarm while in Olympiad.";
        else if (player.isInObserverMode())
            reason = "You cannot autofarm while observing.";
        else if (player.isInStoreMode())
            reason = "You cannot autofarm while in store mode.";
        else if (player.isInsideZone(ZoneId.PEACE))
            reason = "You cannot autofarm inside a peace zone.";
        else if (player.isInsideZone(ZoneId.SIEGE))
            reason = "You cannot autofarm inside a siege zone.";
        else if (player.isInsideZone(ZoneId.JAIL))
            reason = "You cannot autofarm while jailed.";

        if (reason != null) {
            if (sendMessage)
                player.sendMessage(reason);
            return false;
        }

        return true;
    }

    public void startFarm(Player player){
        if(!canUseAutofarm(player, true))
            return;

        if(isAutofarming(player)) {
            player.sendMessage("You are already autofarming");
            return;
        }
        
        activeFarmers.put(player.getObjectId(), new AutofarmPlayerRoutine(player));
        player.sendMessage("Autofarming activated");
    }
    
    public void stopFarm(Player player){
        stopFarm(player, true);
    }

    public void stopFarm(Player player, boolean sendMessage){
        if (player == null)
            return;

        if(!isAutofarming(player)) {
            if (sendMessage)
                player.sendMessage("You are not autofarming");
            return;
        }

        activeFarmers.remove(player.getObjectId());
        if (sendMessage)
            player.sendMessage("Autofarming deactivated");
    }
    
    public void toggleFarm(Player player){
        if(isAutofarming(player)) {
            stopFarm(player);
            return;
        }
        
        startFarm(player);
    }
    
    public Boolean isAutofarming(Player player){
        return player != null && activeFarmers.containsKey(player.getObjectId());
    }
    
    public void onPlayerLogout(Player player){
        stopFarm(player, false);
    }

    public void onDeath(Player player) {
        stopFarm(player, false);
    }
}