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
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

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
import net.sf.l2j.gameserver.model.actor.instance.RaidBoss;
import net.sf.l2j.gameserver.model.actor.instance.GrandBoss;
import net.sf.l2j.gameserver.model.holder.IntIntHolder;
import net.sf.l2j.gameserver.model.item.instance.ItemInstance;
import net.sf.l2j.gameserver.network.SystemMessageId;
import net.sf.l2j.gameserver.network.serverpackets.ActionFailed;
import net.sf.l2j.gameserver.network.serverpackets.ItemList;
import net.sf.l2j.gameserver.network.serverpackets.PetItemList;
import net.sf.l2j.gameserver.network.serverpackets.SystemMessage;
import net.sf.l2j.gameserver.skills.L2Skill;
import net.sf.l2j.gameserver.model.location.Location; 

/**
 * Autofarm routine with:
 * - fixed-rate scheduler (start/stop),
 * - stall & movement watchdogs,
 * - PEACE/SIEGE gating,
 * - fighter melee fallback,
 * - anchor radius leash (from start point),
 * - skip RaidBoss/GrandBoss targets everywhere,
 * - **auto-stop on player death or offline**.
 *
 * Requires: AutofarmConstants & AutofarmSpellType.
 * Add in AutofarmConstants: public static int farmAnchorMaxRadius = 1200; // example
 */
public class AutofarmPlayerRoutine {

    /* -------------------- Scheduler / Watchdogs -------------------- */

    private static final Logger LOG = Logger.getLogger("Autofarm");

    private static final long TICK_MS = 300L;
    private static final long STALL_TIMEOUT_MS = 10_000L;       // no combat action for this long => recover

    private ScheduledFuture<?> _task;
    private final AtomicBoolean _running = new AtomicBoolean(false);
    private volatile long _lastCombatActionMs = System.currentTimeMillis();

    /* -------------------- Existing fields (kept, tuned) -------------------- */

    private final Player player;
    private Creature committedTarget = null;

    // Throttles & State
   // private static final long MIN_CAST_INTERVAL_MS = 700L;      // global min between cast attempts
   // private static final long FOLLOW_NUDGE_INTERVAL_MS = 250L;  // throttle follow calls
    //private static final long BLACKLIST_MS = 8_000L;            // unreachable target blacklist duration
    //private static final long DEAD_SWEEP_HOLD_MS = 1_000L;      // hold on dead target to sweep before retarget
    //private static final int  STUCK_TICKS_THRESHOLD = 5;        // anti-stuck sensitivity
   // private static final int  STUCK_MOVE_DELTA = 15;            // distance threshold to consider "not moving"

    private long nextCastAllowedAt = 0L;
    private long nextFollowNudgeAt = 0L;
    private final Map<Integer, Long> blacklist = new HashMap<>();
    private final Map<Integer, Long> skillNextAllowed = new HashMap<>();

    private long lastMoveCheckAt = 0L;
    private int lastX, lastY, lastZ;
    private int stuckTicks = 0;

    private long lastDeadSeenAt = 0L; // used to hold dead spoils for sweep

    /* -------------------- Anchor (start point leash) -------------------- */

    private boolean anchorSet = false;
    private int anchorX, anchorY, anchorZ;
    private int anchorR2 = 0; // radius squared cache
    private long _lastAnchorMoveAt = 0L;
    private Location anchorLoc;

    public AutofarmPlayerRoutine(Player player) {
        this.player = player;
    }

    /* -------------------- Public control API -------------------- */

    public boolean isEnabled() {
        return _task != null && !_task.isCancelled();
    }
    
    private void softReturnToAnchor() {
        // throttle movement orders a bit
        long now = System.currentTimeMillis();
        if (now - _lastAnchorMoveAt < 500L) return;
        _lastAnchorMoveAt = now;

        // Clear combat and walk home
        if (committedTarget != null) {
            blacklistForAWhile(committedTarget);
            committedTarget = null;
            player.setTarget((WorldObject) null);
        }
        // Move to anchor center (use the move call your AI exposes)
        player.getAI().tryToMoveTo(anchorLoc, null);
    }

    public void start() {
        if (isEnabled()) return;

        // Set anchor at start point
        anchorX = player.getX();
        anchorY = player.getY();
        anchorZ = player.getZ();
        anchorLoc = new Location(anchorX, anchorY, anchorZ);  // <-- build Location here

        int r = Math.max(0, AutofarmConstants.farmAnchorMaxRadius);
        anchorR2 = r * r;
        anchorSet = (r > 0);

        _lastCombatActionMs = System.currentTimeMillis();
        _task = ThreadPool.scheduleAtFixedRate(() -> {
            try {
                onTick();
            } catch (Throwable t) {
                LOG.warning("[AF][" + player.getName() + "] tick crash: " + t);
                t.printStackTrace();
            }
        }, 1000L, TICK_MS);
        dbg("started. Anchor=(" + anchorX + "," + anchorY + ") R=" + r);
    }

    public void stop() {
        if (_task != null) {
            _task.cancel(false);
            _task = null;
        }
        dbg("stopped.");
    }

    /* -------------------- Core loop -------------------- */

    private void onTick() {
        if (!_running.compareAndSet(false, true)) return; // avoid overlaps
        try {
            if (!sanityPass()) return;

            // If player is outside the anchor, go back home; do nothing else this tick
             if (anchorSet && !isWithinAnchor(player.getX(), player.getY(), player.getZ())) {
                 softReturnToAnchor();
                 return;
            }

            // STALL recovery
            if (isStalled()) {
                dbg("stalled -> recover: clear target, retarget, act");
                committedTarget = null;
                player.setTarget((WorldObject) null);
                targetEligibleCreature();
                attack();
                return;
            }

            executeRoutine();
        } finally {
            _running.set(false);
        }
    }

    /**
     * NOTE: Now also **stops** autofarm when the player is dead or offline.
     */
    private boolean sanityPass() {
        if (player == null) return false;

        // Stop when offline
        if (!player.isOnline()) {
            dbg("player offline -> stopping.");
            committedTarget = null;
            player.setTarget((WorldObject) null);
            anchorSet = false;
            stop();
            return false;
        }

        // Stop when dead (or alike dead)
        if (player.isAlikeDead() || player.isDead()) {
            dbg("player died -> stopping.");
            committedTarget = null;
            player.setTarget((WorldObject) null);
            anchorSet = false;
            stop();
            return false;
        }

        if (player.isInObserverMode()) return false;
        if (player.isInStoreMode()) return false;
        return true;
    }

    private boolean isStalled() {
        return (System.currentTimeMillis() - _lastCombatActionMs) > STALL_TIMEOUT_MS;
    }

    private void markCombatAction() {
        _lastCombatActionMs = System.currentTimeMillis();
    }

    /* -------------------- Your routine (kept & hardened) -------------------- */

    public void executeRoutine() {
        // If current target left anchor, drop it
        if (anchorSet && committedTarget instanceof Monster) {
            if (!isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ())) {
                dbg("target out of anchor -> drop");
                blacklistForAWhile(committedTarget);
                committedTarget = null;
                player.setTarget((WorldObject) null);
            }
        }

        // Sweep if needed (before retargeting)
        checkSpoil();

        // Retarget (will hold briefly if sweeping)
        targetEligibleCreature();
        
        if (anchorSet && committedTarget == null
        		     && (System.currentTimeMillis() - _lastCombatActionMs) > AutofarmConstants.anchorReturnIdleMs) {
        		     softReturnToAnchor();
        		 }

        // Consumables
        checkManaPots();
        checkHealthPots();

        // Combat
        attack();

        // Sweep again if target just died
        checkSpoil();

        // Approach if needed
        approachIfNeeded();

        // Anti-stuck watch
        monitorMovementAndUnstuck();
    }

    /* -------------------- CASTING HELPERS -------------------- */

    @SuppressWarnings("unused")
    private boolean tryCast(Player player, L2Skill skill, Creature target) {
        Creature realTarget = (target != null) ? target : player;
        if (!player.getCast().canAttemptCast(realTarget, skill)) return false;
        if (!player.getCast().canCast(realTarget, skill, false, 0)) return false;
        player.getCast().doCast(skill, realTarget, null);
        markCombatAction();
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
        if (min == Integer.MAX_VALUE) return AutofarmConstants.defaultRange;
        return min;
    }

    private void followThrottled(Creature target, boolean recheck) {
        if (target == null) return;
        long now = System.currentTimeMillis();
        if (now < nextFollowNudgeAt) return;
        nextFollowNudgeAt = now + AutofarmConstants.followNudgeInterval;
        player.getAI().tryToFollow(target, recheck);
    }

    private void approachIfNeeded() {
        if (committedTarget == null || committedTarget.isDead()) return;

        // Do not chase beyond anchor
        if (anchorSet && !isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ()))
            return;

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
        if (now - lastMoveCheckAt < 500L) return; // sample ~0.5s
        lastMoveCheckAt = now;

        final int dx = Math.abs(player.getX() - lastX);
        final int dy = Math.abs(player.getY() - lastY);
        final int dz = Math.abs(player.getZ() - lastZ);
        lastX = player.getX();
        lastY = player.getY();
        lastZ = player.getZ();

        // If chasing target out of anchor, drop and retarget
        if (anchorSet && committedTarget != null
                && !isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ())) {
            dbg("movement watchdog: target beyond anchor -> drop");
            blacklistForAWhile(committedTarget);
            committedTarget = null;
            player.setTarget((WorldObject) null);
            stuckTicks = 0;
            return;
        }

        final int desired = getDesiredCombatRange();
        final boolean needLOS = !GeoEngine.getInstance().canSeeTarget(player, committedTarget);
        final boolean needRange = !MathUtil.checkIfInRange(desired, player, committedTarget, true);
        final boolean needApproach = (needLOS || needRange);

        if (!needApproach) { stuckTicks = 0; return; }

        if (dx + dy + dz < AutofarmConstants.stuckMoveDelta) {
            if (++stuckTicks >= AutofarmConstants.stuckTicksThreshold) {
                // Nudge follow/path resolve
                followThrottled(committedTarget, true);
                ThreadPool.schedule(() -> {
                    if (committedTarget != null && !committedTarget.isDead()) {
                        player.getAI().tryToFollow(committedTarget, true);
                    }
                }, 150L);
                // Nudge attack intention
                player.getAI().tryToAttack(committedTarget);
                markCombatAction();
                stuckTicks = 0;

                // Hard blacklist if geodata says unreachable
                if (committedTarget != null && !GeoEngine.getInstance().canMoveToTarget(
                        player.getX(), player.getY(), player.getZ(),
                        committedTarget.getX(), committedTarget.getY(), committedTarget.getZ())) {

                    blacklistForAWhile(committedTarget);
                    committedTarget = null;
                    player.setTarget((WorldObject) null);
                }
            }
        } else {
            stuckTicks = 0;
        }
    }

    /* -------------------- ITEM USE -------------------- */

    private void useItem(ItemInstance item) {
        if (item == null) return;
        final IItemHandler handler = ItemHandler.getInstance().getHandler(item.getEtcItem());
        if (handler != null) {
            handler.useItem(player, item, false);
        }
    }

    /* -------------------- COMBAT ORCHESTRATION -------------------- */

    private boolean canAttackHere() {
        if (player.isInsideZone(ZoneId.PEACE)) return false;
        if (player.isInsideZone(ZoneId.SIEGE)) return false;
        return true;
    }

    private void attack() {
        final boolean isMage = player.isMageClass();

        // Pre-follow: approach the committed target if too far or no LOS.
        if (committedTarget != null) {
            // If target is a raid/grand boss, drop it
            if (committedTarget instanceof Monster && isForbiddenBoss((Monster) committedTarget)) {
                dbg("raid/grand boss -> drop");
                blacklistForAWhile(committedTarget);
                committedTarget = null;
                player.setTarget((WorldObject) null);
                return;
            }

            // Do not follow out of anchor
            if (anchorSet && !isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ())) {
                blacklistForAWhile(committedTarget);
                committedTarget = null;
                player.setTarget((WorldObject) null);
                return;
            }

            final int desired = getDesiredCombatRange();
            final boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, committedTarget);
            final boolean inRange = MathUtil.checkIfInRange(desired, player, committedTarget, true);
            if (!hasLOS || !inRange) {
                followThrottled(committedTarget, true);
            }
        }

        // Try to cast something first (includes zone/anchor/boss gating in selection)
        boolean didCast = useAppropriateSpell();

        if (isMage) {
            // MAGE: if we didn’t start casting, nudge movement with attack intention
            if (committedTarget != null && !player.getCast().isCastingNow() && !didCast) {
                final int desired = getDesiredCombatRange();
                final boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, committedTarget);
                final boolean inRange = MathUtil.checkIfInRange(desired, player, committedTarget, true);
                if (!hasLOS || !inRange) {
                    player.getAI().tryToAttack(committedTarget);
                    markCombatAction();
                }
            }
            return;
        }

        // FIGHTER: unconditional melee fallback if no spell this tick.
        if (!didCast) {
            physicalAttack();
        }
    }

    /**
     * Tries to select & cast a spell in priority order.
     * Returns true if a cast was issued.
     */
    private boolean useAppropriateSpell() {
        final double hpPct = getHpPercentage();
        final double lowLifeThreshold = AutofarmConstants.lowLifePercentageThreshold;

        final boolean offensiveAllowed = canAttackHere();

        // 1) Low-life self cast (always allowed)
        if (hpPct <= lowLifeThreshold) {
            L2Skill lowLifeSkill = nextAvailableSkill(getLowLifeSpells(), AutofarmSpellType.LowLife);
            if (lowLifeSkill != null) {
                useMagicSkill(lowLifeSkill, true); // self-cast
                return true;
            }
        }

        // 2) Chance (debuff/spoil) — only if offensive allowed
        if (offensiveAllowed) {
            L2Skill chanceSkill = nextAvailableSkill(getChanceSpells(), AutofarmSpellType.Chance);
            if (chanceSkill != null) {
                useMagicSkill(chanceSkill, false);
                return true;
            }
        }

        // 3) Self buffs/toggles (always allowed)
        L2Skill selfSkills = nextAvailableSkill(getSelfSpells(), AutofarmSpellType.Self);
        if (selfSkills != null) {
            useMagicSkill(selfSkills, true);
            return true;
        }

        // 4) Offensive attacks (only if offensive allowed)
        if (offensiveAllowed) {
            L2Skill attackSkill = nextAvailableSkill(getAttackSpells(), AutofarmSpellType.Attack);
            if (attackSkill != null) {
                useMagicSkill(attackSkill, false);
                return true;
            }
        }

        return false;
    }

    private long lastFollowAttempt = 0L;

    private boolean ensureInRangeFor(L2Skill skill, Creature target) {
        if (target == null) return false;

        // Block offensive cast if either side is in PEACE
        if ((player.isInsideZone(ZoneId.PEACE) || target.isInsideZone(ZoneId.PEACE))
                && skillTargetsEnemy(skill)) {
            return false;
        }

        // Do not pursue or cast on a target outside the anchor
        if (anchorSet && !isWithinAnchor(target.getX(), target.getY(), target.getZ())
                && skillTargetsEnemy(skill)) {
            return false;
        }

        final int range = skill.getCastRange();
        if (range <= 0) return true; // self/no-range

        boolean hasLOS = GeoEngine.getInstance().canSeeTarget(player, target);
        boolean inRange = MathUtil.checkIfInRange(range, player, target, true);

        if (hasLOS && inRange) return true;

        // Throttle follow attempts
        if (System.currentTimeMillis() - lastFollowAttempt > 1000L) {
            player.getAI().tryToFollow(target, true);
            lastFollowAttempt = System.currentTimeMillis();
        }
        return false;
    }

    private boolean skillTargetsEnemy(L2Skill skill) {
        // Heuristic: non-self, non-heal, ranged skills considered offensive
        return skill.getCastRange() > 0 && !skill.isToggle() && !isHealSkill(skill);
    }

    // Track last spoil cast attempt to avoid over-spamming
    private long lastSpoilAttemptTime = 0L;

    public L2Skill nextAvailableSkill(List<Integer> skillIds, AutofarmSpellType spellType) {
        final Monster mTarget = getMonsterTarget();
        final double hpPct = getHpPercentage();
        final double lowLifeThreshold = AutofarmConstants.lowLifePercentageThreshold;

        for (Integer skillId : skillIds) {
            final L2Skill skill = player.getSkill(skillId);
            if (skill == null) continue;

            switch (spellType) {
                case Chance: {
                    if (mTarget == null || mTarget.isDead()) continue;

                    // Skip raids always
                    if (isForbiddenBoss(mTarget)) continue;

                    // Anchor gate: only cast on targets inside anchor
                    if (anchorSet && !isWithinAnchor(mTarget.getX(), mTarget.getY(), mTarget.getZ())) continue;

                    // Offensive gating by zone
                    if (player.isInsideZone(ZoneId.PEACE) || mTarget.isInsideZone(ZoneId.PEACE)) continue;

                    // Spoil special handling
                    if (isSpoil(skillId)) {
                        if (monsterIsAlreadySpoiled()) continue;
                        if (System.currentTimeMillis() - lastSpoilAttemptTime < 5000L) continue;
                        if (!ensureInRangeFor(skill, mTarget)) continue;
                        if (!canCastNow(player, skill, mTarget)) continue;

                        lastSpoilAttemptTime = System.currentTimeMillis();
                        return skill;
                    }

                    // Generic debuff
                    if (mTarget.getFirstEffect(skillId) == null) {
                        if (!ensureInRangeFor(skill, mTarget)) continue;
                        if (!canCastNow(player, skill, mTarget)) continue;
                        return skill;
                    }
                    continue;
                }

                case LowLife: {
                    if (hpPct > lowLifeThreshold) continue;
                    if (!canCastNow(player, skill, player)) continue;
                    return skill;
                }

                case Self: {
                    if (!canCastNow(player, skill, player)) continue;

                    if (skill.isToggle()) {
                        if (player.getFirstEffect(skillId) == null) return skill;
                    } else if (player.getFirstEffect(skillId) == null) {
                        return skill;
                    }
                    continue;
                }

                case Attack: {
                    if (mTarget == null || mTarget.isDead()) continue;

                    // Skip raids always
                    if (isForbiddenBoss(mTarget)) continue;

                    // Anchor gate
                    if (anchorSet && !isWithinAnchor(mTarget.getX(), mTarget.getY(), mTarget.getZ())) continue;

                    // Offensive gating by zone
                    if (player.isInsideZone(ZoneId.PEACE) || mTarget.isInsideZone(ZoneId.PEACE)) continue;

                    if (!ensureInRangeFor(skill, mTarget)) continue;
                    if (!canCastNow(player, skill, mTarget)) continue;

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
            || t == SkillType.COMBATPOINTHEAL; // aCis 409 has CP heal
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
                    return; // let cast happen; targeting respects this hold
                }
            }
            // If not actual spoiler or no sweeper skill, allow retargeting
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

    private List<Integer> getSpellsInSlots(List<Integer> slots) {
        return Arrays.stream(player.getShortcutList().getShortcuts())
                .filter(shortcut -> shortcut.getPage() == AutofarmConstants.shortcutsPageIndex
                        && shortcut.getType() == ShortcutType.SKILL
                        && slots.contains(shortcut.getSlot()))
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
        nextCastAllowedAt = now + AutofarmConstants.minCastInterval;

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
            markCombatAction();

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
            // Anchor/boss/zone safety
            if ((committedTarget instanceof Monster && isForbiddenBoss((Monster) committedTarget))
                || (anchorSet && !isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ()))) {
                return;
            }

            player.setTarget(committedTarget);

            final int range = skill.getCastRange();
            final boolean needsRange = range > 0 && !MathUtil.checkIfInRange(range, player, committedTarget, true);
            final boolean noLOS = !GeoEngine.getInstance().canSeeTarget(player, committedTarget);

            if (needsRange || noLOS) {
                followThrottled(committedTarget, true);

                long delay = Math.max(450L, Math.min(900L, AutofarmConstants.minCastInterval + 200L));
                nextCastAllowedAt = now + delay;

                ThreadPool.schedule(() -> {
                    if (committedTarget != null && !committedTarget.isDead()
                        && (!anchorSet || isWithinAnchor(committedTarget.getX(), committedTarget.getY(), committedTarget.getZ()))) {
                        player.getAI().tryToCast(committedTarget, skill);
                        markUsed(skill, 150L);
                        markCombatAction();
                    }
                }, delay);
            } else {
                player.getAI().tryToCast(committedTarget, skill);
                markUsed(skill, 150L);
                markCombatAction();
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
        if (!(player.getTarget() instanceof Monster)) {
            if (committedTarget instanceof Monster) player.setTarget(committedTarget);
            if (!(player.getTarget() instanceof Monster)) return;
        }

        final Monster target = (Monster) player.getTarget();

        // No raids
        if (isForbiddenBoss(target)) {
            dbg("raid/grand boss (melee) -> drop");
            blacklistForAWhile(target);
            committedTarget = null;
            player.setTarget((WorldObject) null);
            return;
        }

        // Anchor gate
        if (anchorSet && !isWithinAnchor(target.getX(), target.getY(), target.getZ())) {
            blacklistForAWhile(target);
            committedTarget = null;
            player.setTarget((WorldObject) null);
            return;
        }

        // Zone gating
        if (player.isInsideZone(ZoneId.PEACE) || target.isInsideZone(ZoneId.PEACE)) {
            player.sendPacket(ActionFailed.STATIC_PACKET);
            return;
        }

        if (!target.isDead()) {
            if (GeoEngine.getInstance().canSeeTarget(player, target)) {
                player.getAI().tryToAttack(target);
                player.onActionRequest();
                markCombatAction();
            } else {
                followThrottled(target, true);
            }
            return;
        }

        // dead -> stop
        player.sendPacket(ActionFailed.STATIC_PACKET);
    }

    /* -------------------- TARGETING -------------------- */

    private boolean isBlacklisted(Creature c) {
        Long until = blacklist.get(c.getObjectId());
        return until != null && until > System.currentTimeMillis();
    }

    private void blacklistForAWhile(Creature c) {
        blacklist.put(c.getObjectId(), System.currentTimeMillis() + AutofarmConstants.blacklistDuration);
    }

    private boolean isForbiddenBoss(Monster m) {
        return (m instanceof RaidBoss) || (m instanceof GrandBoss);
    }

    private boolean isWithinAnchor(int x, int y, int z) {
    	     if (!anchorSet) return true;
    	     final long dx = (long) x - (long) anchorX;
    	     final long dy = (long) y - (long) anchorY;
    	     final int slack = Math.max(0, AutofarmConstants.leashSlack);
    	     final long r  = (long) Math.sqrt(anchorR2);
    	     final long r2 = (long) (r + slack) * (r + slack);
    	     // ignore Z in leash for simplicity
    	     return (dx * dx + dy * dy) <= r2;
    	 }

    public void targetEligibleCreature() {
        // If current target is dead, do not drop it immediately if sweep is possible; hold a bit.
        if (committedTarget instanceof Monster) {
            Monster m = (Monster) committedTarget;
            if (m.isDead()) {
                if (m.getSpoilState().isActualSpoiler(player)) {
                    if (lastDeadSeenAt == 0L) lastDeadSeenAt = System.currentTimeMillis();
                    if (System.currentTimeMillis() - lastDeadSeenAt < AutofarmConstants.sweepHoldDuration) {
                        final L2Skill sweeper = player.getSkill(42);
                        if (sweeper != null) useMagicSkill(sweeper, false);
                        return; // keep target briefly
                    }
                }
                committedTarget = null;
                player.setTarget((WorldObject) null);
                lastDeadSeenAt = 0L;
            }
        }

        // keep old target if still valid & visible & not blacklisted & inside anchor & not a boss
        if (committedTarget instanceof Monster) {
            Monster m = (Monster) committedTarget;
            if (!m.isDead() && !isBlacklisted(m) && !isForbiddenBoss(m)
                    && (!anchorSet || isWithinAnchor(m.getX(), m.getY(), m.getZ()))
                    && GeoEngine.getInstance().canSeeTarget(player, m)) {
                return;
            }
            committedTarget = null;
            player.setTarget((WorldObject) null);
        }

        // collect nearby reachable, alive monsters (ignore blacklisted/raids, enforce anchor)
        final List<Monster> targets = getKnownMonstersInRadius(
                player,
                AutofarmConstants.targetingRadius,
                creature -> !isBlacklisted(creature)
                        && !isForbiddenBoss(creature)
                        && (!anchorSet || isWithinAnchor(creature.getX(), creature.getY(), creature.getZ()))
                        && !creature.isInsideZone(ZoneId.PEACE)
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
                if (obj instanceof Monster) {
                    Monster m = (Monster) obj;
                    if (MathUtil.checkIfInRange(radius, player, m, true) && condition.apply(m)) {
                        result.add(m);
                    }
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

    /* -------------------- Debug -------------------- */

    private void dbg(String msg) {
        if (!Config.DEBUG) return;
        LOG.info("[AF][" + player.getName() + "] " + msg);
    }
}
