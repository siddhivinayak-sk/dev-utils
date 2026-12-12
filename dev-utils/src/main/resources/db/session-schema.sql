CREATE TABLE IF NOT EXISTS session_state (
  id INTEGER PRIMARY KEY DEFAULT 1,
  window_x INTEGER,
  window_y INTEGER,
  window_w INTEGER,
  window_h INTEGER,
  window_maximized BOOLEAN NOT NULL,
  active_tab_index INTEGER NOT NULL,
  appearance_json VARCHAR NOT NULL,
  saved_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS application_preference (
  preference_key VARCHAR PRIMARY KEY,
  preference_value VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_tab (
  ordinal INTEGER PRIMARY KEY,
  utility_id VARCHAR NOT NULL,
  title VARCHAR NOT NULL,
  options_json VARCHAR NOT NULL,
  content_kind VARCHAR NOT NULL,
  content_text VARCHAR,
  original_bytes BIGINT,
  charset VARCHAR NOT NULL,
  line_ending VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_favorite (
  ordinal INTEGER PRIMARY KEY,
  utility_id VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_recent_file (
  ordinal INTEGER PRIMARY KEY,
  path VARCHAR NOT NULL,
  charset VARCHAR NOT NULL,
  last_used_at VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_dismissed_notice (
  ordinal INTEGER PRIMARY KEY,
  utility_id VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_recipe (
  ordinal INTEGER PRIMARY KEY,
  recipe_id VARCHAR NOT NULL,
  name VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS session_recipe_step (
  recipe_ordinal INTEGER NOT NULL,
  step_ordinal INTEGER NOT NULL,
  utility_id VARCHAR NOT NULL,
  options_json VARCHAR NOT NULL,
  PRIMARY KEY (recipe_ordinal, step_ordinal)
);

CREATE TABLE IF NOT EXISTS utility_preset (
  id UUID PRIMARY KEY,
  utility_id VARCHAR NOT NULL,
  preset_key VARCHAR NOT NULL,
  preset_key_folded VARCHAR NOT NULL,
  description VARCHAR,
  options_json VARCHAR NOT NULL,
  input_text VARCHAR,
  secondary_text VARCHAR,
  charset VARCHAR NOT NULL,
  auto_run BOOLEAN NOT NULL,
  created_at TIMESTAMP NOT NULL,
  modified_at TIMESTAMP NOT NULL,
  last_used_at TIMESTAMP,
  UNIQUE (utility_id, preset_key_folded)
);

CREATE TABLE IF NOT EXISTS utility_preset_secret (
  configuration_id UUID NOT NULL,
  secret_role VARCHAR NOT NULL,
  protection VARCHAR NOT NULL,
  secret_format VARCHAR NOT NULL,
  secret_bytes BLOB NOT NULL,
  kdf_salt BLOB,
  cipher_nonce BLOB,
  PRIMARY KEY (configuration_id, secret_role)
);

CREATE TABLE IF NOT EXISTS http_vault_secret (
  configuration_id UUID NOT NULL,
  secret_role VARCHAR NOT NULL,
  protection VARCHAR NOT NULL,
  secret_format VARCHAR NOT NULL,
  secret_bytes BLOB NOT NULL,
  kdf_salt BLOB,
  cipher_nonce BLOB,
  PRIMARY KEY (configuration_id, secret_role)
);

CREATE TABLE IF NOT EXISTS session_recent_utility (
  ordinal INTEGER PRIMARY KEY,
  utility_id VARCHAR NOT NULL
);

ALTER TABLE session_tab ADD COLUMN IF NOT EXISTS preset_id VARCHAR;

ALTER TABLE session_tab ADD COLUMN IF NOT EXISTS secondary_text VARCHAR;

ALTER TABLE session_tab ADD COLUMN IF NOT EXISTS auto_run BOOLEAN;
