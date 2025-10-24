package net.sf.l2j.gameserver.handler.admincommandhandlers;

import java.util.List;
import java.util.StringTokenizer;

import net.sf.l2j.commons.data.Pagination;
import net.sf.l2j.commons.lang.StringUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import net.sf.l2j.gameserver.data.manager.FenceManager;
import net.sf.l2j.gameserver.data.manager.SpawnManager;
import net.sf.l2j.gameserver.data.xml.AdminData;
import net.sf.l2j.gameserver.data.xml.NpcData;
import net.sf.l2j.gameserver.handler.IAdminCommandHandler;
import net.sf.l2j.gameserver.model.World;
import net.sf.l2j.gameserver.model.WorldObject;
import net.sf.l2j.gameserver.model.actor.Npc;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.actor.instance.Fence;
import net.sf.l2j.gameserver.model.actor.template.NpcTemplate;
import net.sf.l2j.gameserver.model.spawn.ASpawn;
import net.sf.l2j.gameserver.model.spawn.Spawn;
import net.sf.l2j.gameserver.network.SystemMessageId;
import net.sf.l2j.gameserver.network.serverpackets.NpcHtmlMessage;
import net.sf.l2j.gameserver.network.serverpackets.SystemMessage;

import net.sf.l2j.commons.pool.ConnectionPool;
import net.sf.l2j.gameserver.model.location.SpawnLocation;

public class AdminSpawn implements IAdminCommandHandler
{
	private static final String[] ADMIN_COMMANDS =
	{
		"admin_list_spawns",
		"admin_spawn",
		"admin_delete",
		"admin_unspawnall",
		"admin_respawnall",
		"admin_spawnfence",
		"admin_deletefence",
		"admin_listfence",
		"admin_cspawn",
	    "admin_cdelete"
	};
	
	private static final String SQL_INSERT_CUSTOM =
		    "INSERT INTO custom_npc_spawn (npc_id, x, y, z, heading, respawn) VALUES (?, ?, ?, ?, ?, ?)";
	

	private static final String SQL_DELETE_CUSTOM_BY_POS =
		    "DELETE FROM custom_npc_spawn " +
		    "WHERE npc_id=? AND x=? AND y=? AND z=? " +
		    "ORDER BY id DESC LIMIT 1";

		
		private int insertCustomSpawn(int npcId, int x, int y, int z, int heading, int respawnSec, String comment) throws Exception {
		    try (Connection con = ConnectionPool.getConnection();
		         PreparedStatement ps = con.prepareStatement(SQL_INSERT_CUSTOM, Statement.RETURN_GENERATED_KEYS)) {

		        ps.setInt(1, npcId);
		        ps.setInt(2, x);
		        ps.setInt(3, y);
		        ps.setInt(4, z);
		        ps.setInt(5, heading);
		        ps.setInt(6, Math.max(0, respawnSec));
		        ps.setString(7, comment == null ? "" : comment);

		        ps.executeUpdate();

		        try (ResultSet rs = ps.getGeneratedKeys()) {
		            if (rs.next())
		                return rs.getInt(1);
		        }
		    }
		    return 0;
		}

	
	@Override
	public void useAdminCommand(String command, Player player)
	{
		if (command.startsWith("admin_list_spawns"))
		{
			final StringTokenizer st = new StringTokenizer(command, " ");
			st.nextToken();
			
			int npcId = 0;
			
			final String entry = (st.hasMoreTokens()) ? st.nextToken() : null;
			final int page = (st.hasMoreTokens()) ? Integer.parseInt(st.nextToken()) : 1;
			
			if (entry == null)
			{
				final Npc npc = getTarget(Npc.class, player, false);
				if (npc == null)
				{
					player.sendPacket(SystemMessageId.INVALID_TARGET);
					return;
				}
				
				npcId = npc.getNpcId();
			}
			else if (StringUtil.isDigit(entry))
				npcId = Integer.parseInt(entry);
			else
			{
				final NpcTemplate template = NpcData.getInstance().getTemplateByName(entry);
				if (template != null)
					npcId = template.getNpcId();
			}
			
			if (npcId == 0)
			{
				player.sendPacket(SystemMessageId.INVALID_TARGET);
				return;
			}
			
			int row = 0 + (8 * (page - 1));
			
			// Generate data.
			final Pagination<Npc> list = new Pagination<>(World.getInstance().getNpcs(npcId).stream(), page, PAGE_LIMIT_8);
			list.append("<html><body>");
			
			for (Npc npc : list)
			{
				list.append((row % 2) == 0 ? "<table width=280 height=41 bgcolor=000000><tr>" : "<table width=280 height=41><tr>");
				list.append("<td><a action=\"bypass -h admin_teleport ", npc.getX(), " ", npc.getY(), " ", npc.getZ(), "\">", row);
				
				final ASpawn spawn = npc.getSpawn();
				if (spawn == null)
					list.append(" - (", npc.getPosition(), ")", "</a>");
				else
					list.append(" - ", spawn, "</a><br1>", spawn.getDescription());
				
				list.append("</td></tr></table><img src=\"L2UI.SquareGray\" width=280 height=1>");
				
				row++;
			}
			
			list.generateSpace(42);
			list.generatePages("bypass admin_list_spawns " + npcId + " %page%");
			list.append("</body></html>");
			
			final NpcHtmlMessage html = new NpcHtmlMessage(0);
			html.setHtml(list.getContent());
			player.sendPacket(html);
		}
		else if (command.startsWith("admin_unspawnall"))
		{
			World.toAllOnlinePlayers(SystemMessage.getSystemMessage(SystemMessageId.NPC_SERVER_NOT_OPERATING));
			SpawnManager.getInstance().despawn();
			World.getInstance().deleteVisibleNpcSpawns();
			AdminData.getInstance().broadcastMessageToGMs("NPCs' unspawn is now complete.");
		}
		else if (command.startsWith("admin_respawnall"))
		{
			// make sure all spawns are deleted
			SpawnManager.getInstance().despawn();
			World.getInstance().deleteVisibleNpcSpawns();
			
			// now respawn all
			NpcData.getInstance().reload();
			SpawnManager.getInstance().reload();
			AdminData.getInstance().broadcastMessageToGMs("NPCs' respawn is now complete.");
		}
		else if (command.startsWith("admin_spawnfence"))
		{
			StringTokenizer st = new StringTokenizer(command, " ");
			try
			{
				st.nextToken();
				int type = Integer.parseInt(st.nextToken());
				int sizeX = (Integer.parseInt(st.nextToken()) / 100) * 100;
				int sizeY = (Integer.parseInt(st.nextToken()) / 100) * 100;
				int height = 1;
				if (st.hasMoreTokens())
					height = Math.min(Integer.parseInt(st.nextToken()), 3);
				
				FenceManager.getInstance().addFence(player.getX(), player.getY(), player.getZ(), type, sizeX, sizeY, height);
				
				listFences(player);
			}
			catch (Exception e)
			{
				player.sendMessage("Usage: //spawnfence <type> <width> <length> [height]");
			}
		}
		else if (command.startsWith("admin_deletefence"))
		{
			StringTokenizer st = new StringTokenizer(command, " ");
			st.nextToken();
			try
			{
				final WorldObject worldObject = World.getInstance().getObject(Integer.parseInt(st.nextToken()));
				if (worldObject instanceof Fence fence)
				{
					FenceManager.getInstance().removeFence(fence);
					
					if (st.hasMoreTokens())
						listFences(player);
				}
				else
					player.sendPacket(SystemMessageId.INVALID_TARGET);
			}
			catch (Exception e)
			{
				player.sendMessage("Usage: //deletefence <objectId>");
			}
		}
		else if (command.startsWith("admin_listfence"))
			listFences(player);
		else if (command.startsWith("admin_spawn"))
		{
			StringTokenizer st = new StringTokenizer(command, " ");
			try
			{
				final String cmd = st.nextToken();
				final String idOrName = st.nextToken();
				final int respawnTime = (st.hasMoreTokens()) ? Integer.parseInt(st.nextToken()) : 60;
				
				final WorldObject targetWorldObject = getTarget(WorldObject.class, player, true);
				
				NpcTemplate template;
				
				// First parameter was an ID number
				if (idOrName.matches("[0-9]*"))
					template = NpcData.getInstance().getTemplate(Integer.parseInt(idOrName));
				// First parameter wasn't just numbers, so go by name not ID
				else
					template = NpcData.getInstance().getTemplateByName(idOrName.replace('_', ' '));
				
				try
				{
					final Spawn spawn = new Spawn(template);
					spawn.setLoc(targetWorldObject.getPosition());
					spawn.setRespawnDelay(respawnTime);
					spawn.doSpawn(false);
					
					player.sendMessage("You spawned " + template.getName() + ". - Cmd: " + cmd);
					
				}
				catch (Exception e)
				{
					player.sendPacket(SystemMessageId.APPLICANT_INFORMATION_INCORRECT);
				}
			}
			catch (Exception e)
			{
				sendFile(player, "spawns.htm");
			}
		}
		else if (command.startsWith("admin_delete"))
		{
			// Target must be a Npc.
			final WorldObject targetWorldObject = player.getTarget();
			if (!(targetWorldObject instanceof Npc targetNpc))
			{
				player.sendPacket(SystemMessageId.INVALID_TARGET);
				return;
			}
			
			// Npc ASpawn must be Spawn type.
			final ASpawn spawn = targetNpc.getSpawn();
			if (!(spawn instanceof Spawn))
			{
				player.sendPacket(SystemMessageId.INVALID_TARGET);
				return;
			}
			
			// Delete the Npc.
			targetNpc.deleteMe();
			
			// Delete the Spawn entry.
			SpawnManager.getInstance().deleteSpawn((Spawn) spawn);
			
			// Send Player log.
			player.sendMessage("You deleted " + targetNpc.getName() + ".");
		}
		else if (command.startsWith("admin_cspawn"))
		{
		    // Usage: //cspawn <npcId|name> [respawnSec]
		    final StringTokenizer st = new StringTokenizer(command, " ");
		    st.nextToken(); // skip "admin_cspawn"

		    if (!st.hasMoreTokens())
		    {
		        player.sendMessage("Usage: //cspawn <npcId|name> [respawnSec]");
		        return;
		    }

		    final String idOrName = st.nextToken();
		    final int respawnSec = (st.hasMoreTokens() ? Integer.parseInt(st.nextToken()) : 60);

		    // resolve template by id or by name
		    final NpcTemplate template = idOrName.matches("\\d+")
		        ? NpcData.getInstance().getTemplate(Integer.parseInt(idOrName))
		        : NpcData.getInstance().getTemplateByName(idOrName.replace('_', ' '));

		    if (template == null)
		    {
		        player.sendPacket(SystemMessageId.APPLICANT_INFORMATION_INCORRECT);
		        player.sendMessage("Unknown NPC: " + idOrName);
		        return;
		    }

		    // position: use player's current position
		    // (If you prefer "target position", replace 'player' with 'getTarget(WorldObject.class, player, true)')
		    final int x = player.getX();
		    final int y = player.getY();
		    final int z = player.getZ();
		    final int heading = player.getHeading();

		    // 1) spawn now
		    try
		    {
		        final Spawn spawn = new Spawn(template);
		        // aCis 409 Spawn expects a SpawnLocation; set without heading (engine handles it on spawn).
		        spawn.setLoc(new net.sf.l2j.gameserver.model.location.SpawnLocation(x, y, z, heading));
		        spawn.setRespawnDelay(respawnSec);
		        spawn.doSpawn(false);

		        player.sendMessage("Spawned " + template.getName() + " (id " + template.getNpcId() + ") with respawn " + respawnSec + "s.");
		    }
		    catch (Exception e)
		    {
		        player.sendPacket(SystemMessageId.APPLICANT_INFORMATION_INCORRECT);
		        player.sendMessage("Spawn failed: " + e.getMessage());
		        return;
		    }

		    // 2) persist to DB (single row)
		    try (java.sql.Connection con = net.sf.l2j.commons.pool.ConnectionPool.getConnection();
		         java.sql.PreparedStatement ps = con.prepareStatement(SQL_INSERT_CUSTOM))
		    {
		        ps.setInt(1, template.getNpcId());
		        ps.setInt(2, x);
		        ps.setInt(3, y);
		        ps.setInt(4, z);
		        ps.setInt(5, heading);
		        ps.setInt(6, respawnSec);
		        ps.executeUpdate();
		    }
		    catch (Exception e)
		    {
		        player.sendMessage("DB insert into custom_npc_spawn failed: " + e.getMessage());
		        e.printStackTrace();
		    }
		}
		else if (command.startsWith("admin_cdelete"))
		{
		    // Target must be an NPC.
		    final WorldObject targetObj = player.getTarget();
		    if (!(targetObj instanceof Npc targetNpc))
		    {
		        player.sendPacket(SystemMessageId.INVALID_TARGET);
		        return;
		    }

		    // Try to delete DB row that matches THIS NPCs id and location.
		    // We use the current world position; this matches what we saved on cspawn.
		    final int npcId = targetNpc.getNpcId();
		    final int x = targetNpc.getX();
		    final int y = targetNpc.getY();
		    final int z = targetNpc.getZ();

		    int dbDeleted = 0;
		    try (Connection con = ConnectionPool.getConnection();
		         PreparedStatement ps = con.prepareStatement(SQL_DELETE_CUSTOM_BY_POS))
		    {
		        ps.setInt(1, npcId);
		        ps.setInt(2, x);
		        ps.setInt(3, y);
		        ps.setInt(4, z);
		        dbDeleted = ps.executeUpdate();
		    }
		    catch (Exception e)
		    {
		        player.sendMessage("DB delete failed: " + e.getMessage());
		        e.printStackTrace();
		        return;
		    }

		    // Now remove the NPC from the world and its Spawn entry if its a direct Spawn.
		    final ASpawn aSpawn = targetNpc.getSpawn();

		    // Delete the NPC object.
		    targetNpc.deleteMe();

		    // If its a normal Spawn (not MultiSpawn/NpcMaker), remove the individual spawn reference.
		    if (aSpawn instanceof Spawn s)
		        SpawnManager.getInstance().deleteSpawn(s);

		    if (dbDeleted > 0)
		        player.sendMessage("Custom spawn entry deleted from DB and NPC removed.");
		    else
		        player.sendMessage("NPC removed. No matching DB row found (was it not saved via //cspawn?).");
		}


	}
	
	@Override
	public String[] getAdminCommandList()
	{
		return ADMIN_COMMANDS;
	}
	
	private static void listFences(Player player)
	{
		final List<Fence> fences = FenceManager.getInstance().getFences();
		final StringBuilder sb = new StringBuilder();
		
		sb.append("<html><body>Total Fences: " + fences.size() + "<br><br>");
		for (Fence fence : fences)
			sb.append("<a action=\"bypass -h admin_deletefence " + fence.getObjectId() + " 1\">Fence: " + fence.getObjectId() + " [" + fence.getX() + " " + fence.getY() + " " + fence.getZ() + "]</a><br>");
		sb.append("</body></html>");
		
		final NpcHtmlMessage html = new NpcHtmlMessage(0);
		html.setHtml(sb.toString());
		player.sendPacket(html);
	}
}