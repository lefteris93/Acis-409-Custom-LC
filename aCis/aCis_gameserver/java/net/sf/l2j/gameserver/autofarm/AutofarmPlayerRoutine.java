package net.sf.l2j.gameserver.autofarm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.HashMap;

import net.sf.l2j.Config;
import net.sf.l2j.commons.math.MathUtil;
import net.sf.l2j.commons.pool.ThreadPool;
import net.sf.l2j.gameserver.enums.ShortcutType;
import net.sf.l2j.gameserver.enums.ZoneId;
import net.sf.l2j.gameserver.enums.items.ActionType;
import net.sf.l2j.gameserver.enums.items.EtcItemType;
import net.sf.l2j.gameserver.enums.items.WeaponType;
import net.sf.l2j.gameserver.enums.skills.SkillType;
import net.sf.l2j.gameserver.geoengine.GeoEngine;
import net.sf.l2j.gameserver.handler.IItemHandler;
import net.sf.l2j.gameserver.handler.ItemHandler;
import net.sf.l2j.gameserver.model.Shortcut;
import net.sf.l2j.gameserver.model.WorldObject;
import net.sf.l2j.gameserver.model.WorldRegion;
import net.sf.l2j.gameserver.model.actor.Creature;
import net.sf.l2j.gameserver.model.actor.Player;
import net.sf.l2j.gameserver.model.actor.instance.Monster;
import net.sf.l2j.gameserver.model.actor.instance.Pet;
import net.sf.l2j.gameserver.model.holder.IntIntHolder;
import net.sf.l2j.gameserver.model.item.instance.ItemInstance;
import net.sf.l2j.gameserver.network.SystemMessageId;
import net.sf.l2j.gameserver.network.serverpackets.ActionFailed;
import net.sf.l2j.gameserver.network.serverpackets.ItemList;
import net.sf.l2j.gameserver.network.serverpackets.PetItemList;
import net.sf.l2j.gameserver.network.serverpackets.SystemMessage;
import net.sf.l2j.gameserver.skills.L2Skill;

public class AutofarmPlayerRoutine {
    private final Player player;
    private Creature committedTarget = null;

    /* -------------------- Throttles & State -------------------- */

    private static final long MIN_CAST_INTERVAL_MS = 700L;      // global min between cast attempts
    private static final long FOLLOW_NUDGE_INTERVAL_MS = 250L;  // throttle follow calls
    private static final long BLACKLIST_MS = 8_000L;            // unreachable target blacklist duration
    private static final long DEAD_SWEEP_HOLD_MS = 1_000L;      // hold on dead target to sweep before retarget
    private static final int  STUCK_TICKS_THRESHOLD = 5;        // anti-stuck sensitivity
    private static final int  STUCK_MOVE_DELTA = 15;            // distance threshold to consider "not moving"

    private long nextCastAllowedAt = 0L;
    private long nextFollowNudgeAt = 0L;
    private final Map<Integer, Long> blacklist = new HashMap<>();
    private final Map<Integer, Long> skillNextAllowed = new HashMap<>();

    private long lastMoveCheckAt = 0L;
    private int lastX, lastY, lastZ;
    private int stuckTicks = 0;

    private long lastDeadSeenAt = 0L; // used to hold dead spoils for sweep

    public AutofarmPlayerRoutine(Player player) {
        this.player = player;
    }

    public void executeRoutine() {
        // Try to sweep ASAP if last target died and was spoiled by me
        checkSpoil();

        // Retarget only when appropriate (sweep handled inside)
        targetEligibleCreature();

        checkManaPots();
        checkHealthPots();
        attack();
        checkSpoil();

        // Always approach if we have a target but we’re out of range or can’t see it.
        approachIfNeeded();

        // Anti-stuck watch
        monitorMovementAndUnstuck();
    }

    /* -------------------- CASTING HELPERS -------------------- */

    private boolean tryCast(Player player, L2Skill skill, Creature target) {
        Creature realTarget = (target != null) ? target : player;
        if (!player.getCast().canAttemptCast(realTarget, skill)) return false;
        if (!player.getCast().canCast(realTarget, skill, false, 0)) return false;
        player.getCast().doCast(skill, realTarget, null);
        return true;
    }

    private boolean canCastNow(Player player, L2Skill skill, Creature target) {
        Creature realTarget = (target != null) ? target : player;
        if (!player.getCast().canAttemptCast(realTarget, skill)) return false;
        if (!player.getCast().canCast(realTarget, skill, false, 0)) return false;
        return true;
    }

    private boolean cooldownOk(L2Skill s) {
        long now = System.currentTimeMillis();
        long next = skillNextAllowed.getOrDefault(s.getId(), 0L);
        return now >= next;
    }

    private void markUsed(L2Skill s, long padMs) {
        long reuse = s.getReuseDelay(); // aCis returns ms
        long next = System.currentTimeMillis() + Math.max(reuse, padMs);
        skillNextAllowed.put(s.getId(), next);
    }

    /** Choose a sensible approach distance from available skills (chance/attack). */
    private int getDesiredCombatRange() {
        int min = Integer.MAX_VALUE;
        for (Integer id : getChanceSpells()) {
            final L2Skill s = player.getSkill(id);
            if (s != null && s.getCastRange() > 0) min = Math.min(min, s.getCastRange());
        }
        for (Integer id : getAttackSpells()) {
            final L2Skill s = player.getSkill(id);
            if (s != null && s.getCastRange() > 0) min = Math.min(min, s.getCastRange());
        }
        if (min == Integer.MAX_VALUE) return player.isMageClass() ? 600 : 600;
        return min;
    }

    private void followThrottled(Creature target, boolean recheck) {
        if (target == null) return;
        long now = System.currentTimeMillis();
        if (now < nextFollowNudgeAt) return;
        nextFollowNudgeAt = now + FOLLOW_NUDGE_INTERVAL_MS;
        player.getAI().tryToFollow(target, recheck);
    }

    private void approachIfNeeded() {
        if (committedTarget == null || committedTarget.isDead()) return;
        final int desired = getDesiredCombatRange();
        final boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, committedTarget);
        final boolean inRange = MathUtil.checkIfInRange(desired, player, committedTarget, true);
        if (!hasLOS || !inRange) followThrottled(committedTarget, true);
    }

    private void monitorMovementAndUnstuck() {
        if (committedTarget == null) {
            stuckTicks = 0;
            return;
        }

        final long now = System.currentTimeMillis();
        // Sample movement every ~0.5s to avoid overreacting.
        if (now - lastMoveCheckAt < 500L) {
            return;
        }
        lastMoveCheckAt = now;

        // Measure displacement since last check.
        final int dx = Math.abs(player.getX() - lastX);
        final int dy = Math.abs(player.getY() - lastY);
        final int dz = Math.abs(player.getZ() - lastZ);
        lastX = player.getX();
        lastY = player.getY();
        lastZ = player.getZ();

        // Only consider "stuck" when we actually need to approach (no LOS or out of desired range).
        final int desired = getDesiredCombatRange();
        final boolean needLOS = !GeoEngine.getInstance().canSeeTarget(player, committedTarget);
        final boolean needRange = !MathUtil.checkIfInRange(desired, player, committedTarget, true);
        final boolean needApproach = (needLOS || needRange);

        if (!needApproach) {
            // We're fine (already in LOS & range) → reset stuck counter.
            stuckTicks = 0;
            return;
        }

        // Not moving enough? Count a "stuck" tick.
        if (dx + dy + dz < STUCK_MOVE_DELTA) {
            if (++stuckTicks >= STUCK_TICKS_THRESHOLD) {
                // Nudge #1: re-issue follow now.
                followThrottled(committedTarget, true);

                // Nudge #2: re-issue follow shortly, to force a fresh path recalculation.
                ThreadPool.schedule(() -> {
                    if (committedTarget != null && !committedTarget.isDead()) {
                        player.getAI().tryToFollow(committedTarget, true);
                    }
                }, 150L);

                // Nudge #3: attack intention often reorients/faces the target and may refresh approach logic.
                player.getAI().tryToAttack(committedTarget);

                // Reset counter after nudges.
                stuckTicks = 0;

                // If geodata says it's unreachable, blacklist and clear target to avoid idling forever.
                if (committedTarget != null && !GeoEngine.getInstance().canMoveToTarget(
                        player.getX(), player.getY(), player.getZ(),
                        committedTarget.getX(), committedTarget.getY(), committedTarget.getZ())) {

                    blacklistForAWhile(committedTarget);
                    committedTarget = null;
                    player.setTarget((WorldObject) null);
                }
            }
        } else {
            // We have progressed → reset counter.
            stuckTicks = 0;
        }
    }

    /* -------------------- ITEM USE -------------------- */

    private void useItem(ItemInstance item) {
        if (item == null) return;
        final IItemHandler handler = ItemHandler.getInstance().getHandler(item.getEtcItem());
        if (handler != null) {
            handler.useItem(player, item, false);
        } else {
            // Debug hook to diagnose items without handlers
            // player.sendMessage("[Autofarm] No handler for itemId=" + item.getItemId());
        }
    }

    /* -------------------- COMBAT ORCHESTRATION -------------------- */

    private void attack() {
        final boolean isMage = player.isMageClass();

        // Pre-follow: approach the committed target if too far or no LOS.
        if (committedTarget != null) {
            final int desired = getDesiredCombatRange();
            final boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, committedTarget);
            final boolean inRange = MathUtil.checkIfInRange(desired, player, committedTarget, true);
            if (!hasLOS || !inRange) {
                followThrottled(committedTarget, true);
            }
        }

        // Try to cast something first
        boolean didCast = useAppropriateSpell();

        if (isMage) {
            // MAGE: if we didn’t start casting, nudge movement with attack intention
            if (committedTarget != null && !player.getCast().isCastingNow() && !didCast) {
                final int desired = getDesiredCombatRange();
                final boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, committedTarget);
                final boolean inRange = MathUtil.checkIfInRange(desired, player, committedTarget, true);
                if (!hasLOS || !inRange) {
                    player.getAI().tryToAttack(committedTarget);
                }
            }
            return;
        }

        // FIGHTER: only physical attack if no spell was issued this tick
        if (!didCast) {
            if (shotcutsContainAttack()) {
                physicalAttack();
            }
        }
    }


    /**
     * Tries to select & cast a spell in priority order.
     * @return true if we issued a cast (or scheduled one), false otherwise.
     */
    private boolean useAppropriateSpell() {
        final double hpPct = getHpPercentage();
        final double lowLifeThreshold = AutofarmConstants.lowLifePercentageThreshold;

        // 1) Low-life (self) first so it isn’t starved by Chance/Attack
        if (hpPct <= lowLifeThreshold) {
            L2Skill lowLifeSkill = nextAvailableSkill(getLowLifeSpells(), AutofarmSpellType.LowLife);
            if (lowLifeSkill != null) {
                useMagicSkill(lowLifeSkill, true); // self-cast
                return true;
            }
        }

        // 2) Chance (debuffs/spoil) — keeps trying until applied; never on self
        L2Skill chanceSkill = nextAvailableSkill(getChanceSpells(), AutofarmSpellType.Chance);
        if (chanceSkill != null) {
            useMagicSkill(chanceSkill, false);
            return true;  // IMPORTANT: for fighters, skip physical this tick
        }

        // 3) Self buffs/toggles (only if missing)
        L2Skill selfSkills = nextAvailableSkill(getSelfSpells(), AutofarmSpellType.Self);
        if (selfSkills != null) {
            useMagicSkill(selfSkills, true);
            return true;
        }

        // 4) Offensive attacks
        L2Skill attackSkill = nextAvailableSkill(getAttackSpells(), AutofarmSpellType.Attack);
        if (attackSkill != null) {
            useMagicSkill(attackSkill, false);
            return true;  // IMPORTANT: for fighters, skip physical this tick
        }

        return false;
    }


    /**
     * Select a skill to cast.
     * - For enemy-targeted skills (Chance/Attack), we DO NOT gate by canCastNow or range/LOS;
     *   we return the skill and let AI path + cast.
     * - LowLife/Self (self casts) still use canCastNow(player, skill, player).
     * - Also apply per-skill cooldown throttle.
     */
    
    private long lastFollowAttempt = 0L;

    private boolean ensureInRangeFor(L2Skill skill, Creature target) {
        if (target == null)
            return false;

        final int range = skill.getCastRange();
        if (range <= 0)
            return true; // self/no-range

        boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, target);
        boolean inRange = MathUtil.checkIfInRange(range, player, target, true);

        if (hasLOS && inRange)
            return true;

        // Throttle follow attempts to once per second to avoid “ticking”
        if (System.currentTimeMillis() - lastFollowAttempt > 1000L) {
            player.getAI().tryToFollow(target, true);
            lastFollowAttempt = System.currentTimeMillis();
        }
        return false;
    }

    
 // Track last spoil cast attempt to avoid over-spamming
    private long lastSpoilAttemptTime = 0L;

    public L2Skill nextAvailableSkill(List<Integer> skillIds, AutofarmSpellType spellType) {
        final Monster mTarget = getMonsterTarget();
        final double hpPct = getHpPercentage();
        final double lowLifeThreshold = AutofarmConstants.lowLifePercentageThreshold;

        for (Integer skillId : skillIds) {
            final L2Skill skill = player.getSkill(skillId);
            if (skill == null)
                continue;

            switch (spellType) {
                case Chance: {
                    if (mTarget == null || mTarget.isDead())
                        continue;

                    // Avoid spamming Spoil attempts too often
                    if (isSpoil(skillId)) {
                        if (monsterIsAlreadySpoiled())
                            continue;

                        if (System.currentTimeMillis() - lastSpoilAttemptTime < 5000L)
                            continue; // wait 5 s between Spoil tries

                        if (!ensureInRangeFor(skill, mTarget))
                            continue;
                        if (!canCastNow(player, skill, mTarget))
                            continue;

                        lastSpoilAttemptTime = System.currentTimeMillis();
                        return skill;
                    }

                    // Generic debuff (non-spoil)
                    if (mTarget.getFirstEffect(skillId) == null) {
                        if (!ensureInRangeFor(skill, mTarget))
                            continue;
                        if (!canCastNow(player, skill, mTarget))
                            continue;
                        return skill;
                    }
                    continue;
                }

                case LowLife: {
                    if (hpPct > lowLifeThreshold)
                        continue;

                    if (!canCastNow(player, skill, player))
                        continue;

                    return skill;
                }

                case Self: {
                    if (!canCastNow(player, skill, player))
                        continue;

                    if (skill.isToggle()) {
                        if (player.getFirstEffect(skillId) == null)
                            return skill;
                    } else if (player.getFirstEffect(skillId) == null) {
                        return skill;
                    }
                    continue;
                }

                case Attack: {
                    if (mTarget == null || mTarget.isDead())
                        continue;

                    if (!ensureInRangeFor(skill, mTarget))
                        continue;
                    if (!canCastNow(player, skill, mTarget))
                        continue;

                    return skill;
                }
            }
        }
        return null;
    }


    /* Gate heals by HP% */
    private boolean isHealSkill(L2Skill skill) {
        SkillType t = skill.getSkillType();
        return t == SkillType.HEAL
            || t == SkillType.HEAL_PERCENT
            || t == SkillType.HEAL_STATIC
            || t == SkillType.BALANCE_LIFE
            || t == SkillType.HOT
            || t == SkillType.COMBATPOINTHEAL; // aCis 409 has CP heal; no CP% heal
    }

    /* -------------------- POTS & SPOIL -------------------- */

    private void checkHealthPots() {
        if (getHpPercentage() <= (double) AutofarmConstants.useHpPotsPercentageThreshold) {
            if (player.getFirstEffect(AutofarmConstants.hpPotSkillId) != null) return;
            final ItemInstance hpPots = player.getInventory().getItemByItemId(AutofarmConstants.hpPotItemId);
            if (hpPots != null) useItem(hpPots);
        }
    }

    private void checkManaPots() {
        if (getMpPercentage() <= (double) AutofarmConstants.useMpPotsPercentageThreshold) {
            final ItemInstance mpPots = player.getInventory().getItemByItemId(AutofarmConstants.mpPotItemId);
            if (mpPots != null) useItem(mpPots);
        }
    }

    private void checkSpoil() {
        final Monster m = getMonsterTarget();
        if (m == null) return;

        if (m.isDead()) {
            // Hold target briefly to sweep if I am the spoiler
            if (m.getSpoilState().isActualSpoiler(player)) {
                lastDeadSeenAt = lastDeadSeenAt == 0L ? System.currentTimeMillis() : lastDeadSeenAt;

                final L2Skill sweeper = player.getSkill(42);
                if (sweeper != null) {
                    // Cast sweep (AI will handle distance if any)
                    useMagicSkill(sweeper, false);
                    // Don't clear target here; let the cast happen. targetEligibleCreature() will respect this and return early.
                    return;
                }
            }
            // If not actual spoiler or no sweeper skill, allow retargeting (handled in targetEligibleCreature)
        } else {
            lastDeadSeenAt = 0L;
        }
    }

    private Double getHpPercentage() {
        return player.getStatus().getHp() * 100.0D / (double) player.getStatus().getMaxHp();
    }

    private Double getMpPercentage() {
        return player.getStatus().getMp() * 100.0D / (double) player.getStatus().getMaxMp();
    }

    private boolean canBeSweepedByMe() {
        final Monster m = getMonsterTarget();
        return m != null && m.isDead() && m.getSpoilState().isActualSpoiler(player);
    }

    private boolean monsterIsAlreadySpoiled() {
        final Monster m = getMonsterTarget();
        return m != null && m.getSpoilState().isSpoiled();
    }

    private boolean isSpoil(Integer skillId) {
        return skillId == 254 || skillId == 302;
    }

    /* -------------------- SKILL LISTS -------------------- */

    private List<Integer> getAttackSpells() {
        return getSpellsInSlots(AutofarmConstants.attackSlots);
    }

    private List<Integer> getSpellsInSlots(List<Integer> attackSlots) {
        return Arrays.stream(player.getShortcutList().getShortcuts())
                .filter(shortcut -> shortcut.getPage() == AutofarmConstants.shortcutsPageIndex
                        && shortcut.getType() == ShortcutType.SKILL
                        && attackSlots.contains(shortcut.getSlot()))
                .map(Shortcut::getId)
                .collect(Collectors.toList());
    }

    private List<Integer> getChanceSpells() {
        return getSpellsInSlots(AutofarmConstants.chanceSlots);
    }

    private List<Integer> getSelfSpells() {
        return getSpellsInSlots(AutofarmConstants.selfSlots);
    }

    private List<Integer> getLowLifeSpells() {
        return getSpellsInSlots(AutofarmConstants.lowLifeSlots);
    }

    private boolean shotcutsContainAttack() {
        return Arrays.stream(player.getShortcutList().getShortcuts())
                .anyMatch(shortcut -> shortcut.getType() == ShortcutType.ACTION && shortcut.getId() == 2);
    }

    /* -------------------- AI-DRIVEN CAST DISPATCH (with throttles) -------------------- */

    private void castSpellWithAppropriateTarget(L2Skill skill, Boolean forceOnSelf) {
        long now = System.currentTimeMillis();
        if (now < nextCastAllowedAt) return; // throttle cast attempts
        nextCastAllowedAt = now + MIN_CAST_INTERVAL_MS;

        if (forceOnSelf) {
            final WorldObject oldTarget = player.getTarget();
            final Creature restoreTo =
                (committedTarget != null && !committedTarget.isDead()
                    && GeoEngine.getInstance().canSeeTarget(player, committedTarget))
                ? committedTarget
                : (oldTarget instanceof Creature ? (Creature) oldTarget : null);

            player.setTarget(player);
            player.getAI().tryToCast(player, skill);
            markUsed(skill, 150L);

            if (restoreTo != null) player.setTarget(restoreTo);
            ThreadPool.schedule(() -> {
                if (committedTarget != null && !committedTarget.isDead()
                    && GeoEngine.getInstance().canSeeTarget(player, committedTarget)) {
                    player.setTarget(committedTarget);
                } else if (restoreTo != null) {
                    player.setTarget(restoreTo);
                }
            }, 50L);
            return;
        }

        if (committedTarget != null) {
            player.setTarget(committedTarget);

            final int range = skill.getCastRange();
            final boolean needsRange = range > 0 && !MathUtil.checkIfInRange(range, player, committedTarget, true);
            final boolean noLOS = !GeoEngine.getInstance().canSeeTarget(player, committedTarget);

            if (needsRange || noLOS) {
                followThrottled(committedTarget, true);

                long delay = Math.max(450L, Math.min(900L, MIN_CAST_INTERVAL_MS + 200L));
                nextCastAllowedAt = now + delay;

                ThreadPool.schedule(() -> {
                    if (committedTarget != null && !committedTarget.isDead()) {
                        player.getAI().tryToCast(committedTarget, skill);
                        markUsed(skill, 150L);
                    }
                }, delay);
            } else {
                player.getAI().tryToCast(committedTarget, skill);
                markUsed(skill, 150L);
            }
        }
    }

    private void useMagicSkill(L2Skill skill, boolean forceOnSelf) {
        // Prevent recall with karma
        if (skill.getSkillType() == SkillType.RECALL && !Config.KARMA_PLAYER_CAN_TELEPORT && player.getKarma() > 0) {
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }
        // Mounted toggles check
        if (skill.isToggle() && player.isMounted()) {
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }
        // Out of control check
        if (player.isOutOfControl()) {
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }
        // If currently attacking, delay the cast a little bit
        if (player.getAttack().isAttackingNow()) {
            ThreadPool.schedule(() -> castSpellWithAppropriateTarget(skill, forceOnSelf), 500L);
            return;
        }
        // Otherwise cast immediately
        castSpellWithAppropriateTarget(skill, forceOnSelf);
    }

    /* -------------------- MELEE -------------------- */

    private void physicalAttack() {
        if (!(player.getTarget() instanceof Monster)) return;

        final Monster target = (Monster) player.getTarget();

        if (!target.isDead() && !player.isInsideZone(ZoneId.PEACE) && !target.isInsideZone(ZoneId.PEACE)) {
            if (GeoEngine.getInstance().canSeeTarget(player, target)) {
                player.getAI().tryToAttack(target);
                player.onActionRequest();
            } else {
                followThrottled(target, true);
            }
            return;
        }

        // dead or peace -> stop, then try to follow (legacy)
        player.sendPacket(ActionFailed.STATIC_PACKET);
        if (GeoEngine.getInstance().canSeeTarget(player, target)) {
            followThrottled(target, false);
        }
    }

    /* -------------------- TARGETING -------------------- */

    private boolean isBlacklisted(Creature c) {
        Long until = blacklist.get(c.getObjectId());
        return until != null && until > System.currentTimeMillis();
    }

    private void blacklistForAWhile(Creature c) {
        blacklist.put(c.getObjectId(), System.currentTimeMillis() + BLACKLIST_MS);
    }

    public void targetEligibleCreature() {
        // If current target is dead, do not drop it immediately if sweep is possible; hold a bit.
        if (committedTarget instanceof Monster) {
            Monster m = (Monster) committedTarget;
            if (m.isDead()) {
                if (m.getSpoilState().isActualSpoiler(player)) {
                    // hold for sweep cast
                    if (lastDeadSeenAt == 0L) lastDeadSeenAt = System.currentTimeMillis();
                    if (System.currentTimeMillis() - lastDeadSeenAt < DEAD_SWEEP_HOLD_MS) {
                        // try sweep here too, just in case
                        final L2Skill sweeper = player.getSkill(42);
                        if (sweeper != null) useMagicSkill(sweeper, false);
                        return; // keep target until we try sweep at least once
                    }
                }
                // clear after hold or if not my spoil
                committedTarget = null;
                player.setTarget((WorldObject) null);
                lastDeadSeenAt = 0L;
            }
        }

        // keep old target if still valid & visible & not blacklisted
        if (committedTarget != null) {
            if (!committedTarget.isDead() && !isBlacklisted(committedTarget)) {
                if (GeoEngine.getInstance().canSeeTarget(player, committedTarget)) {
                    return;
                }
                // Not visible, but alive: try to approach this same target
                followThrottled(committedTarget, true);
                return;
            }
            // invalid -> clear
            committedTarget = null;
            player.setTarget((WorldObject) null);
        }

        // collect nearby reachable alive monsters (ignore blacklisted)
        final List<Monster> targets = getKnownMonstersInRadius(
                player,
                AutofarmConstants.targetingRadius,
                creature -> !isBlacklisted(creature)
                        && GeoEngine.getInstance().canMoveToTarget(
                            player.getX(), player.getY(), player.getZ(),
                            creature.getX(), creature.getY(), creature.getZ())
                        && !creature.isDead());

        if (targets.isEmpty()) return;

        // pick nearest
        final Monster closestTarget = Collections.min(targets, Comparator.comparingDouble(o -> {
            double dx = (double) (player.getX() - o.getX());
            double dy = (double) (player.getY() - o.getY());
            double dz = (double) (player.getZ() - o.getZ());
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }));

        committedTarget = closestTarget;
        player.setTarget(closestTarget);
    }

    public final List<Monster> getKnownMonstersInRadius(Player player, int radius, Function<Monster, Boolean> condition) {
        final WorldRegion region = player.getRegion();
        if (region == null) return Collections.emptyList();

        final List<Monster> result = new ArrayList<>();
        for (WorldRegion reg : region.getSurroundingRegions()) {
            for (WorldObject obj : reg.getObjects()) {
                if (obj instanceof Monster
                        && MathUtil.checkIfInRange(radius, player, obj, true)
                        && condition.apply((Monster) obj)) {
                    result.add((Monster) obj);
                }
            }
        }
        return result;
    }

    public Monster getMonsterTarget() {
        return (player.getTarget() instanceof Monster) ? (Monster) player.getTarget() : null;
    }

    /* -------------------- ITEM/EQUIP (unchanged) -------------------- */

    private void useItemOrEquip(ItemInstance item) {
        if (player.isInStoreMode()) {
            player.sendPacket(SystemMessageId.ITEMS_UNAVAILABLE_FOR_STORE_MANUFACTURE);
            return;
        }
        if (player.getActiveTradeList() != null) {
            player.sendPacket(SystemMessageId.CANNOT_PICKUP_OR_USE_ITEM_WHILE_TRADING);
            return;
        }
        if (item == null) return;

        if (item.getItem().getType2() == 3) { // quest
            player.sendPacket(SystemMessageId.CANNOT_USE_QUEST_ITEMS);
            return;
        }
        if (player.isAlikeDead() || player.isStunned() || player.isSleeping() || player.isParalyzed() || player.isAfraid())
            return;

        // Karma recall/teleport restriction
        if (!Config.KARMA_PLAYER_CAN_TELEPORT && player.getKarma() > 0) {
            final IntIntHolder[] sHolders = item.getItem().getSkills();
            if (sHolders != null) {
                for (IntIntHolder sHolder : sHolders) {
                    final L2Skill skill = sHolder.getSkill();
                    if (skill != null && (skill.getSkillType() == SkillType.TELEPORT || skill.getSkillType() == SkillType.RECALL))
                        return;
                }
            }
        }

        // Fishing restriction (non-lure)
        if (player.isFishing() && item.getItem().getDefaultAction() != ActionType.fishingshot) {
            player.sendPacket(SystemMessageId.CANNOT_DO_WHILE_FISHING_3);
            return;
        }

        // Pet items
        if (item.isPetItem()) {
            if (!player.hasPet()) {
                player.sendPacket(SystemMessageId.CANNOT_EQUIP_PET_ITEM);
                return;
            }

            final Pet pet = (Pet) player.getSummon();

            if (!pet.canWear(item.getItem())) {
                player.sendPacket(SystemMessageId.PET_CANNOT_USE_ITEM);
                return;
            }
            if (pet.isDead()) {
                player.sendPacket(SystemMessageId.CANNOT_GIVE_ITEMS_TO_DEAD_PET);
                return;
            }
            if (!pet.getInventory().validateCapacity(item)) {
                player.sendPacket(SystemMessageId.YOUR_PET_CANNOT_CARRY_ANY_MORE_ITEMS);
                return;
            }
            if (!pet.getInventory().validateWeight(item, 1)) {
                player.sendPacket(SystemMessageId.UNABLE_TO_PLACE_ITEM_YOUR_PET_IS_TOO_ENCUMBERED);
                return;
            }

            player.transferItem(item.getObjectId(), 1, pet);

            if (item.isEquipped()) {
                pet.getInventory().unequipItemInSlot(item.getLocationSlot());
                player.sendPacket(SystemMessage.getSystemMessage(SystemMessageId.PET_TOOK_OFF_S1).addItemName(item));
            } else {
                pet.getInventory().equipPetItem(item);
                player.sendPacket(SystemMessage.getSystemMessage(SystemMessageId.PET_PUT_ON_S1).addItemName(item));
            }

            player.sendPacket(new PetItemList(pet));
            pet.updateAndBroadcastStatus(1);
            return;
        }

        // If about to equip, run conditions first (unless already equipped)
        if (!item.isEquipped() && !item.getItem().checkCondition(player, player, true))
            return;

        if (item.isEquipable()) {
            // Casting guard
            if (player.getCast().isCastingNow()) {
                player.sendPacket(SystemMessageId.CANNOT_USE_ITEM_WHILE_USING_MAGIC);
                return;
            }

            switch (item.getItem().getBodyPart()) {
                case 128: // SLOT_LR_HAND
                case 256: // SLOT_L_HAND
                case 16384: // SLOT_R_HAND
                    if (player.isMounted()) {
                        player.sendPacket(SystemMessageId.CANNOT_EQUIP_ITEM_DUE_TO_BAD_CONDITION);
                        return;
                    }
                    if (player.isCursedWeaponEquipped())
                        return;
                default:
                    break;
            }

            if (player.isCursedWeaponEquipped() && item.getItemId() == 6408)
                return;

            if (player.getAttack().isAttackingNow()) {
                ThreadPool.schedule(() -> {
                    final ItemInstance test = player.getInventory().getItemByObjectId(item.getObjectId());
                    if (test != null) {
                        player.useEquippableItem(test, false);
                    }
                }, 400L);
            } else {
                player.useEquippableItem(item, true);
            }
        } else {
            // Non-equip items
            if (player.getCast().isCastingNow() && !(item.isPotion() || item.isElixir()))
                return;

            // Fishing rod + lure special-case
            if (player.getAttackType() == WeaponType.FISHINGROD && item.getItem().getItemType() == EtcItemType.LURE) {
                player.useEquippableItem(item, true);
                player.broadcastUserInfo();
                player.sendPacket(new ItemList(player, false));
                return;
            }

            final IItemHandler handler = ItemHandler.getInstance().getHandler(item.getEtcItem());
            if (handler != null)
                handler.useItem(player, item, false);
        }
    }
}
