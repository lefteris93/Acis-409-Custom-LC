package net.sf.l2j.gameserver.autofarm;

import java.util.Arrays;
import java.util.List;

public class AutofarmConstants {
    public final static Integer shortcutsPageIndex = 9;
    public final static Integer targetingRadius = 2000;
    public final static Integer lowLifePercentageThreshold = 30;
    public final static Integer useMpPotsPercentageThreshold = 30;
    public final static Integer useHpPotsPercentageThreshold = 30;
    public final static Integer mpPotItemId = 728;
    public final static Integer hpPotItemId = 1539;
    public final static Integer hpPotSkillId = 2037;

    public final static List<Integer> attackSlots = Arrays.asList(0, 1, 2, 3);
    public final static List<Integer> chanceSlots = Arrays.asList(4, 5);
    public final static List<Integer> selfSlots = Arrays.asList(6, 7, 8, 9);
    public final static List<Integer> lowLifeSlots = Arrays.asList(10, 11);
    public static int  farmAnchorMaxRadius = 1200; // already referenced
    public static int  leashSlack = 120;           // small tolerance beyond radius
    public static int  anchorReturnIdleMs = 10000; // optional idle return

}