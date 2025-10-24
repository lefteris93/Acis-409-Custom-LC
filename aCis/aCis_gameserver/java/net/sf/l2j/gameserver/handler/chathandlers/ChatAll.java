package net.sf.l2j.gameserver.handler.chathandlers;

import net.sf.l2j.gameserver.enums.FloodProtector;
import net.sf.l2j.gameserver.enums.SayType;
import net.sf.l2j.gameserver.handler.IChatHandler;
import net.sf.l2j.gameserver.handler.IVoicedCommandHandler;
import net.sf.l2j.gameserver.handler.VoicedCommandHandler;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.network.serverpackets.CreatureSay;

public class ChatAll implements IChatHandler
{
	private static final SayType[] COMMAND_IDS =
	{
		SayType.ALL
	};
	
	@Override
	public void handleChat(SayType type, Player player, String target, String text)
	{
		if (!player.getClient().performAction(FloodProtector.GLOBAL_CHAT))
			return;
		
		
		
		if (text.startsWith(".")) {
		    String full = text.substring(1).trim();
		    if (!full.isEmpty()) {
		        String command;
		        String params;
		        int space = full.indexOf(' ');
		        if (space >= 0) {
		            command = full.substring(0, space).toLowerCase();
		            params  = full.substring(space + 1).trim();
		        } else {
		            command = full.toLowerCase();
		            params = "";
		        }

		        IVoicedCommandHandler voiced = VoicedCommandHandler.getInstance().getVoicedCommandHandler(command);
		        if (voiced != null) {
		            voiced.useVoicedCommand(player, command + (params.isEmpty() ? "" : " " + params));
		            return;
		        }

		        player.sendMessage("Unknown voiced command: ." + full);
		        return;
		    }
		    return;  // empty command after dot
		}



		
		final CreatureSay cs = new CreatureSay(player, type, text);
		
		player.sendPacket(cs);
		player.forEachKnownTypeInRadius(Player.class, 1250, p -> p.sendPacket(cs));
	}
	
	@Override
	public SayType[] getChatTypeList()
	{
		return COMMAND_IDS;
	}
}