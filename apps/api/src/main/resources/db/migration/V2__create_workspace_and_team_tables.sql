-- V2 · workspace(workspaces, workspace_members) + team(teams, team_members) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE workspaces (
  id                UUID          NOT NULL,
  type              VARCHAR(10)   COLLATE utf8mb4_nopad_bin NOT NULL,
  name              VARCHAR(100)  NOT NULL,
  description       VARCHAR(1000) NULL,
  created_by        UUID          NOT NULL,
  personal_owner_id UUID          AS (IF(type = 'PERSONAL', created_by, NULL)) STORED,
  archived_at       DATETIME(6)   NULL,
  version           BIGINT        NOT NULL DEFAULT 0,
  created_at        DATETIME(6)   NOT NULL,
  updated_at        DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_workspaces__id_type UNIQUE (id, type),
  CONSTRAINT uq_workspaces__personal_owner_id UNIQUE (personal_owner_id),
  KEY ix_workspaces__created_by (created_by),
  CONSTRAINT fk_workspaces__users FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_workspaces__type CHECK (type IN ('PERSONAL', 'TEAM')),
  CONSTRAINT ck_workspaces__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
  CONSTRAINT ck_workspaces__personal_not_archived CHECK (type = 'TEAM' OR archived_at IS NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE workspace_members (
  workspace_id          UUID        NOT NULL,
  user_id               UUID        NOT NULL,
  workspace_type        VARCHAR(10) COLLATE utf8mb4_nopad_bin NOT NULL,
  role                  VARCHAR(10) COLLATE utf8mb4_nopad_bin NOT NULL,
  personal_workspace_id UUID        AS (IF(workspace_type = 'PERSONAL', workspace_id, NULL)) STORED,
  version               BIGINT      NOT NULL DEFAULT 0,
  joined_at             DATETIME(6) NOT NULL,
  updated_at            DATETIME(6) NOT NULL,
  PRIMARY KEY (workspace_id, user_id),
  CONSTRAINT uq_workspace_members__personal_workspace_id UNIQUE (personal_workspace_id),
  KEY ix_workspace_members__workspace_id_workspace_type (workspace_id, workspace_type),
  KEY ix_workspace_members__user_id (user_id),
  CONSTRAINT fk_workspace_members__workspaces FOREIGN KEY (workspace_id, workspace_type) REFERENCES workspaces (id, type) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_workspace_members__users FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_workspace_members__workspace_type CHECK (workspace_type IN ('PERSONAL', 'TEAM')),
  CONSTRAINT ck_workspace_members__role CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
  CONSTRAINT ck_workspace_members__personal_owner_only CHECK (workspace_type = 'TEAM' OR role = 'OWNER')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE teams (
  id           UUID          NOT NULL,
  workspace_id UUID          NOT NULL,
  name         VARCHAR(100)  NOT NULL,
  description  VARCHAR(1000) NULL,
  created_by   UUID          NOT NULL,
  archived_at  DATETIME(6)   NULL,
  version      BIGINT        NOT NULL DEFAULT 0,
  created_at   DATETIME(6)   NOT NULL,
  updated_at   DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_teams__workspace_id_id UNIQUE (workspace_id, id),
  KEY ix_teams__created_by (created_by),
  CONSTRAINT fk_teams__workspaces FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_teams__users FOREIGN KEY (created_by) REFERENCES users (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_teams__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE team_members (
  team_id      UUID        NOT NULL,
  user_id      UUID        NOT NULL,
  workspace_id UUID        NOT NULL,
  joined_at    DATETIME(6) NOT NULL,
  PRIMARY KEY (team_id, user_id),
  KEY ix_team_members__workspace_id_team_id (workspace_id, team_id),
  KEY ix_team_members__workspace_id_user_id (workspace_id, user_id),
  CONSTRAINT fk_team_members__teams FOREIGN KEY (workspace_id, team_id) REFERENCES teams (workspace_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_team_members__workspace_members FOREIGN KEY (workspace_id, user_id) REFERENCES workspace_members (workspace_id, user_id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
