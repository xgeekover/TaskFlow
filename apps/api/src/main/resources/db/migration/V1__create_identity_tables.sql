-- V1 · identity(users, password_reset_tokens, Spring Session) + shared(audit_logs) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE users (
  id            UUID         NOT NULL,
  email         VARCHAR(254) COLLATE utf8mb4_nopad_bin NOT NULL,
  password_hash VARCHAR(255) COLLATE utf8mb4_nopad_bin NOT NULL,
  display_name  VARCHAR(50)  NOT NULL,
  locale        VARCHAR(5)   COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'ko',
  time_zone     VARCHAR(64)  COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'Asia/Seoul',
  version       BIGINT       NOT NULL DEFAULT 0,
  created_at    DATETIME(6)  NOT NULL,
  updated_at    DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_users__email UNIQUE (email),
  CONSTRAINT ck_users__email_normalized CHECK (email REGEXP '^[^[:space:]A-Z]+@[^[:space:]A-Z]+$'),
  CONSTRAINT ck_users__display_name_not_blank CHECK (CHAR_LENGTH(TRIM(display_name)) > 0),
  CONSTRAINT ck_users__locale CHECK (locale IN ('ko', 'en')),
  CONSTRAINT ck_users__time_zone_format CHECK (time_zone REGEXP '^[A-Za-z][A-Za-z0-9_+/-]*$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE password_reset_tokens (
  id         UUID        NOT NULL,
  user_id    UUID        NOT NULL,
  token_hash BINARY(32)  NOT NULL,
  expires_at DATETIME(6) NOT NULL,
  used_at    DATETIME(6) NULL,
  created_at DATETIME(6) NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_password_reset_tokens__token_hash UNIQUE (token_hash),
  KEY ix_password_reset_tokens__user_id (user_id),
  KEY ix_password_reset_tokens__expires_at (expires_at),
  CONSTRAINT fk_password_reset_tokens__users FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE ON UPDATE RESTRICT,
  CONSTRAINT ck_password_reset_tokens__expires_after_created CHECK (expires_at > created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

-- ── Spring Session JDBC 4.1.1 공식 DDL — 원문 그대로(한 글자도 바꾸지 않음, D-012·D-041) ──────────────
-- 출처: spring-session-jdbc-4.1.1.jar!/org/springframework/session/jdbc/schema-mysql.sql
--       (4.1.1 jar 에는 schema-mariadb.sql 이 없다. jar SHA-1 012ba9200d149037afe924f0433fe91f77959f96 = Maven Central .sha1)
-- 원문 파일 SHA-256 12681613b92971e864acd78fd83f4124fa84a167585c09286ecafcc5aaa7a5f9 — 아래 블록과 같아야 한다(MigrationFilesTest 가 검사).
-- 대문자 테이블명 유지(lower_case_table_names=0), 문자셋 절 없음 → DB 기본(utf8mb4_uca1400_ai_ci) 상속. PK 이름은 MariaDB 가 무시(경고 1280).
-- spring-session-jdbc:begin
CREATE TABLE SPRING_SESSION (
	PRIMARY_ID CHAR(36) NOT NULL,
	SESSION_ID CHAR(36) NOT NULL,
	CREATION_TIME BIGINT NOT NULL,
	LAST_ACCESS_TIME BIGINT NOT NULL,
	MAX_INACTIVE_INTERVAL INT NOT NULL,
	EXPIRY_TIME BIGINT NOT NULL,
	PRINCIPAL_NAME VARCHAR(100),
	CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID)
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC;

CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
	SESSION_PRIMARY_ID CHAR(36) NOT NULL,
	ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
	ATTRIBUTE_BYTES BLOB NOT NULL,
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
	CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID) REFERENCES SPRING_SESSION(PRIMARY_ID) ON DELETE CASCADE
) ENGINE=InnoDB ROW_FORMAT=DYNAMIC;
-- spring-session-jdbc:end

CREATE TABLE audit_logs (
  id           UUID         NOT NULL,
  event_type   VARCHAR(50)  COLLATE utf8mb4_nopad_bin NOT NULL,
  actor_id     UUID         NULL,
  workspace_id UUID         NULL,
  project_id   UUID         NULL,
  target_type  VARCHAR(50)  COLLATE utf8mb4_nopad_bin NULL,
  target_id    UUID         NULL,
  ip_address   VARCHAR(45)  COLLATE utf8mb4_nopad_bin NULL,
  user_agent   VARCHAR(500) NULL,
  details      JSON         NULL,
  created_at   DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  KEY ix_audit_logs__workspace_id_created_at (workspace_id, created_at),
  KEY ix_audit_logs__actor_id_created_at (actor_id, created_at),
  CONSTRAINT ck_audit_logs__event_type_format CHECK (event_type REGEXP '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_audit_logs__target_type_format CHECK (target_type IS NULL OR target_type REGEXP '^[A-Z][A-Z0-9_]*$'),
  CONSTRAINT ck_audit_logs__target_pair CHECK ((target_type IS NULL) = (target_id IS NULL)),
  CONSTRAINT ck_audit_logs__details_object CHECK (details IS NULL OR JSON_TYPE(details) = 'OBJECT')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
