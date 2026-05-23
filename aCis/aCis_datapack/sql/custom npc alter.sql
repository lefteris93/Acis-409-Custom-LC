-- Always back up first!
-- CREATE TABLE custom_npc_spawn_backup AS SELECT * FROM custom_npc_spawn;

ALTER TABLE custom_npc_spawn
  CHANGE COLUMN npc_template_id npc_id INT NOT NULL,
  CHANGE COLUMN loc_x           x      INT NOT NULL,
  CHANGE COLUMN loc_y           y      INT NOT NULL,
  CHANGE COLUMN loc_z           z      INT NOT NULL,
  CHANGE COLUMN respawn_delay   respawn INT NOT NULL;

-- (Optional) Ensure sensible defaults / index
ALTER TABLE custom_npc_spawn
  MODIFY COLUMN heading INT NOT NULL DEFAULT 0,
  MODIFY COLUMN respawn INT NOT NULL DEFAULT 60;

CREATE INDEX IF NOT EXISTS idx_custom_spawn_npc ON custom_npc_spawn (npc_id);
