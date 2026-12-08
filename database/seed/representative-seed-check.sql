-- =============================================================================
-- TaskFlow — 대표 규모 시드 확인 (representative-seed.sql 뒤에, 같은 DB 에서)
--
-- 표마다 행 수와 CHECKSUM TABLE 을 낸다. 같은 @seed_today 로 두 DB 에 적재하면 두 결과가 같아야 한다(결정성 — NFR-121
-- "시드 스크립트로 재현 가능"). flyway_schema_history 는 적용 시각이 들어 있어 빼고, 나머지 36개 표를 모두 본다(시드가 넣지
-- 않는 표는 0행·검사합 0). 앱을 띄워 쓰기 시작하면(로그인 세션·마감 작업의 알림 등) 값이 바뀐다 — 적재 직후에 잰다.
--
-- 끝의 계층 검사(V11 — D-128·D-129·D-130, 카드 WBS-13): 모양(hierarchy_stat), 규칙마다 위반 수(hierarchy_check — 모두 0),
-- 요약 날짜 집계 일치(rollup_violation_task_id — 0행). perfTest(RepresentativeScalePerformanceTest)가 적재 직후 이 세 문장을 같은 파일에서
-- 읽어 돌리고 0 을 단언한다(규칙 줄 수와 모양 — 3단계 6·5단계 2 프로젝트, 깊이 4 뿌리 ≥ 1 — 도 단언). 사슬은 조상 다섯 단계까지
-- 잇는다 — 다섯째 조상이 있으면 6단계 이상(순환도 여기서 걸린다).
-- =============================================================================

SELECT 'users' AS table_name, COUNT(*) AS row_count FROM users
UNION ALL SELECT 'password_reset_tokens', COUNT(*) FROM password_reset_tokens
UNION ALL SELECT 'SPRING_SESSION', COUNT(*) FROM SPRING_SESSION
UNION ALL SELECT 'SPRING_SESSION_ATTRIBUTES', COUNT(*) FROM SPRING_SESSION_ATTRIBUTES
UNION ALL SELECT 'audit_logs', COUNT(*) FROM audit_logs
UNION ALL SELECT 'workspaces', COUNT(*) FROM workspaces
UNION ALL SELECT 'workspace_members', COUNT(*) FROM workspace_members
UNION ALL SELECT 'teams', COUNT(*) FROM teams
UNION ALL SELECT 'team_members', COUNT(*) FROM team_members
UNION ALL SELECT 'projects', COUNT(*) FROM projects
UNION ALL SELECT 'project_members', COUNT(*) FROM project_members
UNION ALL SELECT 'project_settings', COUNT(*) FROM project_settings
UNION ALL SELECT 'project_views', COUNT(*) FROM project_views
UNION ALL SELECT 'workflow_statuses', COUNT(*) FROM workflow_statuses
UNION ALL SELECT 'workflow_transitions', COUNT(*) FROM workflow_transitions
UNION ALL SELECT 'tasks', COUNT(*) FROM tasks
UNION ALL SELECT 'task_participants', COUNT(*) FROM task_participants
UNION ALL SELECT 'task_dependencies', COUNT(*) FROM task_dependencies
UNION ALL SELECT 'task_activities', COUNT(*) FROM task_activities
UNION ALL SELECT 'custom_field_definitions', COUNT(*) FROM custom_field_definitions
UNION ALL SELECT 'custom_field_options', COUNT(*) FROM custom_field_options
UNION ALL SELECT 'task_field_text_values', COUNT(*) FROM task_field_text_values
UNION ALL SELECT 'task_field_number_values', COUNT(*) FROM task_field_number_values
UNION ALL SELECT 'task_field_date_values', COUNT(*) FROM task_field_date_values
UNION ALL SELECT 'task_field_datetime_values', COUNT(*) FROM task_field_datetime_values
UNION ALL SELECT 'task_field_boolean_values', COUNT(*) FROM task_field_boolean_values
UNION ALL SELECT 'task_field_option_values', COUNT(*) FROM task_field_option_values
UNION ALL SELECT 'task_field_multi_option_values', COUNT(*) FROM task_field_multi_option_values
UNION ALL SELECT 'task_field_user_values', COUNT(*) FROM task_field_user_values
UNION ALL SELECT 'milestones', COUNT(*) FROM milestones
UNION ALL SELECT 'milestone_tasks', COUNT(*) FROM milestone_tasks
UNION ALL SELECT 'task_comments', COUNT(*) FROM task_comments
UNION ALL SELECT 'attachments', COUNT(*) FROM attachments
UNION ALL SELECT 'notifications', COUNT(*) FROM notifications
UNION ALL SELECT 'wiki_pages', COUNT(*) FROM wiki_pages
UNION ALL SELECT 'wiki_files', COUNT(*) FROM wiki_files;

CHECKSUM TABLE users, password_reset_tokens, SPRING_SESSION, SPRING_SESSION_ATTRIBUTES, audit_logs, workspaces,
               workspace_members, teams, team_members, projects, project_members, project_settings, project_views,
               workflow_statuses, workflow_transitions, tasks, task_participants, task_dependencies, task_activities,
               custom_field_definitions, custom_field_options, task_field_text_values, task_field_number_values,
               task_field_date_values, task_field_datetime_values, task_field_boolean_values, task_field_option_values,
               task_field_multi_option_values, task_field_user_values, milestones, milestone_tasks, task_comments,
               attachments, notifications, wiki_pages, wiki_files;

-- ── 계층 (V11 — D-128·D-129·D-130) ─────────────────────────────────────────────────────────────────────────
-- ① 모양 — 깊이별 Task, 프로젝트의 단계 수, 5단계 트리, 하위·요약 Task 수, 한도에 가장 가까운 값.
WITH chain AS (
  SELECT t.id, t.project_id, t.parent_task_id, t.archived_at, a1.id AS a1, a2.id AS a2, a3.id AS a3, a4.id AS a4, a5.id AS a5
    FROM tasks t
    LEFT JOIN tasks a1 ON a1.project_id = t.project_id AND a1.id = t.parent_task_id
    LEFT JOIN tasks a2 ON a2.project_id = a1.project_id AND a2.id = a1.parent_task_id
    LEFT JOIN tasks a3 ON a3.project_id = a2.project_id AND a3.id = a2.parent_task_id
    LEFT JOIN tasks a4 ON a4.project_id = a3.project_id AND a4.id = a3.parent_task_id
    LEFT JOIN tasks a5 ON a5.project_id = a4.project_id AND a5.id = a4.parent_task_id
),
depths AS (
  SELECT id, project_id, parent_task_id, archived_at, a4,
         (a1 IS NOT NULL) + (a2 IS NOT NULL) + (a3 IS NOT NULL) + (a4 IS NOT NULL) + (a5 IS NOT NULL) AS depth
    FROM chain
)
SELECT '깊이별 Task — 깊이: 전체 (보관되지 않은 것)' AS hierarchy_stat,
       (SELECT GROUP_CONCAT(CONCAT(x.depth, ': ', x.n, ' (', x.active, ')') ORDER BY x.depth SEPARATOR ' · ')
          FROM (SELECT depth, COUNT(*) AS n, SUM(archived_at IS NULL) AS active FROM depths GROUP BY depth) x) AS value
UNION ALL
SELECT '프로젝트 — 단계 수(최대 깊이 + 1): 프로젝트 수',
       (SELECT GROUP_CONCAT(CONCAT(x.levels, '단계: ', x.n) ORDER BY x.levels SEPARATOR ' · ')
          FROM (SELECT y.levels, COUNT(*) AS n
                  FROM (SELECT project_id, MAX(depth) + 1 AS levels FROM depths GROUP BY project_id) y
                 GROUP BY y.levels) x)
UNION ALL
SELECT '5단계(깊이 4)에 닿는 트리 — 뿌리 수 (프로젝트 수)',
       (SELECT CONCAT(COUNT(DISTINCT a4), ' (', COUNT(DISTINCT project_id), ')') FROM depths WHERE depth = 4)
UNION ALL
SELECT '하위 Task (부모 있음) · 그중 보관되지 않은 것',
       (SELECT CONCAT(COUNT(*), ' · ', SUM(archived_at IS NULL)) FROM tasks WHERE parent_task_id IS NOT NULL)
UNION ALL
SELECT '요약 Task (보관되지 않은 자식이 있는 보관되지 않은 Task)',
       (SELECT COUNT(DISTINCT p.id) FROM tasks c JOIN tasks p ON p.project_id = c.project_id AND p.id = c.parent_task_id
         WHERE c.archived_at IS NULL AND p.archived_at IS NULL)
UNION ALL
SELECT '부모당 자식 최대 (보관 포함 — 한도 200)',
       (SELECT MAX(n) FROM (SELECT COUNT(*) AS n FROM tasks WHERE parent_task_id IS NOT NULL GROUP BY project_id, parent_task_id) x)
UNION ALL
SELECT 'Task 당 보관되지 않은 자손 최대 (한도 1,999)',
       (SELECT MAX(x.n) FROM (SELECT ELT(s.seq, c.a1, c.a2, c.a3, c.a4) AS anc, COUNT(*) AS n
                                FROM chain c JOIN seq_1_to_4 s ON ELT(s.seq, c.a1, c.a2, c.a3, c.a4) IS NOT NULL
                               WHERE c.archived_at IS NULL
                               GROUP BY anc) x);

-- ② 규칙마다 위반 수 — 모두 0 이어야 한다. [재진술] 표시 줄은 다른 장치가 이미 보장해 0 일 수밖에 없지만 읽는 사람을 위해 남긴다
--    (WBS-13 리뷰 R4): 같은 프로젝트 부모 = 복합 FK fk_tasks__tasks__parent (project_id, parent_task_id) → tasks (project_id, id),
--    순환 = 깊이 줄 — 순환에 든 Task 는 사슬이 끝나지 않아 다섯째 조상(a5)이 있다.
--    조상–자손 의존성 줄(D-131)은 3단계 이상 프로젝트(깊이 2 인 Task 가 있는 프로젝트)만 센다 — 2단계 프로젝트의 부모 → 하위 간선은
--    V11 전에 만든 간선이라 남는다(TaskDependencyService·시드 §10 과 같은 결정). 방향은 상관없다(선행이 조상이든 자손이든).
WITH chain AS (
  SELECT t.id, t.project_id, t.parent_task_id, t.archived_at, a1.id AS a1, a2.id AS a2, a3.id AS a3, a4.id AS a4, a5.id AS a5
    FROM tasks t
    LEFT JOIN tasks a1 ON a1.project_id = t.project_id AND a1.id = t.parent_task_id
    LEFT JOIN tasks a2 ON a2.project_id = a1.project_id AND a2.id = a1.parent_task_id
    LEFT JOIN tasks a3 ON a3.project_id = a2.project_id AND a3.id = a2.parent_task_id
    LEFT JOIN tasks a4 ON a4.project_id = a3.project_id AND a4.id = a3.parent_task_id
    LEFT JOIN tasks a5 ON a5.project_id = a4.project_id AND a5.id = a4.parent_task_id
)
SELECT '깊이 0..4 — 5단계 이하 (D-128)' AS hierarchy_check, COUNT(*) AS violations FROM chain WHERE a5 IS NOT NULL
UNION ALL
SELECT '[재진술 — 깊이 줄에 포함] 순환 없음 — 조상 사슬에 자기 자신 없음', COUNT(*) FROM chain WHERE id IN (a1, a2, a3, a4, a5)
UNION ALL
SELECT '[재진술 — 복합 FK 가 보장] 부모는 같은 프로젝트의 Task (D-019)', COUNT(*) FROM chain
 WHERE parent_task_id IS NOT NULL AND a1 IS NULL
UNION ALL
SELECT '보관되지 않은 Task 의 부모는 보관되지 않음 (D-018·D-128)',
       (SELECT COUNT(*) FROM tasks t JOIN tasks p ON p.project_id = t.project_id AND p.id = t.parent_task_id
         WHERE t.archived_at IS NULL AND p.archived_at IS NOT NULL)
UNION ALL
SELECT '부모당 자식 ≤ 200 — 보관 포함 (D-049·D-128)',
       (SELECT COUNT(*) FROM (SELECT 1 FROM tasks WHERE parent_task_id IS NOT NULL GROUP BY project_id, parent_task_id
                               HAVING COUNT(*) > 200) x)
UNION ALL
SELECT 'Task 당 보관되지 않은 자손 ≤ 1,999 — 하위 트리 ≤ 2,000 (D-128)',
       (SELECT COUNT(*) FROM (SELECT ELT(s.seq, c.a1, c.a2, c.a3, c.a4) AS anc
                                FROM chain c JOIN seq_1_to_4 s ON ELT(s.seq, c.a1, c.a2, c.a3, c.a4) IS NOT NULL
                               WHERE c.archived_at IS NULL
                               GROUP BY anc HAVING COUNT(*) > 1999) x)
UNION ALL
SELECT '조상–자손 사이 의존성 간선 없음 — 3단계 이상 프로젝트 (D-131)',
       (SELECT COUNT(*) FROM task_dependencies d
          JOIN chain p ON p.project_id = d.project_id AND p.id = d.predecessor_task_id
          JOIN chain s ON s.project_id = d.project_id AND s.id = d.successor_task_id
         WHERE d.project_id IN (SELECT project_id FROM chain WHERE a2 IS NOT NULL)
           AND (d.predecessor_task_id IN (s.a1, s.a2, s.a3, s.a4, s.a5)
                OR d.successor_task_id IN (p.a1, p.a2, p.a3, p.a4, p.a5)))
UNION ALL
SELECT 'wbs_position = 65,536 × 형제 순위 (created_at, id) (D-130)',
       (SELECT COUNT(*) FROM (SELECT wbs_position,
                                     65536 * ROW_NUMBER() OVER (PARTITION BY project_id, parent_task_id ORDER BY created_at, id)
                                       AS expected
                                FROM tasks) w
         WHERE w.wbs_position <> w.expected)
UNION ALL
SELECT '요약 날짜 = 자식 집계 (D-129 — 아래 ③ 의 행 수)',
       (SELECT COUNT(*) FROM (
SELECT p.id AS rollup_violation_task_id, p.project_id, p.title, p.archived_at IS NOT NULL AS archived, p.start_date, p.due_date,
       r.range_start AS expected_start_date, r.range_due AS expected_due_date
  FROM tasks p
  JOIN (SELECT c.project_id, c.parent_task_id, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_at IS NULL
         GROUP BY c.project_id, c.parent_task_id) r ON r.project_id = p.project_id AND r.parent_task_id = p.id
 WHERE p.archived_at IS NULL AND NOT (p.start_date <=> r.range_start AND p.due_date <=> r.range_due)
UNION ALL
SELECT p.id, p.project_id, p.title, p.archived_at IS NOT NULL, p.start_date, p.due_date, r.range_start, r.range_due
  FROM tasks p
  JOIN (SELECT c.project_id, c.parent_task_id, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_via_parent = 1
         GROUP BY c.project_id, c.parent_task_id) r ON r.project_id = p.project_id AND r.parent_task_id = p.id
 WHERE p.archived_at IS NOT NULL AND NOT (p.start_date <=> r.range_start AND p.due_date <=> r.range_due)) v);

-- ③ 요약 날짜 집계 일치(D-129 — V11 ② 와 같은 식) — 어긋난 요약을 낸다. 0행이어야 한다. (a) 보관되지 않은 부모 ← 보관되지 않은 자식,
--    (b) 보관된 부모 ← 함께 보관된 자식(archived_via_parent = 1). 시작 = MIN(COALESCE(start_date, due_date)), 마감 =
--    MAX(COALESCE(due_date, start_date)) — 날짜 있는 자식이 없으면 둘 다 NULL(NULL 끼리 같다고 본다 — <=>).
SELECT p.id AS rollup_violation_task_id, p.project_id, p.title, p.archived_at IS NOT NULL AS archived, p.start_date, p.due_date,
       r.range_start AS expected_start_date, r.range_due AS expected_due_date
  FROM tasks p
  JOIN (SELECT c.project_id, c.parent_task_id, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_at IS NULL
         GROUP BY c.project_id, c.parent_task_id) r ON r.project_id = p.project_id AND r.parent_task_id = p.id
 WHERE p.archived_at IS NULL AND NOT (p.start_date <=> r.range_start AND p.due_date <=> r.range_due)
UNION ALL
SELECT p.id, p.project_id, p.title, p.archived_at IS NOT NULL, p.start_date, p.due_date, r.range_start, r.range_due
  FROM tasks p
  JOIN (SELECT c.project_id, c.parent_task_id, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_via_parent = 1
         GROUP BY c.project_id, c.parent_task_id) r ON r.project_id = p.project_id AND r.parent_task_id = p.id
 WHERE p.archived_at IS NOT NULL AND NOT (p.start_date <=> r.range_start AND p.due_date <=> r.range_due)
 ORDER BY 2, 1;
