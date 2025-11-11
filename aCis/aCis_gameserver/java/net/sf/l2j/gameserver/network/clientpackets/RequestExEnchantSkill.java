package net.sf.l2j.gameserver.network.clientpackets;

import net.sf.l2j.commons.random.Rnd;

import net.sf.l2j.Config;
import net.sf.l2j.gameserver.data.SkillTable;
import net.sf.l2j.gameserver.data.xml.SkillTreeData;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.actor.instance.Folk;
import net.sf.l2j.gameserver.model.holder.skillnode.EnchantSkillNode;
import net.sf.l2j.gameserver.network.SystemMessageId;
import net.sf.l2j.gameserver.network.serverpackets.SkillList;
import net.sf.l2j.gameserver.network.serverpackets.SystemMessage;
import net.sf.l2j.gameserver.network.serverpackets.UserInfo;
import net.sf.l2j.gameserver.skills.L2Skill;

import net.sf.l2j.gameserver.data.xml.NpcData;
import net.sf.l2j.gameserver.model.actor.template.NpcTemplate;


public final class RequestExEnchantSkill extends L2GameClientPacket
{
	
	/**
	 * Try to resolve a Folk (trainer) for the enchant flow:
	 * - prefer the player's current target if it's a Folk
	 * - otherwise, build a virtual trainer from the player's current class id
	 */
	
	    
	    
	private int _skillId;
	private int _skillLevel;
	
	@Override
	protected void readImpl()
	{
		_skillId = readD();
		_skillLevel = readD();
	}
	
	@Override
	protected void runImpl()
	{
		if (_skillId <= 0 || _skillLevel <= 0)
			return;
		
		final Player player = getClient().getPlayer();
		if (player == null)
			return;
		
		if (player.getClassId().getLevel() < 3 || player.getStatus().getLevel() < 76)
			return;
		
		final Folk folk = resolveEnchantFolk(player); // player.getCurrentFolk();
		//if (folk == null || !player.getAI().canDoInteract(folk))
			//return;
		
		if (player.getSkillLevel(_skillId) >= _skillLevel)
			return;
		
		final L2Skill skill = SkillTable.getInstance().getInfo(_skillId, _skillLevel);
		if (skill == null)
			return;
		
		final EnchantSkillNode esn = SkillTreeData.getInstance().getEnchantSkillFor(player, _skillId, _skillLevel);
		if (esn == null)
			return;
		
		// Check exp and sp neccessary to enchant skill.
		if (player.getStatus().getSp() < esn.getSp())
		{
			player.sendPacket(SystemMessageId.YOU_DONT_HAVE_ENOUGH_SP_TO_ENCHANT_THAT_SKILL);
			return;
		}
		
		if (player.getStatus().getExp() - esn.getExp() < player.getStatus().getExpForLevel(76))
		{
			player.sendPacket(SystemMessageId.YOU_DONT_HAVE_ENOUGH_EXP_TO_ENCHANT_THAT_SKILL);
			return;
		}
		
		// Check item restriction, and try to consume item.
		if (Config.ES_SP_BOOK_NEEDED && esn.getItem() != null && !player.destroyItemByItemId(esn.getItem().getId(), esn.getItem().getValue(), true))
		{
			player.sendPacket(SystemMessageId.YOU_DONT_HAVE_ALL_OF_THE_ITEMS_NEEDED_TO_ENCHANT_THAT_SKILL);
			return;
		}
		
		// All conditions fulfilled, consume exp and sp.
		player.removeExpAndSp(esn.getExp(), esn.getSp());
		
		// Try to enchant skill.
		if (Rnd.get(100) <= esn.getEnchantRate(player.getStatus().getLevel()))
		{
			player.addSkill(skill, true, true);
			player.sendPacket(SystemMessage.getSystemMessage(SystemMessageId.YOU_HAVE_SUCCEEDED_IN_ENCHANTING_THE_SKILL_S1).addSkillName(_skillId, _skillLevel));
		}
		else
		{
			player.addSkill(SkillTable.getInstance().getInfo(_skillId, SkillTable.getInstance().getMaxLevel(_skillId)), true, true);
			player.sendPacket(SystemMessage.getSystemMessage(SystemMessageId.YOU_HAVE_FAILED_TO_ENCHANT_THE_SKILL_S1).addSkillName(_skillId, _skillLevel));
		}
		
		player.sendPacket(new SkillList(player));
		player.sendPacket(new UserInfo(player));
		
		// Show enchant skill list.
		folk.showEnchantSkillList(player);
	}
	
	private Folk resolveEnchantFolk(Player player) {
	    // 1) If player has a real trainer targeted, use it.
	    if (player.getTarget() instanceof Folk) {
	        return (Folk) player.getTarget();
	    }

	    // 2) Otherwise, create a virtual trainer using current class id mapping.
	    final int classId = player.getClassId().getId();

	    int trainerId = 30027; // fallback: Human Fighter (Aden Master Aiken)

	 // ===== Human Fighter Branch =====
        if (classId == 0 || classId == 1 || classId == 2 || classId == 3 || classId == 4 ||
            classId == 5 || classId == 6 || classId == 7 || classId == 8 || classId == 9 ||
            classId == 88 || classId == 89 || classId == 90 || classId == 91 ||
            classId == 92 || classId == 93)
        {
            trainerId = 30850; // Aden Master Aiken
        }
        // ===== Human Mage Branch =====
        else if (classId == 10 || classId == 11 || classId == 12 || classId == 13 || classId == 14 ||
                 classId == 15 || classId == 16 || classId == 17 ||
                 classId == 94 || classId == 95 || classId == 96 ||
                 classId == 97 || classId == 98)
        {
            trainerId = 30715; // Magister Marina (Ivory Tower)
        }
        // ===== Elf Fighter Branch =====
        else if (classId == 18 || classId == 19 || classId == 20 || classId == 21 ||
                 classId == 22 || classId == 23 || classId == 24 ||
                 classId == 99 || classId == 100 || classId == 101 || classId == 102)
        {
            trainerId = 30692; // Aden Master Cidnen
        }
        // ===== Elf Mage Branch =====
        else if (classId == 25 || classId == 26 || classId == 27 || classId == 28 || classId == 29 || classId == 30 ||
                 classId == 103 || classId == 104 || classId == 105)
        {
            trainerId = 30718; // Magister Joan (Ivory Tower)
        }
        // ===== Dark Elf Fighter Branch =====
        else if (classId == 31 || classId == 32 || classId == 33 || classId == 34 ||
                 classId == 35 || classId == 36 || classId == 37 ||
                 classId == 106 || classId == 107 || classId == 108 || classId == 109)
        {
            trainerId = 31582; // Master Galadrid (Hardins)
        }
        // ===== Dark Elf Mage Branch =====
        else if (classId == 38 || classId == 39 || classId == 40 || classId == 41 ||
                 classId == 42 || classId == 43 ||
                 classId == 110 || classId == 111 || classId == 112)
        {
            trainerId = 30721; // Magister Ladd (Ivory Tower)
        }
        // ===== Orc Fighter Branch =====
        else if (classId == 44 || classId == 45 || classId == 46 || classId == 47 || classId == 48 ||
                 classId == 113 || classId == 114)
        {
            trainerId = 31327; // Prefect Tazki (Rune)
        }
        // ===== Orc Mage Branch =====
        else if (classId == 49 || classId == 50 || classId == 51 || classId == 52 ||
                 classId == 115 || classId == 116)
        {
            trainerId = 31337; // Seer Mekara (Rune)
        }
        // ===== Dwarf Branch =====
        else if (classId == 53 || classId == 54 || classId == 55 || classId == 56 || classId == 57 ||
                 classId == 117 || classId == 118)
        {
            trainerId = 31315; // Blacksmith Vincenz (Rune)
        }

	    final NpcTemplate tpl = NpcData.getInstance().getTemplate(trainerId);
	    if (tpl == null)
	        return null;

	    // NOTE: creating a Folk without spawning is fine for calling UI builder methods.
	    return new Folk(0, tpl);
	}

	
}