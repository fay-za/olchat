-- 0.12.0: friends (mutual, via requests) and shared group chats (members, characters, invites, messages).

CREATE TABLE IF NOT EXISTS friend_requests (
  id CHAR(36) NOT NULL PRIMARY KEY,
  from_user_id CHAR(36) NOT NULL,
  to_user_id CHAR(36) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  UNIQUE KEY uq_friend_request_pair (from_user_id, to_user_id),
  KEY idx_friend_requests_to (to_user_id, status),
  CONSTRAINT fk_friend_requests_from FOREIGN KEY (from_user_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_friend_requests_to FOREIGN KEY (to_user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS friendships (
  user_low CHAR(36) NOT NULL,
  user_high CHAR(36) NOT NULL,
  created_at BIGINT NOT NULL,
  PRIMARY KEY (user_low, user_high),
  KEY idx_friendships_high (user_high),
  CONSTRAINT fk_friendships_low FOREIGN KEY (user_low) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_friendships_high FOREIGN KEY (user_high) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS group_chats (
  id CHAR(36) NOT NULL PRIMARY KEY,
  name VARCHAR(200) NOT NULL DEFAULT '',
  owner_id CHAR(36) NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  KEY idx_group_chats_owner (owner_id),
  CONSTRAINT fk_group_chats_owner FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS group_chat_members (
  group_id CHAR(36) NOT NULL,
  user_id CHAR(36) NOT NULL,
  role VARCHAR(16) NOT NULL DEFAULT 'member',
  joined_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (group_id, user_id),
  KEY idx_group_members_user (user_id, deleted),
  CONSTRAINT fk_group_members_group FOREIGN KEY (group_id) REFERENCES group_chats(id) ON DELETE CASCADE,
  CONSTRAINT fk_group_members_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS group_chat_characters (
  group_id CHAR(36) NOT NULL,
  id CHAR(36) NOT NULL,
  position INT NOT NULL DEFAULT 0,
  name VARCHAR(120) NOT NULL,
  description TEXT NOT NULL,
  personality TEXT NOT NULL,
  pronouns VARCHAR(20) NOT NULL DEFAULT 'none',
  greeting TEXT NOT NULL,
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (group_id, id),
  CONSTRAINT fk_group_characters_group FOREIGN KEY (group_id) REFERENCES group_chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS group_chat_invites (
  id CHAR(36) NOT NULL PRIMARY KEY,
  group_id CHAR(36) NOT NULL,
  inviter_id CHAR(36) NOT NULL,
  invitee_id CHAR(36) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  created_at BIGINT NOT NULL,
  updated_at BIGINT NOT NULL,
  UNIQUE KEY uq_group_invite (group_id, invitee_id),
  KEY idx_group_invites_invitee (invitee_id, status),
  CONSTRAINT fk_group_invites_group FOREIGN KEY (group_id) REFERENCES group_chats(id) ON DELETE CASCADE,
  CONSTRAINT fk_group_invites_inviter FOREIGN KEY (inviter_id) REFERENCES users(id) ON DELETE CASCADE,
  CONSTRAINT fk_group_invites_invitee FOREIGN KEY (invitee_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS group_chat_messages (
  seq BIGINT NOT NULL AUTO_INCREMENT,
  id CHAR(36) NOT NULL,
  group_id CHAR(36) NOT NULL,
  sender_id CHAR(36) NULL,
  sender_name VARCHAR(80) NOT NULL DEFAULT '',
  role VARCHAR(16) NOT NULL DEFAULT 'USER',
  character_id CHAR(36) NULL,
  text MEDIUMTEXT NOT NULL,
  created_at BIGINT NOT NULL,
  deleted TINYINT(1) NOT NULL DEFAULT 0,
  PRIMARY KEY (seq),
  UNIQUE KEY uq_group_message_id (id),
  KEY idx_group_messages_group (group_id, seq),
  CONSTRAINT fk_group_messages_group FOREIGN KEY (group_id) REFERENCES group_chats(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
