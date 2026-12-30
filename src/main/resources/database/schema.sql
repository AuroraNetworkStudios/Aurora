CREATE TABLE IF NOT EXISTS `%user_table%`
(
    id INT AUTO_INCREMENT PRIMARY KEY,
    player_uuid VARCHAR(36) NOT NULL,
    profile     VARCHAR(36) NOT NULL DEFAULT '',
    holder      VARCHAR(50) NOT NULL,
    data        MEDIUMTEXT,
    UNIQUE KEY unique_player_profile_holder (player_uuid, profile, holder),
    INDEX idx_player_uuid (player_uuid)
) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `%sync_table%`
(
    player_uuid VARCHAR(36) NOT NULL PRIMARY KEY,
    created     TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `%leaderboard_table%`
(
    id           INT AUTO_INCREMENT PRIMARY KEY,
    player_uuid  VARCHAR(36) NOT NULL,
    name         VARCHAR(50) NOT NULL,
    board        VARCHAR(50) NOT NULL,
    value        DOUBLE DEFAULT 0.0,
    profile      VARCHAR(36) NOT NULL DEFAULT '',
    profile_name VARCHAR(255),
    UNIQUE KEY unique_player_profile_board (player_uuid, profile, board),
    INDEX idx_board_value (board, value)
) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;