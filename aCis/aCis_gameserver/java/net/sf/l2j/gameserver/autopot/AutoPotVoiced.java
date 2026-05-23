package net.sf.l2j.gameserver.autopot;

import net.sf.l2j.Config;
import net.sf.l2j.gameserver.handler.IVoicedCommandHandler;
import net.sf.l2j.gameserver.model.actor.Player;

public final class AutoPotVoiced implements IVoicedCommandHandler
{
    private static final String[] VOICED_COMMANDS = {
        "autopot",
        "autohp",
        "autocp",
        "automp",
        "autostatus"
    };

    @Override
    public String[] getVoicedCommands()
    {
        return VOICED_COMMANDS;
    }

    /**
     * The 'command' argument will be either just the root (e.g. "autopot")
     * or the full line (e.g. "autopot on" / "autohp 55") depending on how
     * the caller forwards it. We handle both.
     */
    @Override
    public void useVoicedCommand(Player activeChar, String command)
    {
        if (activeChar == null)
            return;

        if (!Config.AUTOPOT_ENABLED)
        {
            activeChar.sendMessage("AutoPot is disabled on this server.");
            return;
        }

        // Normalize and split once. Examples:
        // "autopot on"   -> cmd="autopot", args="on"
        // "autohp 55"    -> cmd="autohp",  args="55"
        // "autostatus"   -> cmd="autostatus", args=""
        final String line = command == null ? "" : command.trim();
        if (line.isEmpty())
            return;

        final String lower = line.toLowerCase();
        final int sp = lower.indexOf(' ');
        final String cmd  = (sp == -1) ? lower : lower.substring(0, sp);
        final String args = (sp == -1) ? ""     : line.substring(sp + 1).trim(); // keep original case for numbers

        final AutoPotState st = AutoPotService.getInstance().getOrCreateState(activeChar);

        switch (cmd)
        {
            case "autopot":
                handleAutoPot(activeChar, st, args);
                break;

            case "autohp":
                handleThreshold(activeChar, st, "hp", args);
                break;

            case "autocp":
                handleThreshold(activeChar, st, "cp", args);
                break;

            case "automp":
                handleThreshold(activeChar, st, "mp", args);
                break;

            case "autostatus":
                showStatus(activeChar, st);
                break;

            default:
                // Not our command.
                break;
        }
    }

    private void handleAutoPot(Player pc, AutoPotState st, String args)
    {
        if (args == null || args.isEmpty())
        {
            pc.sendMessage("Usage: .autopot on|off   or   .autopot hp|cp|mp on|off");
            return;
        }

        final String[] tok = args.trim().toLowerCase().split("\\s+");
        if (tok.length == 1)
        {
            final Boolean b = parseOnOff(tok[0]);
            if (b == null)
            {
                pc.sendMessage("Usage: .autopot on|off   or   .autopot hp|cp|mp on|off");
                return;
            }
            st.setEnabledGlobal(b);
            st.save(pc);
            pc.sendMessage("AutoPot global: " + (b ? "ON" : "OFF"));
            return;
        }

        // .autopot hp|cp|mp on|off
        final String res = tok[0];
        final Boolean b = parseOnOff(tok[1]);
        if (b == null)
        {
            pc.sendMessage("Usage: .autopot hp|cp|mp on|off");
            return;
        }

        switch (res)
        {
            case "hp": st.setEnabledHP(b); break;
            case "cp": st.setEnabledCP(b); break;
            case "mp": st.setEnabledMP(b); break;
            default:
                pc.sendMessage("Unknown target '" + res + "'. Use hp/cp/mp.");
                return;
        }

        st.save(pc);
        pc.sendMessage("AutoPot " + res.toUpperCase() + ": " + (b ? "ON" : "OFF"));
    }

    private void handleThreshold(Player pc, AutoPotState st, String which, String args)
    {
        if (args == null || args.isEmpty())
        {
            pc.sendMessage("Usage: .auto" + which + " <1-99>");
            return;
        }

        int v;
        try { v = Integer.parseInt(args.trim()); } catch (NumberFormatException e) { v = -1; }
        if (v < 1 || v > 99)
        {
            pc.sendMessage("Value must be between 1 and 99.");
            return;
        }

        switch (which)
        {
            case "hp": st.setHpPct(v); break;
            case "cp": st.setCpPct(v); break;
            case "mp": st.setMpPct(v); break;
        }
        st.save(pc);
        pc.sendMessage("AutoPot " + which.toUpperCase() + " threshold set to " + v + "%.");
    }

    private void showStatus(Player pc, AutoPotState st)
    {
        pc.sendMessage(String.format(
            "AutoPot: %s | HP: %s | CP: %s | MP: %s",
            st.isEnabledGlobal() ? "ON" : "OFF",
            st.isEnabledHP() ? (st.getHpPct() + "%") : "OFF",
            st.isEnabledCP() ? (st.getCpPct() + "%") : "OFF",
            st.isEnabledMP() ? (st.getMpPct() + "%") : "OFF"
        ));
    }

    private static Boolean parseOnOff(String s)
    {
        if (s == null) return null;
        switch (s.toLowerCase())
        {
            case "on": case "true": case "1":  return true;
            case "off": case "false": case "0": return false;
            default: return null;
        }
    }
}
