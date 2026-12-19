SET NAMES utf8mb4;
CREATE TABLE app_user (
 id CHAR(36) PRIMARY KEY, token_hash BINARY(32) UNIQUE NOT NULL,
 created_at DATETIME(3) NOT NULL, expires_at DATETIME(3) NOT NULL, revoked_at DATETIME(3)
);
CREATE TABLE template_category (
 id VARCHAR(64) PRIMARY KEY, name VARCHAR(64) NOT NULL, sort_order INT NOT NULL
);
CREATE TABLE material_template (
 id VARCHAR(64) PRIMARY KEY, category_id VARCHAR(64) NOT NULL,
 title VARCHAR(100) NOT NULL, description VARCHAR(500) NOT NULL,
 cover_key VARCHAR(255) NOT NULL, sample_key VARCHAR(255) NOT NULL,
 required_image_count SMALLINT NOT NULL CHECK (required_image_count > 0),
 accepted_mime_types JSON NOT NULL, max_file_size_bytes BIGINT NOT NULL CHECK (max_file_size_bytes > 0),
 sort_order INT NOT NULL, INDEX(category_id,sort_order,id),
 FOREIGN KEY (category_id) REFERENCES template_category(id)
);
CREATE TABLE asset (
 id CHAR(36) PRIMARY KEY, user_id CHAR(36) NOT NULL, template_id VARCHAR(64) NOT NULL,
 storage_key VARCHAR(255) NOT NULL UNIQUE, mime_type VARCHAR(64) NOT NULL,
 size_bytes BIGINT NOT NULL CHECK (size_bytes>0), created_at DATETIME(3) NOT NULL,
 INDEX(user_id,created_at), FOREIGN KEY(user_id) REFERENCES app_user(id),
 FOREIGN KEY(template_id) REFERENCES material_template(id)
);
CREATE TABLE admission_guard (id SMALLINT PRIMARY KEY);
INSERT INTO admission_guard VALUES (1);
CREATE TABLE creation_task (
 id CHAR(36) PRIMARY KEY, user_id CHAR(36) NOT NULL, template_id VARCHAR(64) NOT NULL,
 template_title VARCHAR(100) NOT NULL, idempotency_key CHAR(36) NOT NULL, request_hash BINARY(32) NOT NULL,
 status ENUM('QUEUED','RUNNING','SUCCEEDED','FAILED') NOT NULL,
 stage ENUM('CHECK','GENERATE','FINALIZE','PREPARE','LAYOUT','ENCODE','VERIFY'), version INT NOT NULL DEFAULT 0,
 step_ms INT NOT NULL CHECK (step_ms BETWEEN 0 AND 30000), fail_at ENUM('CHECK','GENERATE','FINALIZE','PREPARE','LAYOUT','ENCODE','VERIFY'),
 result_key VARCHAR(255), failure_code VARCHAR(64), failure_message VARCHAR(255),
 created_at DATETIME(3) NOT NULL, updated_at DATETIME(3) NOT NULL, finished_at DATETIME(3),
 UNIQUE(user_id,idempotency_key), INDEX(user_id,created_at DESC,id DESC),
 INDEX(status,created_at,id), INDEX(user_id,status,created_at,id),
 FOREIGN KEY(user_id) REFERENCES app_user(id), FOREIGN KEY(template_id) REFERENCES material_template(id),
 CHECK ((status IN ('SUCCEEDED','FAILED')) = (finished_at IS NOT NULL)),
 CHECK ((status='SUCCEEDED') = (result_key IS NOT NULL)),
 CHECK ((status='FAILED') = (failure_code IS NOT NULL)),
 CHECK ((status='FAILED') = (failure_message IS NOT NULL)),
 CHECK ((status='QUEUED' AND stage IS NULL) OR (status='RUNNING' AND stage IS NOT NULL)
  OR (status='SUCCEEDED' AND stage IS NOT NULL AND stage='FINALIZE')
  OR (status='FAILED' AND (stage IS NOT NULL OR failure_code='INTERRUPTED')))
);
CREATE TABLE task_asset (
 task_id CHAR(36) NOT NULL, slot_no SMALLINT NOT NULL CHECK (slot_no>0), asset_id CHAR(36) NOT NULL,
 PRIMARY KEY(task_id,slot_no), UNIQUE(task_id,asset_id),
 FOREIGN KEY(task_id) REFERENCES creation_task(id), FOREIGN KEY(asset_id) REFERENCES asset(id)
);
CREATE TABLE task_event (
 task_id CHAR(36) NOT NULL, version INT NOT NULL, status VARCHAR(16) NOT NULL,
 stage VARCHAR(16), failure_code VARCHAR(64), occurred_at DATETIME(3) NOT NULL,
 PRIMARY KEY(task_id,version), FOREIGN KEY(task_id) REFERENCES creation_task(id)
);
