package net.sf.l2j.gameserver.autopot;

import net.sf.l2j.Config;
import net.sf.l2j.gameserver.model.actor.Player;

public final class AutoPotState {
    public static final int DEFAULT_HP_PCT = 55;
    public static final int DEFAULT_CP_PCT = 65;
    public static final int DEFAULT_MP_PCT = 30;

    private boolean enabledGlobal = false;
    private boolean enabledHP = true;
    private boolean enabledCP = true;
    private boolean enabledMP = false;

    private int hpPct = DEFAULT_HP_PCT;
    private int cpPct = DEFAULT_CP_PCT;
    private int mpPct = DEFAULT_MP_PCT;

    private long lastHpUse = 0L;
    private long lastCpUse = 0L;
    private long lastMpUse = 0L;
    private long lastTick = 0L;

    public AutoPotState() {
    }

    public static AutoPotState load(Player player) {
        AutoPotState st = null;
        try {
            Class<?> dao = Class.forName("net.sf.l2j.gameserver.autopot.AutoPotDAO");
            st = (AutoPotState) dao.getMethod("load", int.class).invoke(null, player.getObjectId());
        } catch (ClassNotFoundException e) {
            // DAO not present fine.
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (st == null) {
            st = new AutoPotState();
        }
        st.hpPct = clampPct(st.hpPct);
        st.cpPct = clampPct(st.cpPct);
        st.mpPct = clampPct(st.mpPct);
        return st;
    }

    public boolean save(Player player) {
        try {
            Class<?> dao = Class.forName("net.sf.l2j.gameserver.autopot.AutoPotDAO");
            Object result = dao.getMethod("save", int.class, AutoPotState.class).invoke(null, player.getObjectId(), this);
            if (result instanceof Boolean) {
                return (Boolean) result;
            }
            return true;
        } catch (ClassNotFoundException e) {
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }

    public boolean isAllowedToRunFor(Player player) {
        if (!Config.AUTOPOT_ENABLED) return false;
        if (!enabledGlobal) return false;
        if (player == null || player.isAlikeDead() || player.isDead()) return false;
        return true;
    }

    public boolean canUseHpNow(long now) {
        return (now - lastHpUse) >= Math.max(0, Config.AUTOPOT_COOLDOWN_HP_MS);
    }

    public boolean canUseCpNow(long now) {
        return (now - lastCpUse) >= Math.max(0, Config.AUTOPOT_COOLDOWN_CP_MS);
    }

    public boolean canUseMpNow(long now) {
        return (now - lastMpUse) >= Math.max(0, Config.AUTOPOT_COOLDOWN_MP_MS);
    }

    public void markHpUsed(long now) { lastHpUse = now; }
    public void markCpUsed(long now) { lastCpUse = now; }
    public void markMpUsed(long now) { lastMpUse = now; }

    public long getLastTick() { return lastTick; }
    public void setLastTick(long t) { lastTick = t; }

    public boolean isEnabledGlobal() { return enabledGlobal; }
    public void setEnabledGlobal(boolean e) { enabledGlobal = e; }

    public boolean isEnabledHP() { return enabledHP; }
    public void setEnabledHP(boolean e) { enabledHP = e; }

    public boolean isEnabledCP() { return enabledCP; }
    public void setEnabledCP(boolean e) { enabledCP = e; }

    public boolean isEnabledMP() { return enabledMP; }
    public void setEnabledMP(boolean e) { enabledMP = e; }

    public int getHpPct() { return hpPct; }
    public void setHpPct(int p) { hpPct = clampPct(p); }

    public int getCpPct() { return cpPct; }
    public void setCpPct(int p) { cpPct = clampPct(p); }

    public int getMpPct() { return mpPct; }
    public void setMpPct(int p) { mpPct = clampPct(p); }

    public long getLastHpUse() { return lastHpUse; }
    public long getLastCpUse() { return lastCpUse; }
    public long getLastMpUse() { return lastMpUse; }

    private static int clampPct(int v) {
        if (v < 1) return 1;
        if (v > 99) return 99;
        return v;
    }

    @Override
    public String toString() {
        return "AutoPotState{" +
               "enabledGlobal=" + enabledGlobal +
               ", enabledHP=" + enabledHP +
               ", enabledCP=" + enabledCP +
               ", enabledMP=" + enabledMP +
               ", hpPct=" + hpPct +
               ", cpPct=" + cpPct +
               ", mpPct=" + mpPct +
               ", lastHpUse=" + lastHpUse +
               ", lastCpUse=" + lastCpUse +
               ", lastMpUse=" + lastMpUse +
               ", lastTick=" + lastTick +
               '}';
    }
}
