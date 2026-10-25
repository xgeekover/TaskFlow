-- V6 · customfield(custom_field_definitions, custom_field_options, 값 테이블 8종) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE custom_field_definitions (
  id          UUID         NOT NULL,
  project_id  UUID         NOT NULL,
  field_key   VARCHAR(50)  COLLATE utf8mb4_nopad_bin NOT NULL,
  name        VARCHAR(100) NOT NULL,
  field_type  VARCHAR(20)  COLLATE utf8mb4_nopad_bin NOT NULL,
  required    BOOLEAN      NOT NULL DEFAULT 0,
  position    INT          NOT NULL,
  settings    JSON         NOT NULL DEFAULT '{}',
  archived_at DATETIME(6)  NULL,
  version     BIGINT       NOT NULL DEFAULT 0,
  created_at  DATETIME(6)  NOT NULL,
  updated_at  DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_custom_field_definitions__project_id_field_key UNIQUE (project_id, field_key),
  CONSTRAINT uq_custom_field_definitions__project_id_id_field_type UNIQUE (project_id, id, field_type),
  CONSTRAINT fk_custom_field_definitions__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_custom_field_definitions__field_key_format CHECK (field_key REGEXP '^[a-z][a-z0-9_]{1,49}$'),
  CONSTRAINT ck_custom_field_definitions__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
  CONSTRAINT ck_custom_field_definitions__field_type CHECK (field_type IN ('TEXT', 'NUMBER', 'DATE', 'DATETIME', 'BOOLEAN', 'SINGLE_SELECT', 'MULTI_SELECT', 'USER')),
  CONSTRAINT ck_custom_field_definitions__required_bool CHECK (required IN (0, 1)),
  CONSTRAINT ck_custom_field_definitions__position_non_negative CHECK (position >= 0),
  CONSTRAINT ck_custom_field_definitions__settings_object CHECK (JSON_TYPE(settings) = 'OBJECT')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE custom_field_options (
  id          UUID         NOT NULL,
  field_id    UUID         NOT NULL,
  label       VARCHAR(100) NOT NULL,
  color       VARCHAR(7)   COLLATE utf8mb4_nopad_bin NULL,
  position    INT          NOT NULL,
  archived_at DATETIME(6)  NULL,
  version     BIGINT       NOT NULL DEFAULT 0,
  created_at  DATETIME(6)  NOT NULL,
  updated_at  DATETIME(6)  NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_custom_field_options__field_id_id UNIQUE (field_id, id),
  CONSTRAINT fk_custom_field_options__custom_field_definitions FOREIGN KEY (field_id) REFERENCES custom_field_definitions (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_custom_field_options__label_not_blank CHECK (CHAR_LENGTH(TRIM(label)) > 0),
  CONSTRAINT ck_custom_field_options__color_format CHECK (color IS NULL OR color REGEXP '^#[0-9a-fA-F]{6}$'),
  CONSTRAINT ck_custom_field_options__position_non_negative CHECK (position >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_text_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'TEXT',
  text_value TEXT NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_text_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_text_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_text_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_text_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_text_values__field_type CHECK (field_type = 'TEXT'),
  CONSTRAINT ck_task_field_text_values__text_value_length CHECK (CHAR_LENGTH(text_value) BETWEEN 1 AND 5000)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_number_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'NUMBER',
  number_value DECIMAL(38,9) NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_number_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_number_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_number_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_number_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_number_values__field_type CHECK (field_type = 'NUMBER')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_date_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'DATE',
  date_value DATE NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_date_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_date_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_date_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_date_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_date_values__field_type CHECK (field_type = 'DATE')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_datetime_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'DATETIME',
  datetime_value DATETIME(6) NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_datetime_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_datetime_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_datetime_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_datetime_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_datetime_values__field_type CHECK (field_type = 'DATETIME')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_boolean_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'BOOLEAN',
  boolean_value BOOLEAN NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_boolean_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_boolean_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_boolean_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_boolean_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_boolean_values__field_type CHECK (field_type = 'BOOLEAN'),
  CONSTRAINT ck_task_field_boolean_values__boolean_value_bool CHECK (boolean_value IN (0, 1))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_option_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'SINGLE_SELECT',
  option_id UUID NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_option_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_option_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_option_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_option_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_option_values__field_type CHECK (field_type = 'SINGLE_SELECT'),
  KEY ix_task_field_option_values__field_id_option_id (field_id, option_id),
  CONSTRAINT fk_task_field_option_values__custom_field_options FOREIGN KEY (field_id, option_id) REFERENCES custom_field_options (field_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_multi_option_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'MULTI_SELECT',
  option_id UUID NOT NULL,
  PRIMARY KEY (task_id, field_id, option_id),
  KEY ix_task_field_multi_option_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_multi_option_values__project_field_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_multi_option_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_multi_option_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_multi_option_values__field_type CHECK (field_type = 'MULTI_SELECT'),
  KEY ix_task_field_multi_option_values__field_id_option_id (field_id, option_id),
  CONSTRAINT fk_task_field_multi_option_values__custom_field_options FOREIGN KEY (field_id, option_id) REFERENCES custom_field_options (field_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE task_field_user_values (
  task_id    UUID        NOT NULL,
  field_id   UUID        NOT NULL,
  project_id UUID        NOT NULL,
  field_type VARCHAR(20) COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'USER',
  user_id UUID NOT NULL,
  PRIMARY KEY (task_id, field_id),
  KEY ix_task_field_user_values__project_id_task_id (project_id, task_id),
  KEY ix_task_field_user_values__project_id_field_id_field_type (project_id, field_id, field_type),
  CONSTRAINT fk_task_field_user_values__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_task_field_user_values__custom_field_definitions FOREIGN KEY (project_id, field_id, field_type) REFERENCES custom_field_definitions (project_id, id, field_type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_task_field_user_values__field_type CHECK (field_type = 'USER'),
  KEY ix_task_field_user_values__project_id_user_id (project_id, user_id),
  CONSTRAINT fk_task_field_user_values__project_members FOREIGN KEY (project_id, user_id) REFERENCES project_members (project_id, user_id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
