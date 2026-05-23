package net.sf.l2j.gameserver.autobuff;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;

import net.sf.l2j.Config;
import net.sf.l2j.commons.pool.ThreadPool;

import net.sf.l2j.gameserver.data.SkillTable;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.skills.L2Skill;
import net.sf.l2j.gameserver.model.holder.IntIntHolder;

public class AutoBuffManager {
    private static final AutoBuffManager INSTANCE = new AutoBuffManager();
    public static AutoBuffManager getInstance() {
        return INSTANCE;
    }

    // Active auto-buff tasks mapped by player object ID
    private final ConcurrentHashMap<Integer, ScheduledFuture<?>> activeBuffTasks = new ConcurrentHashMap<>();

    public void startBuff(Player player) {
        if (activeBuffTasks.containsKey(player.getObjectId())) {
            player.sendMessage("Newbie auto-buff is already enabled.");
            return;
        }

        // Apply buffs immediately
        giveNewbieBuffs(player);

        // Schedule periodic buffs
        ScheduledFuture<?> task = ThreadPool.scheduleAtFixedRate(() -> {
            if (!player.isOnline() || player.getStatus().getLevel() > Config.NEWBIE_BUFFS_LVL_THRESHOLD) {
                stopBuff(player, false);
                return;
            }
            giveNewbieBuffs(player);
            player.sendMessage("Newbie buffs have been re-applied.");
        }, Config.NEWBIE_BUFFS_INTERVAL * 1000L, Config.NEWBIE_BUFFS_INTERVAL * 1000L);

        activeBuffTasks.put(player.getObjectId(), task);
        player.getMemos().set("AutoBuff", true);
        player.sendMessage("Newbie auto-buff enabled. You will receive buffs every " + (Config.NEWBIE_BUFFS_INTERVAL / 60) + " minutes.");
    }

    public void stopBuff(Player player) {
        stopBuff(player, true);
    }

    public void stopBuff(Player player, boolean sendMessage) {
        ScheduledFuture<?> task = activeBuffTasks.remove(player.getObjectId());
        if (task != null) {
            task.cancel(false);
        }
        player.getMemos().unset("AutoBuff");
        if (sendMessage) {
            player.sendMessage("Newbie auto-buff disabled.");
        }
    }

    public boolean isBuffing(Player player) {
        return activeBuffTasks.containsKey(player.getObjectId());
    }

    private void giveNewbieBuffs(Player player) {
        IntIntHolder[] buffs = player.isMageClass()
            ? Config.NEWBIE_BUFFS_MAGE_SKILLS
            : Config.NEWBIE_BUFFS_FIGHTER_SKILLS;

        for (IntIntHolder skillInfo : buffs) {
            int skillId = skillInfo.getId();
            int skillLevel = skillInfo.getValue();
            L2Skill skill = SkillTable.getInstance().getInfo(skillId, skillLevel);
            if (skill != null) {
            	skill.getEffects(player, player); // Apply buff instantly
            }
        }
    }
} 
