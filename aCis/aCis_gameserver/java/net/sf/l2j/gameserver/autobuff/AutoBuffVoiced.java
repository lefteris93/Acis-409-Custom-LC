package net.sf.l2j.gameserver.autobuff;

import net.sf.l2j.gameserver.autobuff.AutoBuffManager;
import net.sf.l2j.gameserver.handler.IVoicedCommandHandler;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.Config;

public class AutoBuffVoiced implements IVoicedCommandHandler {
    private static final String[] VOICED_COMMANDS = { "autobuff", "autobuffon", "autobuffoff" };
    
    @Override
    public String[] getVoicedCommands() {
        return VOICED_COMMANDS;
    }
    
    @Override
    public void useVoicedCommand(Player activeChar, String command) {
        if (!Config.NEWBIE_BUFFS_ENABLED) {
            activeChar.sendMessage("Newbie Auto-Buffs are currently disabled by the server.");
            return;
        }
        switch (command) {
            case "autobuff":
            case "autobuffon":
                // Enable auto-buff for this player
                if (activeChar.getStatus().getLevel() > Config.NEWBIE_BUFFS_LVL_THRESHOLD) {
                    activeChar.sendMessage("You are above the level limit for newbie buffs.");
                } else {
                    AutoBuffManager.getInstance().startBuff(activeChar);
                }
                break;
            case "autobuffoff":
                // Disable auto-buff for this player
                if (AutoBuffManager.getInstance().isBuffing(activeChar)) {
                    AutoBuffManager.getInstance().stopBuff(activeChar);
                } else {
                    activeChar.sendMessage("Newbie auto-buff is not enabled.");
                }
                break;
        }
    }
}
