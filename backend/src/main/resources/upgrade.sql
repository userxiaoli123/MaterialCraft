-- Additive upgrade for both the original data volume and a fresh database.
-- Keep the three legacy ENUM positions intact. Never rebuild the table on restart.
SET @upgrade = IF(EXISTS(
  SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='creation_task' AND column_name='stage' AND column_type LIKE '%PREPARE%'
), 'DO 0', 'ALTER TABLE creation_task
  MODIFY stage ENUM(''CHECK'',''GENERATE'',''FINALIZE'',''PREPARE'',''LAYOUT'',''ENCODE'',''VERIFY''),
  MODIFY fail_at ENUM(''CHECK'',''GENERATE'',''FINALIZE'',''PREPARE'',''LAYOUT'',''ENCODE'',''VERIFY'')');
PREPARE upgrade_task FROM @upgrade;
EXECUTE upgrade_task;
DEALLOCATE PREPARE upgrade_task;

CREATE TABLE IF NOT EXISTS member_account (
  user_id CHAR(36) PRIMARY KEY,
  username VARCHAR(32) NOT NULL UNIQUE,
  display_name VARCHAR(32) NOT NULL,
  salt BINARY(16) NOT NULL,
  password_hash BINARY(32) NOT NULL,
  demo BOOLEAN NOT NULL DEFAULT FALSE,
  FOREIGN KEY(user_id) REFERENCES app_user(id)
);
CREATE TABLE IF NOT EXISTS login_session (
  token_hash BINARY(32) PRIMARY KEY,
  user_id CHAR(36) NOT NULL,
  expires_at DATETIME(3) NOT NULL, INDEX(expires_at),
  FOREIGN KEY(user_id) REFERENCES member_account(user_id)
);

-- Member owners never have usable guest credentials. Demo logins are public by design.
INSERT INTO app_user(id, token_hash, created_at, expires_at) VALUES
 ('aa99101e-a014-4d66-917e-bcab935db6dd', RANDOM_BYTES(32), UTC_TIMESTAMP(3), UTC_TIMESTAMP(3)),
 ('889713f5-b3a6-4e5a-b3e4-06fce99361fa', RANDOM_BYTES(32), UTC_TIMESTAMP(3), UTC_TIMESTAMP(3))
 ON DUPLICATE KEY UPDATE id=app_user.id;
INSERT INTO member_account(user_id,username,display_name,salt,password_hash,demo) VALUES
 ('aa99101e-a014-4d66-917e-bcab935db6dd','demo01','林溪',
 X'ab081cfa81d2374931a5795760b718cd',X'aaf0600d72b109049fbc0e21383ec5b09be43cb075dd2580518da7c74de4e435',TRUE),
 ('889713f5-b3a6-4e5a-b3e4-06fce99361fa','demo02','陆遥',
 X'7f7eb0192e1ca93defafe19e4570c155',X'763c56e981ebf509d75f8665a13c155329083da7d12103f1282b2f46eac9913c',TRUE)
 ON DUPLICATE KEY UPDATE user_id=member_account.user_id;
