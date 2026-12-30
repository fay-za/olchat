-- Moderator account type: moderators may remove public characters and comments (administrators keep all powers).
ALTER TABLE users ADD COLUMN is_moderator TINYINT(1) NOT NULL DEFAULT 0 AFTER is_admin;
