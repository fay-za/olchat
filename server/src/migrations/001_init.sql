-- OLChat server initial schema (MySQL 8 / MariaDB 10.5+, InnoDB, utf8mb4).
-- Every syncable row carries id (UUID), created_at / updated_at (epoch ms) and deleted (tombstone flag).

CREATE TABLE IF NOT EXISTS schema_migrations (
  version VARCHAR(191) NOT NULL PRIMARY KEY,
  checksum CHAR(64) NOT NULL,
  applied_at BIGINT NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS users (
  id CHAR(36) NOT NULL PRIMARY KEY,
  username VARCHAR(32) NOT NULL,
  email VARCHAR(255) NULL,
  password_hash VARCHAR(100) NOT NULL,
  is_admin TINYINT(1) NOT NULL DEFAULT 0,
  disabled TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  UNIQUE KEY uq_users_username (username),
  UNIQUE KEY uq_users_email (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS refresh_tokens (
  id CHAR(36) NOT NULL PRIMARY KEY,
  user_id CHAR(36) NOT NULL,
  token_hash CHAR(64) NOT NULL,
  expires_at BIGINT NOT NULL,
  revoked TINYINT(1) NOT NULL DEFAULT 0,
  replaced_by CHAR(36) NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  UNIQUE KEY uq_refresh_hash (token_hash),
  KEY idx_refresh_user (user_id),
  CONSTRAINT fk_refresh_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS characters (
  id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NULL,
  name VARCHAR(120) NOT NULL,
  tagline VARCHAR(200) NOT NULL DEFAULT '',
  description MEDIUMTEXT NOT NULL,
  personality TEXT NOT NULL,
  scenario_text TEXT NOT NULL,
  greeting TEXT NOT NULL,
  example_dialogue MEDIUMTEXT NOT NULL,
  avatar_url VARCHAR(600) NULL,
  pronouns VARCHAR(20) NOT NULL DEFAULT 'none',
  category VARCHAR(60) NOT NULL DEFAULT '',
  language VARCHAR(16) NOT NULL DEFAULT 'en',
  visibility ENUM('private','unlisted','public') NOT NULL DEFAULT 'private',
  tags_text VARCHAR(500) NOT NULL DEFAULT '',
  card_json JSON NULL,
  likes_count INT NOT NULL DEFAULT 0,
  comments_count INT NOT NULL DEFAULT 0,
  remix_of_id CHAR(36) NULL,
  creator_id CHAR(36) NULL,
  creator_name VARCHAR(80) NOT NULL DEFAULT '',
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_char_owner (owner_id, updated_at),
  KEY idx_char_public_new (visibility, deleted, created_at),
  KEY idx_char_public_likes (visibility, deleted, likes_count),
  KEY idx_char_category (category),
  FULLTEXT KEY ft_characters (name, tagline, description, personality, tags_text),
  CONSTRAINT fk_char_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS tags (
  id INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(60) NOT NULL,
  UNIQUE KEY uq_tags_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS character_tags (
  character_id CHAR(36) NOT NULL,
  tag_id INT NOT NULL,
  PRIMARY KEY (character_id, tag_id),
  KEY idx_ct_tag (tag_id),
  CONSTRAINT fk_ct_character FOREIGN KEY (character_id) REFERENCES characters(id) ON DELETE CASCADE,
  CONSTRAINT fk_ct_tag FOREIGN KEY (tag_id) REFERENCES tags(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS categories (
  id INT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(60) NOT NULL,
  UNIQUE KEY uq_categories_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS likes (
  user_id CHAR(36) NOT NULL,
  character_id CHAR(36) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, character_id),
  KEY idx_likes_char (character_id, deleted),
  KEY idx_likes_user_updated (user_id, updated_at),
  CONSTRAINT fk_likes_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_likes_character FOREIGN KEY (character_id) REFERENCES characters(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS follows (
  follower_id CHAR(36) NOT NULL,
  followee_id CHAR(36) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (follower_id, followee_id),
  KEY idx_follows_followee (followee_id, deleted),
  CONSTRAINT fk_follows_follower FOREIGN KEY (follower_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_follows_followee FOREIGN KEY (followee_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS comments (
  id CHAR(36) NOT NULL PRIMARY KEY,
  character_id CHAR(36) NOT NULL,
  user_id CHAR(36) NOT NULL,
  body VARCHAR(2000) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  KEY idx_comments_char (character_id, deleted, created_at),
  KEY idx_comments_user (user_id),
  CONSTRAINT fk_comments_character FOREIGN KEY (character_id) REFERENCES characters(id) ON DELETE CASCADE,
  CONSTRAINT fk_comments_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS personas (
  id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NOT NULL,
  name VARCHAR(80) NOT NULL,
  description TEXT NOT NULL,
  avatar_url VARCHAR(600) NULL,
  is_default TINYINT(1) NOT NULL DEFAULT 0,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_personas_owner (owner_id, updated_at),
  CONSTRAINT fk_personas_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS scenarios (
  id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NOT NULL,
  title VARCHAR(160) NOT NULL,
  description TEXT NOT NULL,
  character_id CHAR(36) NULL,
  order_mode VARCHAR(16) NOT NULL DEFAULT 'STRICT',
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_scenarios_owner (owner_id, updated_at),
  CONSTRAINT fk_scenarios_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS scenario_milestones (
  id CHAR(36) NOT NULL PRIMARY KEY,
  scenario_id CHAR(36) NOT NULL,
  position INT NOT NULL DEFAULT 0,
  title VARCHAR(200) NOT NULL,
  what_must_happen TEXT NOT NULL,
  notes TEXT NOT NULL,
  pacing_min INT NULL,
  pacing_max INT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_milestones_scenario (scenario_id, position),
  CONSTRAINT fk_milestones_scenario FOREIGN KEY (scenario_id) REFERENCES scenarios(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS chats (
  id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NOT NULL,
  title VARCHAR(200) NOT NULL DEFAULT '',
  character_ids JSON NOT NULL,
  persona_id CHAR(36) NULL,
  scenario_id CHAR(36) NULL,
  provider_config_id CHAR(36) NULL,
  model VARCHAR(160) NULL,
  generation_overrides JSON NULL,
  wallpaper_override JSON NULL,
  summary_text MEDIUMTEXT NOT NULL,
  summarized_up_to_message_id CHAR(36) NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_chats_owner (owner_id, updated_at),
  CONSTRAINT fk_chats_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS messages (
  id CHAR(36) NOT NULL PRIMARY KEY,
  chat_id CHAR(36) NOT NULL,
  owner_id CHAR(36) NOT NULL,
  role VARCHAR(16) NOT NULL,
  character_id CHAR(36) NULL,
  sort_index BIGINT NOT NULL,
  alternates JSON NOT NULL,
  selected_alternate_index INT NOT NULL DEFAULT 0,
  alternate_meta JSON NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_messages_chat (chat_id, sort_index),
  KEY idx_messages_owner (owner_id, updated_at),
  CONSTRAINT fk_messages_chat FOREIGN KEY (chat_id) REFERENCES chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS pinned_memories (
  id CHAR(36) NOT NULL PRIMARY KEY,
  chat_id CHAR(36) NOT NULL,
  owner_id CHAR(36) NOT NULL,
  text VARCHAR(2000) NOT NULL,
  source_message_id CHAR(36) NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_pinned_chat (chat_id),
  KEY idx_pinned_owner (owner_id, updated_at),
  CONSTRAINT fk_pinned_chat FOREIGN KEY (chat_id) REFERENCES chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS chat_summaries (
  chat_id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NOT NULL,
  summary_text MEDIUMTEXT NOT NULL,
  summarized_up_to_message_id CHAR(36) NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_summaries_owner (owner_id, updated_at),
  CONSTRAINT fk_summaries_chat FOREIGN KEY (chat_id) REFERENCES chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS chat_scenario_state (
  id CHAR(36) NOT NULL PRIMARY KEY,
  chat_id CHAR(36) NOT NULL,
  owner_id CHAR(36) NOT NULL,
  scenario_id CHAR(36) NOT NULL,
  progress JSON NOT NULL,
  judge_counter INT NOT NULL DEFAULT 0,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  UNIQUE KEY uq_state_chat (chat_id, owner_id),
  KEY idx_state_owner (owner_id, updated_at),
  CONSTRAINT fk_state_chat FOREIGN KEY (chat_id) REFERENCES chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS character_voices (
  id CHAR(36) NOT NULL PRIMARY KEY,
  character_id CHAR(36) NOT NULL,
  owner_id CHAR(36) NOT NULL,
  voice_id VARCHAR(160) NOT NULL,
  tts_provider VARCHAR(32) NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  KEY idx_voices_character (character_id),
  CONSTRAINT fk_voices_character FOREIGN KEY (character_id) REFERENCES characters(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_settings (
  user_id CHAR(36) NOT NULL PRIMARY KEY,
  appearance JSON NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  CONSTRAINT fk_settings_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sync_tombstones (
  id CHAR(36) NOT NULL PRIMARY KEY,
  owner_id CHAR(36) NOT NULL,
  entity_type VARCHAR(32) NOT NULL,
  entity_id CHAR(36) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  UNIQUE KEY uq_tombstone (owner_id, entity_type, entity_id),
  KEY idx_tombstone_owner (owner_id, updated_at),
  CONSTRAINT fk_tombstone_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
