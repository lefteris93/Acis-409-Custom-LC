package net.sf.l2j.gameserver.handler;

import java.util.HashMap;
import java.util.Map;

import net.sf.l2j.gameserver.autofarm.AutofarmCommandHandler;
import net.sf.l2j.gameserver.autopot.AutoPotVoiced;
import net.sf.l2j.gameserver.autobuff.AutoBuffVoiced;

/**
 * Central dispatcher for voiced commands (text starting with '.').
 * Stores handlers by the full, lower-cased command key, e.g.:
 *  - "autofarm"
 *  - "autofarm on"
 *  - "autofarm off"
 *  - "autofarmon"
 *  - "autofarmoff"
 */
public final class VoicedCommandHandler
{
    private static final Map<String, IVoicedCommandHandler> COMMANDS = new HashMap<>();

    private static final VoicedCommandHandler INSTANCE = new VoicedCommandHandler();
    public static VoicedCommandHandler getInstance() { return INSTANCE; }

    private VoicedCommandHandler()
    {
        // Register all voiced handlers here.
        registerVoicedCommand(new AutofarmCommandHandler());
        registerVoicedCommand(new AutoPotVoiced());
        registerVoicedCommand(new AutoBuffVoiced());  // Register our new auto-buff handler
    }

    public void registerVoicedCommand(IVoicedCommandHandler handler)
    {
        if (handler == null) return;
        final String[] cmds = handler.getVoicedCommands();
        if (cmds == null) return;

        for (String c : cmds)
        {
            if (c == null || c.isEmpty()) continue;
            COMMANDS.put(c.toLowerCase(), handler);
        }
    }

    /**
     * Returns a handler by FULL key (already lower-cased).
     * Example keys: "autofarm", "autofarm on", "autofarm off", "autofarmon", "autofarmoff".
     */
    public IVoicedCommandHandler getVoicedCommandHandler(String fullKeyLower)
    {
        if (fullKeyLower == null) return null;
        return COMMANDS.get(fullKeyLower);
    }
    
    public IVoicedCommandHandler getVoicedCommand(String command) {
        return getVoicedCommandHandler(command);
    }


    public int size()
    {
        return COMMANDS.size();
    }
}
