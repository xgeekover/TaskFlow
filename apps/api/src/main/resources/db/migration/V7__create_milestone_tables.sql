-- V7 · milestone(milestones, milestone_tasks) — P1-T02
-- 정본: docs/database/schema-specification.md (D-041 확정 결정 반영) · 관계·불변식: docs/database/erd-v1.md
-- 규칙: InnoDB · utf8mb4/utf8mb4_uca1400_ai_ci 명시, 정확 일치 컬럼은 utf8mb4_nopad_bin(D-035/D-041 P-08),
--       복합 키는 (범위, id) 순서(P-07), FK 는 기본 RESTRICT, 시각 컬럼에 DB 기본값 없음(앱 Clock — D-007).
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — 바꿀 것은 새 버전 파일로.

CREATE TABLE milestones (
  id          UUID          NOT NULL,
  project_id  UUID          NOT NULL,
  name        VARCHAR(100)  NOT NULL,
  description VARCHAR(2000) NULL,
  due_date    DATE          NOT NULL,
  status      VARCHAR(10)   COLLATE utf8mb4_nopad_bin NOT NULL DEFAULT 'OPEN',
  archived_at DATETIME(6)   NULL,
  version     BIGINT        NOT NULL DEFAULT 0,
  created_at  DATETIME(6)   NOT NULL,
  updated_at  DATETIME(6)   NOT NULL,
  PRIMARY KEY (id),
  CONSTRAINT uq_milestones__project_id_id UNIQUE (project_id, id),
  CONSTRAINT fk_milestones__projects FOREIGN KEY (project_id) REFERENCES projects (id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT ck_milestones__name_not_blank CHECK (CHAR_LENGTH(TRIM(name)) > 0),
  CONSTRAINT ck_milestones__status CHECK (status IN ('OPEN', 'COMPLETED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;

CREATE TABLE milestone_tasks (
  task_id      UUID        NOT NULL,
  milestone_id UUID        NOT NULL,
  project_id   UUID        NOT NULL,
  created_at   DATETIME(6) NOT NULL,
  PRIMARY KEY (task_id),
  KEY ix_milestone_tasks__project_id_milestone_id (project_id, milestone_id),
  KEY ix_milestone_tasks__project_id_task_id (project_id, task_id),
  CONSTRAINT fk_milestone_tasks__milestones FOREIGN KEY (project_id, milestone_id) REFERENCES milestones (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT,
  CONSTRAINT fk_milestone_tasks__tasks FOREIGN KEY (project_id, task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;
