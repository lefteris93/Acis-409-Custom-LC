package net.sf.l2j.gameserver.stackableLSBOG;

import net.sf.l2j.gameserver.data.xml.AugmentationData;
import net.sf.l2j.gameserver.enums.Paperdoll;
import net.sf.l2j.gameserver.enums.SayType;
import net.sf.l2j.gameserver.handler.IItemHandler;
import net.sf.l2j.gameserver.model.Augmentation;
import net.sf.l2j.gameserver.model.actor.Playable;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.item.instance.ItemInstance;
import net.sf.l2j.gameserver.network.serverpackets.CreatureSay;
import net.sf.l2j.gameserver.network.serverpackets.ExShowScreenMessage;
import net.sf.l2j.gameserver.network.serverpackets.InventoryUpdate;
import net.sf.l2j.gameserver.network.serverpackets.SocialAction;
import net.sf.l2j.gameserver.network.serverpackets.SkillList;
import net.sf.l2j.gameserver.model.actor.instance.Folk;
import net.sf.l2j.gameserver.model.actor.template.NpcTemplate;
import net.sf.l2j.gameserver.data.xml.NpcData;


/**
 * Fast augmentation + Secret Book of Giants (remove augment) handler
 * Life Stones:
 *   8732 -> no grade (0)
 *   8742 -> mid (1)
 *   8752 -> high (2)
 *   8762 -> top (3)
 * Secret Book of Giants:
 *   6622 -> removes current augmentation
 */
public final class LifeStoneBookHandler implements IItemHandler {

    // Register these item ids for this handler.
    private static final int[] ITEM_IDS = { 8732, 8742, 8752, 8762,6622 };

    @Override
    public void useItem(Playable playable, ItemInstance item, boolean forceUse) {
        if (!(playable instanceof Player))
            return;

        final Player player = (Player) playable;
        
        final int usedItemId = item.getItemId();
        
        if (usedItemId == 6622) {
            // aCis 409: use status level (Player#getLevel doesn’t exist)
            if (player.getStatus().getLevel() < 76) {
                player.sendMessage("You must be level 76 or higher to enchant skills.");
                return;
            }
            
         // --- CANCEL CURRENT TARGET (server + client UI) ---
            // Minimal, always-safe:
            player.setTarget(null);

            // Decide which trainer template to use based on BASE CLASS ID
            // These template IDs are common for Interlude-like packs; adjust if your datapack differs.
            final int classId = player.getClassId().getId();
            int trainerId = 30027; // default fallback: Human Fighter (Aden Master Aiken)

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
                trainerId = 31582; // Master Galadrid (Hardin’s)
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

            // If your pack has Kamael, map them here; otherwise they’ll go to fallback.
            // else if (baseClassId >= 123 && baseClassId <= 130) trainerId = 30892;

            // Instantiate a *virtual* trainer (no spawn) and open the enchant list
            final NpcTemplate tpl = NpcData.getInstance().getTemplate(trainerId);
            if (tpl != null) {
                final Folk fakeTrainer = new Folk(0, tpl);
                fakeTrainer.showEnchantSkillList(player); // sends ExEnchantSkillList
            } else {
                player.sendMessage("Trainer data missing. Cannot open enchant window.");
                player.sendMessage("Debug: classId=" + classId + " trainerId=" + trainerId);
                
            }

            // Optional: consume the book immediately (commented out to match retail flow)
            // player.destroyItem(item, 1, true);

            return;
        }

        final ItemInstance weapon = player.getInventory().getItemFrom(Paperdoll.RHAND);
        //final int usedItemId = item.getItemId();

        
        // life stones below: require equipped weapon
        if (weapon == null) {
            player.sendMessage("You have to equip a weapon first.");
            return;
        }

        // Only A/S or as you prefer: in aCis 409 crystal type id > 3 is A/S
        if (weapon.getItem().getCrystalType().getId() <= 3) {
            player.sendMessage("Fast Augmentation is available only for A and S grade weapons.");
            return;
        }

        if (weapon.isHeroItem()) {
            player.sendMessage("Hero weapons can't be augmented.");
            return;
        }

        // If already augmented, remove first instead of failing (quality-of-life)
        if (weapon.isAugmented()) {
            final Augmentation oldAug = weapon.getAugmentation();
            if (oldAug != null) {
                oldAug.removeBonus(player);      // removes skill AND stat functions from player
                weapon.removeAugmentation(player); // clears augment data on item
            }
            // lightweight refresh without disarm
            player.sendPacket(new InventoryUpdate(player));
            player.broadcastUserInfo();
            player.sendPacket(new SkillList(player));
            sendScreen(player, "Previous augmentation removed.");
            // Note: return here if you want “use twice: remove then augment”.
            // We’ll continue so one use replaces immediately if a LS is used while already augmented.
            return;
        }

        // Consume one Life Stone
        player.destroyItem(item, 1, true);

        // Grade mapping for the augmentation generator (level 76, grade 0..3)
        final int grade;
        switch (usedItemId) {
            case 8762: grade = 3; break; // top
            case 8752: grade = 2; break; // high
            case 8742: grade = 1; break; // mid
            case 8732: grade = 0; break; // no grade
            default: return;
        }

        // Generate and set augmentation (note: setAugmentation requires (Augmentation, Player))
        final Augmentation augmentation = AugmentationData.getInstance().generateRandomAugmentation(76, grade);
        weapon.setAugmentation(augmentation, player);

        // push inventory update
        player.sendPacket(new InventoryUpdate(player));
        player.broadcastUserInfo();

        // feedback & celebration
        if (weapon.getAugmentation() == null || weapon.getAugmentation().getSkill() == null) {
            player.sendMessage("No luck, try again!");
        } else {
            announceAugment(player, weapon);
        }
    }

    //@Override
    public int[] getItemIds() {
        return ITEM_IDS;
    }

    /**
     * Announce the augment result to player (and a small broadcast flair).
     */
    private static void announceAugment(Player player, ItemInstance weapon) {
        final String name = weapon.getAugmentation().getSkill().getName();
        final boolean isChance = weapon.getAugmentation().getSkill().isChance();
        final boolean isActive = weapon.getAugmentation().getSkill().isActive();
        final boolean isPassive = weapon.getAugmentation().getSkill().isPassive() && !isChance;

        final String type;
        if (isChance) {
            type = "CHANCE";
        } else if (isActive) {
            type = "ACTIVE";
        } else if (isPassive) {
            type = "PASSIVE";
        } else {
            // Fallback (shouldn't really happen)
            player.sendMessage("Augmentation applied.");
            return;
        }

        player.sendPacket(new CreatureSay(0, SayType.HERO_VOICE, "[" + type + "]", "You got " + name));
        sendScreen(player, type + " : You got " + name);
        player.broadcastPacket(new SocialAction(player, 3));

        // Force small resync
        player.disarmWeapon(true);
        player.sendPacket(new InventoryUpdate(player));
        player.broadcastUserInfo();
    }

    private static void sendScreen(final Player player, final String message) {
        player.sendPacket(new ExShowScreenMessage(message, 3000, ExShowScreenMessage.SMPOS.TOP_CENTER, true));
        player.sendMessage(message);
    }
}
