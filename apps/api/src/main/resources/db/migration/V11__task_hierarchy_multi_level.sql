-- V11 · task(tasks, task_activities) — WBS 다단계 트리, 카드 WBS-02 (D-128·D-129·D-130, ADR-014)
-- 정본: docs/database/schema-specification.md §2.16.1 · 관계·불변식: docs/database/erd-v1.md §2.3.1
-- ⚠ 커밋한 마이그레이션은 고치지 않는다(CLAUDE.md §6) — V11 은 컬럼·제약을 지우고 부모 날짜를 덮어써 되돌릴 수 없다.
--   빠진 것은 V12 로. WBS-14(WBS 게이트) 전에는 공유·배포 DB(내부망 서버·bootRun 의 개발 DB taskflow)에 적용하지 않는다(D-128).
-- 순서(명세 §2.16.1): ① wbs_position(+ 범위 CHECK) 추가·채움·NOT NULL ② 부모 날짜 채움 ③ 옛 부모 FK·깊이 CHECK 둘·인덱스 둘·깊이 컬럼 둘 삭제
--   ④ 새 인덱스 둘·새 부모 FK ⑤ ck_task_activities__cause 에 SUBTASK_ROLLUP.
-- 두 채우기는 version·updated_at 을 건드리지 않고 활동·알림 행을 만들지 않는다(D-129). 지금 데이터는 깊이 1(V5 CHECK)이라 집계는 한 단계다.

-- ① 형제 순서(D-130): 형제 = 같은 (project_id, parent_task_id) — 최상위는 parent_task_id NULL 끼리, 보관 포함. 간격 65,536,
--   (created_at, id) 순위 — 지금 Task.subtasks 의 순서라 보이는 순서가 바뀌지 않는다. 기본값 없이 채운 뒤 NOT NULL.
ALTER TABLE tasks
  ADD COLUMN wbs_position BIGINT NULL AFTER position,
  ADD CONSTRAINT ck_tasks__wbs_position_range CHECK (wbs_position BETWEEN -9007199254740991 AND 9007199254740991);

UPDATE tasks t
  JOIN (SELECT id, ROW_NUMBER() OVER (PARTITION BY project_id, parent_task_id ORDER BY created_at, id) AS sibling_rank
          FROM tasks) ranked ON ranked.id = t.id
   SET t.wbs_position = 65536 * ranked.sibling_rank;

ALTER TABLE tasks MODIFY COLUMN wbs_position BIGINT NOT NULL;

-- ② 요약 날짜(D-129): 시작 = MIN(COALESCE(start_date, due_date)), 마감 = MAX(COALESCE(due_date, start_date)) — 날짜 하나인 자식은
--   그날 하루, 날짜 없는 자식은 무시, 날짜 있는 자식이 없으면 둘 다 NULL. 그런 자식이 없는 부모는 그대로(JOIN 이 거른다).
--   (a) 보관되지 않은 부모 ← 보관되지 않은 자식.
UPDATE tasks p
  JOIN (SELECT c.project_id, c.parent_task_id,
               MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_at IS NULL
         GROUP BY c.project_id, c.parent_task_id) child_range
    ON child_range.project_id = p.project_id AND child_range.parent_task_id = p.id
   SET p.start_date = child_range.range_start, p.due_date = child_range.range_due
 WHERE p.archived_at IS NULL;

--   (b) 보관된 부모 ← 함께 보관된 자식(archived_via_parent = 1 — 부모를 복원하면 함께 돌아올 자식, 스스로 보관된 자식은 빼고).
UPDATE tasks p
  JOIN (SELECT c.project_id, c.parent_task_id,
               MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_via_parent = 1
         GROUP BY c.project_id, c.parent_task_id) child_range
    ON child_range.project_id = p.project_id AND child_range.parent_task_id = p.id
   SET p.start_date = child_range.range_start, p.due_date = child_range.range_due
 WHERE p.archived_at IS NOT NULL;

-- ③ 깊이 1 을 DB 로 강제하던 장치(D-041 P-01)를 지운다 — 깊이 ≤ 5·순환 없음·한도는 잠금 아래의 앱 불변식이 된다(D-128·D-133).
--   FK 를 먼저(그 FK 가 쓰는 인덱스·참조 키는 FK 가 있는 동안 지울 수 없다), 그다음 컬럼을 보는 CHECK, 인덱스, 컬럼.
ALTER TABLE tasks DROP FOREIGN KEY fk_tasks__tasks__parent;
ALTER TABLE tasks DROP CONSTRAINT ck_tasks__depth, DROP CONSTRAINT ck_tasks__parent_depth;
ALTER TABLE tasks DROP INDEX uq_tasks__project_id_id_depth, DROP INDEX ix_tasks__project_id_parent_task_id_parent_depth;
ALTER TABLE tasks DROP COLUMN depth, DROP COLUMN parent_depth;

-- ④ 새 인덱스 둘(D-130) — 부모 FK 자식 + 자식 순서·형제 맨 뒤 값·자식 수, 그리고 골격 문장
--   (SELECT id, parent_task_id, wbs_position, status_category … WHERE project_id = ? AND archived_at IS NULL). 그다음 부모 FK:
--   같은 프로젝트는 계속 DB 가 강제한다(D-019, 참조 키 uq_tasks__project_id_id). 자기 자신 금지 ck_tasks__not_own_parent 는 그대로.
ALTER TABLE tasks
  ADD KEY ix_tasks__project_id_parent_task_id_wbs_position (project_id, parent_task_id, wbs_position),
  ADD KEY ix_tasks__project_id_archived_at_parent_task_id_wbs_position (project_id, archived_at, parent_task_id, wbs_position);
ALTER TABLE tasks
  ADD CONSTRAINT fk_tasks__tasks__parent FOREIGN KEY (project_id, parent_task_id) REFERENCES tasks (project_id, id) ON DELETE RESTRICT ON UPDATE RESTRICT;

-- ⑤ 활동 원인 7값(D-129) — 요약 날짜 집계 SUBTASK_ROLLUP. 계약 TaskActivityCause·Java enum 과 같다(ContractEnumAlignmentTest).
ALTER TABLE task_activities
  DROP CONSTRAINT ck_task_activities__cause,
  ADD CONSTRAINT ck_task_activities__cause CHECK (cause IN ('USER', 'MEMBER_REMOVED', 'ROLE_CHANGED', 'STATUS_ARCHIVED', 'PARENT_ARCHIVED', 'PARENT_RESTORED', 'SUBTASK_ROLLUP'));
