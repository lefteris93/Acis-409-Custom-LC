CREATE TABLE autopot_state (
    object_id INT NOT NULL PRIMARY KEY,
    enabled BOOLEAN NOT NULL,
    hp_pct INT NOT NULL,
    cp_pct INT NOT NULL,
    mp_pct INT NOT NULL,
    last_hp BIGINT NOT NULL,
    last_cp BIGINT NOT NULL,
    last_mp BIGINT NOT NULL
);
