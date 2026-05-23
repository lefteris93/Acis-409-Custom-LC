-- Custom NPC spawn table
-- Full install script for fresh databases.
-- Use this file when the custom_npc_spawn table does not already exist.

CREATE TABLE IF NOT EXISTS custom_npc_spawn (
  id INT NOT NULL AUTO_INCREMENT,
  npc_id INT NOT NULL,
  x INT NOT NULL,
  y INT NOT NULL,
  z INT NOT NULL,
  heading INT NOT NULL DEFAULT 0,
  respawn INT NOT NULL DEFAULT 60,
  PRIMARY KEY (id),
  KEY idx_custom_spawn_npc (npc_id)
);
