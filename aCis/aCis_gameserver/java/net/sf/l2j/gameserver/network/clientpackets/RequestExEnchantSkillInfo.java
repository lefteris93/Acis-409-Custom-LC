package net.sf.l2j.gameserver.network.clientpackets;

import net.sf.l2j.Config;
import net.sf.l2j.gameserver.data.SkillTable;
import net.sf.l2j.gameserver.data.xml.SkillTreeData;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.actor.instance.Folk;
import net.sf.l2j.gameserver.model.holder.skillnode.EnchantSkillNode;
import net.sf.l2j.gameserver.network.serverpackets.ExEnchantSkillInfo;
import net.sf.l2j.gameserver.skills.L2Skill;

import net.sf.l2j.gameserver.data.xml.NpcData;
import net.sf.l2j.gameserver.model.actor.template.NpcTemplate;


public final class RequestExEnchantSkillInfo extends L2GameClientPacket
{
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
		
		final Folk folk = resolveEnchantFolk(player); //player.getCurrentFolk();
		//if (folk == null || !player.getAI().canDoInteract(folk))
			//return;
		
		if (player.getSkillLevel(_skillId) >= _skillLevel)
			return;
		
		final L2Skill skill = SkillTable.getInstance().getInfo(_skillId, _skillLevel);
		if (skill == null)
			return;
		
		if (!folk.getTemplate().canTeach(player.getClassId()))
			return;
		
		final EnchantSkillNode esn = SkillTreeData.getInstance().getEnchantSkillFor(player, _skillId, _skillLevel);
		if (esn == null)
			return;
		
		final ExEnchantSkillInfo esi = new ExEnchantSkillInfo(_skillId, _skillLevel, esn.getSp(), esn.getExp(), esn.getEnchantRate(player.getStatus().getLevel()));
		if (Config.ES_SP_BOOK_NEEDED && esn.getItem() != null)
			esi.addRequirement(4, esn.getItem().getId(), esn.getItem().getValue(), 0);
		
		sendPacket(esi);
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