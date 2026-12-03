CREATE TABLE IF NOT EXISTS schema_meta (
  id INTEGER PRIMARY KEY DEFAULT 1,
  schema_version INTEGER NOT NULL,
  app_version VARCHAR NOT NULL,
  created_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS configuration (
  id UUID PRIMARY KEY,
  name VARCHAR NOT NULL UNIQUE,
  description VARCHAR,
  category VARCHAR NOT NULL,
  algorithm_id VARCHAR NOT NULL,
  parameters_json VARCHAR NOT NULL,
  key_id VARCHAR,
  key_kind VARCHAR,
  public_key_format VARCHAR,
  public_key_bytes BLOB,
  certificate_chain_json VARCHAR,
  created_at TIMESTAMP NOT NULL,
  modified_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS configuration_secret (
  configuration_id UUID NOT NULL,
  secret_role VARCHAR NOT NULL,
  protection VARCHAR NOT NULL,
  secret_format VARCHAR NOT NULL,
  secret_bytes BLOB NOT NULL,
  kdf_salt BLOB,
  cipher_nonce BLOB,
  PRIMARY KEY (configuration_id, secret_role)
);

CREATE TABLE IF NOT EXISTS secret_protection_meta (
  id INTEGER PRIMARY KEY DEFAULT 1,
  enabled BOOLEAN NOT NULL,
  kdf_name VARCHAR,
  kdf_params_json VARCHAR,
  verifier BLOB
);

CREATE TABLE IF NOT EXISTS mcp_settings (
  id INTEGER PRIMARY KEY DEFAULT 1,
  enabled BOOLEAN NOT NULL,
  bind_address VARCHAR NOT NULL,
  port INTEGER NOT NULL,
  endpoint_path VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS mcp_tool_state (
  tool_name VARCHAR PRIMARY KEY,
  enabled BOOLEAN NOT NULL
);

CREATE TABLE IF NOT EXISTS ui_settings (
  id INTEGER PRIMARY KEY DEFAULT 1,
  theme VARCHAR NOT NULL,
  window_x INTEGER,
  window_y INTEGER,
  window_w INTEGER,
  window_h INTEGER,
  window_maximized BOOLEAN,
  last_tool_window VARCHAR,
  word_wrap BOOLEAN NOT NULL,
  show_log_panel BOOLEAN NOT NULL
);

ALTER TABLE ui_settings ADD COLUMN IF NOT EXISTS window_maximized BOOLEAN;

CREATE TABLE IF NOT EXISTS note (
  id UUID PRIMARY KEY,
  title VARCHAR NOT NULL,
  mode VARCHAR NOT NULL,
  body_protected BOOLEAN NOT NULL,
  body_plain VARCHAR,
  color VARCHAR,
  folder VARCHAR,
  pinned BOOLEAN NOT NULL DEFAULT false,
  deleted_at TIMESTAMP,
  created_at TIMESTAMP NOT NULL,
  modified_at TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS note_secret (
  note_id UUID PRIMARY KEY,
  protection VARCHAR NOT NULL,
  secret_format VARCHAR NOT NULL,
  secret_bytes BLOB NOT NULL,
  kdf_salt BLOB,
  cipher_nonce BLOB
);

CREATE TABLE IF NOT EXISTS note_tag (
  note_id UUID NOT NULL,
  tag VARCHAR NOT NULL,
  PRIMARY KEY (note_id, tag)
);

CREATE TABLE IF NOT EXISTS mcp_tool_selector_profile (
  id INTEGER PRIMARY KEY DEFAULT 1,
  active_profile VARCHAR NOT NULL DEFAULT 'custom'
);

CREATE TABLE IF NOT EXISTS mcp_file_allow_list (
  ordinal INTEGER PRIMARY KEY,
  directory VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS mcp_host_allow_list (
  ordinal INTEGER PRIMARY KEY,
  host_pattern VARCHAR NOT NULL
);

CREATE TABLE IF NOT EXISTS mcp_server_limits (
  id INTEGER PRIMARY KEY DEFAULT 1,
  max_result_bytes BIGINT NOT NULL DEFAULT 1048576,
  allow_private_addresses BOOLEAN NOT NULL DEFAULT false
);
