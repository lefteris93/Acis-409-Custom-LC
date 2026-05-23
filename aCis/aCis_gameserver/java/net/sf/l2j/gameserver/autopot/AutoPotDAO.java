package net.sf.l2j.gameserver.autopot;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import net.sf.l2j.commons.pool.ConnectionPool;

public final class AutoPotDAO {
    private static final String INSERT_SQL   = "INSERT INTO autopot_state (object_id, enabled, hp_pct, cp_pct, mp_pct, last_hp, last_cp, last_mp) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String UPDATE_SQL   = "UPDATE autopot_state SET enabled=?, hp_pct=?, cp_pct=?, mp_pct=?, last_hp=?, last_cp=?, last_mp=? WHERE object_id=?";
    private static final String SELECT_SQL   = "SELECT enabled, hp_pct, cp_pct, mp_pct, last_hp, last_cp, last_mp FROM autopot_state WHERE object_id=?";

    private AutoPotDAO() {
    }

    public static AutoPotState load(int objectId) {
        AutoPotState state = null;
        try (Connection con = ConnectionPool.getConnection();
             PreparedStatement ps = con.prepareStatement(SELECT_SQL)) {
            ps.setInt(1, objectId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    state = new AutoPotState();
                    state.setEnabledGlobal(rs.getBoolean("enabled"));
                    state.setHpPct(rs.getInt("hp_pct"));
                    state.setCpPct(rs.getInt("cp_pct"));
                    state.setMpPct(rs.getInt("mp_pct"));
                    // last use times get loaded
                    state.markHpUsed(rs.getLong("last_hp"));
                    state.markCpUsed(rs.getLong("last_cp"));
                    state.markMpUsed(rs.getLong("last_mp"));
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return state;
    }

    public static boolean save(int objectId, AutoPotState state) {
        boolean result = false;
        try (Connection con = ConnectionPool.getConnection()) {
            if (load(objectId) == null) {
                try (PreparedStatement ps = con.prepareStatement(INSERT_SQL)) {
                    ps.setInt(1, objectId);
                    ps.setBoolean(2, state.isEnabledGlobal());
                    ps.setInt(3, state.getHpPct());
                    ps.setInt(4, state.getCpPct());
                    ps.setInt(5, state.getMpPct());
                    ps.setLong(6, state.getLastHpUse());
                    ps.setLong(7, state.getLastCpUse());
                    ps.setLong(8, state.getLastMpUse());
                    result = (ps.executeUpdate() > 0);
                }
            } else {
                try (PreparedStatement ps = con.prepareStatement(UPDATE_SQL)) {
                    ps.setBoolean(1, state.isEnabledGlobal());
                    ps.setInt(2, state.getHpPct());
                    ps.setInt(3, state.getCpPct());
                    ps.setInt(4, state.getMpPct());
                    ps.setLong(5, state.getLastHpUse());
                    ps.setLong(6, state.getLastCpUse());
                    ps.setLong(7, state.getLastMpUse());
                    ps.setInt(8, objectId);
                    result = (ps.executeUpdate() > 0);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return result;
    }
}
