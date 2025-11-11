package net.sf.l2j.gameserver.autofarm;

import java.util.List;
import net.sf.l2j.Config;

public class AutofarmConstants {
public static final int shortcutsPageIndex = Config.AUTOFARM_SHORTCUTS_PAGE;
public static final int targetingRadius = Config.AUTOFARM_TARGET_RADIUS;
public static final int lowLifePercentageThreshold = Config.AUTOFARM_LOW_HP_THRESHOLD;
public static final int useMpPotsPercentageThreshold = Config.AUTOFARM_USE_MP_POTS_PERCENT;
public static final int useHpPotsPercentageThreshold = Config.AUTOFARM_USE_HP_POTS_PERCENT;
public static final int mpPotItemId = Config.AUTOFARM_MP_POT_ITEM_ID;
public static final int hpPotItemId = Config.AUTOFARM_HP_POT_ITEM_ID;
public static final int hpPotSkillId = Config.AUTOFARM_HP_POT_SKILL_ID;
public static final List<Integer> attackSlots = Config.AUTOFARM_ATTACK_SLOTS;
public static final List<Integer> chanceSlots = Config.AUTOFARM_CHANCE_SLOTS;
public static final List<Integer> selfSlots = Config.AUTOFARM_SELF_SLOTS;
public static final List<Integer> lowLifeSlots = Config.AUTOFARM_LOW_LIFE_SLOTS;
public static final int farmAnchorMaxRadius = Config.AUTOFARM_ANCHOR_MAX_RADIUS;
public static final int leashSlack = Config.AUTOFARM_LEASH_SLACK;
public static final int anchorReturnIdleMs = Config.AUTOFARM_RETURN_TO_ANCHOR_MS;

public static final int minCastInterval      = Config.AUTOFARM_MIN_CAST_INTERVAL;
public static final int followNudgeInterval  = Config.AUTOFARM_FOLLOW_NUDGE_INTERVAL;
public static final int blacklistDuration    = Config.AUTOFARM_BLACKLIST_DURATION;
public static final int sweepHoldDuration    = Config.AUTOFARM_SWEEP_HOLD_DURATION;
public static final int stuckTicksThreshold  = Config.AUTOFARM_STUCK_TICKS_THRESHOLD;
public static final int stuckMoveDelta       = Config.AUTOFARM_STUCK_MOVE_DELTA;
public static final int defaultRange         = Config.AUTOFARM_DEFAULT_RANGE;


}
