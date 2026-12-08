-- =============================================================================
-- TaskFlow — 대표 규모 시드 (NFR-121 · testing-strategy §12 · D-081, P7-T03)
--
-- 무엇: 사용자 100 · TEAM 워크스페이스 10 (+ 가입이 만드는 PERSONAL 100) · TEAM 프로젝트 50 (+ 개인 기본 프로젝트 100)
--       · Task 20,000 · 댓글 약 40,000 · 첨부 메타데이터 약 5,000 · 사용자 정의 필드 프로젝트당 10개 · 값 약 100,000
--       · 알림 약 50,000. 행 수는 실행 끝의 요약과 README 의 표.
-- WBS 계층(V11 — D-128·D-129·D-130, 카드 WBS-13): 프로젝트 대부분은 2단계(최상위 + 하위 Task 10% — V11 전에 만들어 V11 이 넘겨받은
--       모양 그대로), 다단계 WBS 프로젝트 8개 — 3단계 6개(P103·P105·P109·P115·P121·P126)·5단계 2개(P104·P131, 깊이 0..4). 한도 안
--       (부모당 자식 200 — 보관 포함, Task 당 보관되지 않은 자손 1,999), 요약 날짜는 자식에서 아래부터 위로 계산한 값(D-129 — 6c).
-- 어디에: Flyway V1~V11 을 적용한 "비어 있는 별도 DB" 에만. 개발 DB(taskflow)·E2E DB(taskflow_e2e)·데이터가 있는 DB 에는
--       맨 앞의 가드가 오류로 멈춘다(자동 적재 없음 — README).
-- 결정성: 난수를 쓰지 않는다. 모든 값은 행 번호와 CRC32 해시(seed_hash)에서 나오고, 날짜는 기준 날짜 @seed_today 에서만
--       나온다 — 같은 @seed_today 로 두 번 적재하면 행 수와 CHECKSUM TABLE 이 같다(representative-seed-check.sql).
-- 기준 날짜: 세션 변수 @seed_today (예: mariadb --init-command="SET @seed_today='2026-10-25'"). 없으면 서버의 UTC 오늘.
--       "지금" 은 @seed_today 의 UTC 03:00(서울 12:00) — 모든 시각은 그 전이다. 앱이 판정하는 지연·임박은 요청 시각의
--       사용자 시간대 오늘 기준이라, 앱을 다른 날 띄우면 분포가 그만큼 밀린다(perfTest 는 앱 시계를 같은 기준 시각에 둔다).
-- 앱이 만들 수 있는 값만: 각 행은 앱의 생성 경로 하나로 만들어진 모양이다 —
--   가입(사용자 + PERSONAL 워크스페이스 + OWNER + "내 할 일"/"My Tasks" + MANAGER + 기본 상태 4종 + 프로젝트 설정),
--   워크스페이스·프로젝트 생성과 구성원 추가, Task 생성(최종 상태·담당자·참여자·필드 값·부모를 생성 요청 하나로 — DONE 이면
--   completed_at = 생성 시각, 활동 CREATED, 담당자가 생성자와 다르면 TASK_ASSIGNED), 그 뒤의 의존성 추가(DEPENDENCY_ADDED ×2)·
--   마일스톤 연결(UPDATED·MILESTONE)·댓글(·대댓글·수정·삭제)·첨부·보관(ARCHIVED, version 1). 시각 순서도 지킨다(구성원 가입 →
--   생성 → 그 Task 의 후속 사건 → 보관). 감사 로그(audit_logs)는 넣지 않는다 — 요청 출처(traceId·IP·User-Agent)를 지어내야 하고
--   측정 경로가 읽지 않는다. 첨부는 메타데이터만이라 내려받기·미리보기는 파일이 없다(NFR-121 "첨부 메타데이터").
-- 비밀번호: 모든 시드 계정의 비밀번호는 시험 전용 값 seed-test-only-Passw0rd (BCrypt 강도 12, Spring BCryptPasswordEncoder 로
--       만든 해시 하나를 모두가 쓴다). 실제 비밀이 아니다 — 공개된 저장소의 시험 데이터다.
-- 측정 배치(§12): seed-user-001 = 측정 사용자(M) — TEAM W01·W02 의 MEMBER(ADMIN 아님) + 개인, 프로젝트 12개(P101 활성 2,500 ·
--       대표 P103 400 · 그 밖 9개 · 내 할 일)·Task 4,878 에 접근, 나머지 15,122 Task 는 M 에게 보이지 않는 소음(같은 워크스페이스의
--       비구성원 프로젝트 P102·P107·P114 포함). seed-user-002 = 활성 2,000 프로젝트(P102) 측정자(B).
-- 실행: database/seed/README.md. 실패하면 DB 를 지우고(DROP DATABASE) 처음부터 다시 — 이 스크립트는 멱등이 아니다.
-- =============================================================================

SET time_zone = '+00:00';
SET @seed_today = CAST(IFNULL(@seed_today, UTC_DATE()) AS DATE);
SET @seed_now = TIMESTAMP(@seed_today, '03:00:00');
SET @seed_password_hash = '{bcrypt}$2a$12$4kPfYBs.4qIUYM0zaEUiEegoPL04VG.OGH9ySSnvCsWQzj2/oNOwS';

-- ── 0. 가드 — 위반이면 CHECK 오류(4025)로 여기서 멈춘다 ─────────────────────────────────────────────
CREATE TEMPORARY TABLE seed_guard (
  reason   VARCHAR(100) NOT NULL,
  violated TINYINT      NOT NULL,
  CONSTRAINT ck_seed_guard__not_violated CHECK (violated = 0)
);
INSERT INTO seed_guard VALUES ('기준 날짜 @seed_today 가 날짜가 아니다', @seed_today IS NULL);
INSERT INTO seed_guard VALUES ('개발 DB(taskflow)·E2E DB(taskflow_e2e)에는 넣지 않는다', DATABASE() IN ('taskflow', 'taskflow_e2e'));
INSERT INTO seed_guard SELECT 'Flyway V11 까지 적용된 DB 가 아니다(wbs_position — D-130)', COUNT(*) = 0 FROM flyway_schema_history WHERE version = '11' AND success = 1;
INSERT INTO seed_guard SELECT '비어 있는 DB 가 아니다(사용자가 있다)', COUNT(*) > 0 FROM users;

-- ── 1. 도우미 함수 — 끝에서 지운다 ───────────────────────────────────────────────────────────────────
-- UUIDv7 모양: 앞 48비트 = 그 행의 시각(ms), 버전 7, rand_a 12비트 = 표 코드, 변형 10 + 60비트 = 표 안의 순번.
-- 앱의 UUIDv7 처럼 시각순으로 정렬되고(id 는 정렬의 마지막 키), 표 코드·순번으로 유일하다.
DROP FUNCTION IF EXISTS seed_uuid;
CREATE FUNCTION seed_uuid(kind INT, n BIGINT, at DATETIME(6)) RETURNS CHAR(36) DETERMINISTIC NO SQL
RETURN CONCAT(
  SUBSTR(LPAD(LOWER(HEX(FLOOR(UNIX_TIMESTAMP(at) * 1000))), 12, '0'), 1, 8), '-',
  SUBSTR(LPAD(LOWER(HEX(FLOOR(UNIX_TIMESTAMP(at) * 1000))), 12, '0'), 9, 4), '-7',
  LPAD(LOWER(HEX(kind)), 3, '0'), '-8',
  SUBSTR(LPAD(LOWER(HEX(n)), 15, '0'), 1, 3), '-',
  SUBSTR(LPAD(LOWER(HEX(n)), 15, '0'), 4, 12));

-- 분포용 결정적 해시(0 ~ 2^32-1) — 차원마다 다른 소금(salt).
DROP FUNCTION IF EXISTS seed_hash;
CREATE FUNCTION seed_hash(salt VARCHAR(16), n BIGINT) RETURNS BIGINT DETERMINISTIC NO SQL
RETURN CRC32(CONCAT(salt, ':', n));

-- 표 코드(seed_uuid 의 kind): 1 users · 2 workspaces · 3 projects · 4 workflow_statuses · 5 tasks · 6 task_activities ·
-- 7 task_dependencies · 8 custom_field_definitions · 9 custom_field_options · 10 milestones · 11 task_comments ·
-- 12 attachments · 13 notifications.

-- ── 2. 사용자 100 — 가입 시각은 기준보다 400~301일 전(번호순) ─────────────────────────────────────
CREATE TEMPORARY TABLE seed_users (
  user_no    INT         NOT NULL PRIMARY KEY,
  id         CHAR(36)    NOT NULL,
  locale     VARCHAR(5)  NOT NULL,
  created_at DATETIME(6) NOT NULL
);
INSERT INTO seed_users (user_no, id, locale, created_at)
SELECT s.seq, seed_uuid(1, s.seq, s.at), IF(s.seq % 5 = 0, 'en', 'ko'), s.at
  FROM (SELECT seq, @seed_now - INTERVAL (400 - seq) DAY AS at FROM seq_1_to_100) s;

INSERT INTO users (id, email, password_hash, display_name, locale, time_zone, version, created_at, updated_at)
SELECT u.id,
       CONCAT('seed-user-', LPAD(u.user_no, 3, '0'), '@example.com'),
       @seed_password_hash,
       IF(u.locale = 'ko', CONCAT('시드 사용자 ', LPAD(u.user_no, 3, '0')), CONCAT('Seed User ', LPAD(u.user_no, 3, '0'))),
       u.locale,
       CASE u.user_no % 10 WHEN 7 THEN 'Asia/Tokyo' WHEN 8 THEN 'America/Los_Angeles' WHEN 9 THEN 'Europe/Berlin'
                           ELSE 'Asia/Seoul' END,
       0, u.created_at, u.created_at
  FROM seed_users u
 ORDER BY u.user_no;

-- ── 3. 워크스페이스 — PERSONAL 100(가입 연쇄) + TEAM 10 ─────────────────────────────────────────────
-- TEAM Wnn(ws_no 100+nn): OWNER = 사용자 nn+2, ADMIN = 사용자 nn+12, 만든 시각 = OWNER 가입 다음 날.
CREATE TEMPORARY TABLE seed_workspaces (
  ws_no      INT          NOT NULL PRIMARY KEY,
  id         CHAR(36)     NOT NULL,
  type       VARCHAR(10)  NOT NULL,
  name       VARCHAR(100) NOT NULL,
  owner_no   INT          NOT NULL,
  admin_no   INT          NULL,
  created_at DATETIME(6)  NOT NULL
);
INSERT INTO seed_workspaces
SELECT u.user_no, seed_uuid(2, u.user_no, u.created_at), 'PERSONAL',
       IF(u.locale = 'ko', '개인 워크스페이스', 'Personal workspace'), u.user_no, NULL, u.created_at
  FROM seed_users u;
INSERT INTO seed_workspaces
SELECT 100 + w.seq, seed_uuid(2, 100 + w.seq, o.created_at + INTERVAL 1 DAY), 'TEAM',
       CONCAT('시드 팀 W', LPAD(w.seq, 2, '0')), w.seq + 2, w.seq + 12, o.created_at + INTERVAL 1 DAY
  FROM seq_1_to_10 w
  JOIN seed_users o ON o.user_no = w.seq + 2;

INSERT INTO workspaces (id, type, name, description, created_by, archived_at, version, created_at, updated_at)
SELECT w.id, w.type, w.name, NULL, o.id, NULL, 0, w.created_at, w.created_at
  FROM seed_workspaces w
  JOIN seed_users o ON o.user_no = w.owner_no
 ORDER BY w.ws_no;

-- 구성원: PERSONAL 은 주인(OWNER) 하나. TEAM 은 사용자 3~100 이 규칙 A·B 로 워크스페이스 1~2곳(약 20명/곳),
-- M(1)은 W01·W02 의 MEMBER, B(2)는 W01 의 MEMBER. OWNER·ADMIN 은 규칙 A 에 이미 들어 있어 역할만 올린다.
CREATE TEMPORARY TABLE seed_ws_members (
  ws_no   INT         NOT NULL,
  user_no INT         NOT NULL,
  role    VARCHAR(10) NOT NULL,
  PRIMARY KEY (ws_no, user_no)
);
INSERT INTO seed_ws_members SELECT user_no, user_no, 'OWNER' FROM seed_users;
INSERT INTO seed_ws_members SELECT 100 + ((seq - 3) % 10) + 1, seq, 'MEMBER' FROM seq_3_to_100;
INSERT INTO seed_ws_members SELECT 100 + (((seq - 3) * 3 + 1) % 10) + 1, seq, 'MEMBER' FROM seq_3_to_100
    ON DUPLICATE KEY UPDATE role = VALUES(role);
INSERT INTO seed_ws_members VALUES (101, 1, 'MEMBER'), (102, 1, 'MEMBER'), (101, 2, 'MEMBER');
UPDATE seed_ws_members m JOIN seed_workspaces w ON w.ws_no = m.ws_no
   SET m.role = 'OWNER' WHERE w.type = 'TEAM' AND m.user_no = w.owner_no;
UPDATE seed_ws_members m JOIN seed_workspaces w ON w.ws_no = m.ws_no
   SET m.role = 'ADMIN' WHERE w.type = 'TEAM' AND m.user_no = w.admin_no;
INSERT INTO seed_guard
SELECT 'TEAM 워크스페이스마다 OWNER 하나·ADMIN 하나', COUNT(*) <> 20
  FROM seed_ws_members m JOIN seed_workspaces w ON w.ws_no = m.ws_no
 WHERE w.type = 'TEAM' AND m.role IN ('OWNER', 'ADMIN');

INSERT INTO workspace_members (workspace_id, user_id, workspace_type, role, version, joined_at, updated_at)
SELECT w.id, u.id, w.type, m.role, 0, j.joined_at, j.joined_at
  FROM seed_ws_members m
  JOIN seed_workspaces w ON w.ws_no = m.ws_no
  JOIN seed_users u ON u.user_no = m.user_no
  JOIN (SELECT m2.ws_no, m2.user_no,
               IF(m2.role = 'OWNER', w2.created_at,
                  GREATEST(w2.created_at, u2.created_at) + INTERVAL 1 HOUR
                    + INTERVAL (seed_hash('wj', m2.ws_no * 1000 + m2.user_no) % 600) MINUTE) AS joined_at
          FROM seed_ws_members m2
          JOIN seed_workspaces w2 ON w2.ws_no = m2.ws_no
          JOIN seed_users u2 ON u2.user_no = m2.user_no) j ON j.ws_no = m.ws_no AND j.user_no = m.user_no
 ORDER BY m.ws_no, m.user_no;

-- ── 4. 프로젝트 — 개인 기본 100(project_no = 사용자 번호) + TEAM 50(101~150) ──────────────────────────
-- total = 그 프로젝트의 Task 수(보관 포함), archived_n = 그중 보관 수(10%). TEAM 프로젝트는 기준보다 239~190일 전에
-- 만든다(모든 워크스페이스 가입 뒤). 소유자 = 홀수 번호는 워크스페이스 OWNER, 짝수는 ADMIN(생성자 = 명시적 MANAGER).
CREATE TEMPORARY TABLE seed_projects (
  project_no INT          NOT NULL PRIMARY KEY,
  ws_no      INT          NOT NULL,
  name       VARCHAR(100) NOT NULL,
  total      INT          NOT NULL,
  archived_n INT          NOT NULL,
  m_role     VARCHAR(10)  NULL,
  b_role     VARCHAR(10)  NULL,
  personal   TINYINT      NOT NULL DEFAULT 0,
  levels     TINYINT      NOT NULL DEFAULT 2,
  owner_no   INT          NULL,
  status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
  created_at DATETIME(6)  NULL,
  id         CHAR(36)     NULL
);
INSERT INTO seed_projects (project_no, ws_no, name, total, archived_n, personal, owner_no, created_at)
SELECT u.user_no, u.user_no, IF(u.locale = 'ko', '내 할 일', 'My Tasks'), IF(u.user_no = 1, 100, 10),
       IF(u.user_no = 1, 10, 1), 1, u.user_no, u.created_at
  FROM seed_users u;
INSERT INTO seed_projects (project_no, ws_no, name, total, archived_n, m_role, b_role) VALUES
  (101, 101, '시드 P101 · 활성 2,500', 2778, 278, 'MEMBER',  NULL),
  (102, 101, '시드 P102 · 활성 2,000', 2222, 222, NULL,      'MEMBER'),
  (103, 101, '시드 P103 · 대표 400',    400,   0, 'MANAGER', NULL),
  (104, 101, '시드 P104',               300,   0, 'MEMBER',  NULL),
  (105, 101, '시드 P105',               200,   0, 'MEMBER',  NULL),
  (106, 101, '시드 P106',               100,   0, 'MEMBER',  NULL),
  (107, 101, '시드 P107',               300,   0, NULL,      NULL),
  (108, 102, '시드 P108',               350,   0, 'MANAGER', NULL),
  (109, 102, '시드 P109',               250,   0, 'MEMBER',  NULL),
  (110, 102, '시드 P110',               150,   0, 'MEMBER',  NULL),
  (111, 102, '시드 P111',               120,   0, 'MEMBER',  NULL),
  (112, 102, '시드 P112',                80,   0, 'MEMBER',  NULL),
  (113, 102, '시드 P113',                50,   0, 'MEMBER',  NULL),
  (114, 102, '시드 P114',               300,   0, NULL,      NULL),
  (115, 103, '시드 P115', 520, 0, NULL, NULL), (116, 103, '시드 P116', 180, 0, NULL, NULL),
  (117, 103, '시드 P117', 410, 0, NULL, NULL), (118, 103, '시드 P118', 260, 0, NULL, NULL),
  (119, 103, '시드 P119', 330, 0, NULL, NULL), (120, 104, '시드 P120', 250, 0, NULL, NULL),
  (121, 104, '시드 P121', 470, 0, NULL, NULL), (122, 104, '시드 P122', 290, 0, NULL, NULL),
  (123, 104, '시드 P123', 220, 0, NULL, NULL), (124, 104, '시드 P124', 380, 0, NULL, NULL),
  (125, 105, '시드 P125', 240, 0, NULL, NULL), (126, 105, '시드 P126', 450, 0, NULL, NULL),
  (127, 105, '시드 P127', 310, 0, NULL, NULL), (128, 105, '시드 P128', 240, 0, NULL, NULL),
  (129, 105, '시드 P129', 360, 0, NULL, NULL), (130, 106, '시드 P130', 200, 0, NULL, NULL),
  (131, 106, '시드 P131', 500, 0, NULL, NULL), (132, 106, '시드 P132', 270, 0, NULL, NULL),
  (133, 106, '시드 P133', 230, 0, NULL, NULL), (134, 106, '시드 P134', 340, 0, NULL, NULL),
  (135, 107, '시드 P135', 265, 0, NULL, NULL), (136, 107, '시드 P136', 430, 0, NULL, NULL),
  (137, 107, '시드 P137', 300, 0, NULL, NULL), (138, 107, '시드 P138', 250, 0, NULL, NULL),
  (139, 108, '시드 P139', 390, 0, NULL, NULL), (140, 108, '시드 P140', 170, 0, NULL, NULL),
  (141, 108, '시드 P141', 480, 0, NULL, NULL), (142, 108, '시드 P142', 280, 0, NULL, NULL),
  (143, 109, '시드 P143', 210, 0, NULL, NULL), (144, 109, '시드 P144', 350, 0, NULL, NULL),
  (145, 109, '시드 P145', 190, 0, NULL, NULL), (146, 109, '시드 P146', 440, 0, NULL, NULL),
  (147, 110, '시드 P147', 320, 0, NULL, NULL), (148, 110, '시드 P148', 245, 0, NULL, NULL),
  (149, 110, '시드 P149', 365, 0, NULL, NULL), (150, 110, '시드 P150', 175, 0, NULL, NULL);
UPDATE seed_projects SET archived_n = ROUND(total / 10) WHERE project_no > 102;
-- WBS 단계 수(levels — 6a·6b): 기본 2 = 최상위 + 하위 Task(V11 전의 깊이 1 — 측정 프로젝트 P101·P102 와 개인 프로젝트는 그대로).
-- 3단계 = 단계(phase) → 산출물 → 작업, 5단계 = 깊이 0..4(D-128 의 최대). M 이 보는 것(P103 대표 400·P104·P105·P109)과 소음 넷.
UPDATE seed_projects SET levels = 3 WHERE project_no IN (103, 105, 109, 115, 121, 126);
UPDATE seed_projects SET levels = 5 WHERE project_no IN (104, 131);
UPDATE seed_projects p JOIN seed_workspaces w ON w.ws_no = p.ws_no
   SET p.owner_no = IF(p.project_no % 2 = 1, w.owner_no, w.admin_no),
       p.created_at = @seed_now - INTERVAL (340 - p.project_no) DAY,
       p.status = CASE WHEN p.m_role IS NOT NULL OR p.project_no IN (101, 102) THEN 'ACTIVE'
                       WHEN p.project_no % 7 = 0 THEN 'PLANNED'
                       WHEN p.project_no % 7 = 1 THEN 'ON_HOLD'
                       WHEN p.project_no % 7 = 2 THEN 'COMPLETED'
                       ELSE 'ACTIVE' END
 WHERE p.personal = 0;
UPDATE seed_projects SET id = seed_uuid(3, project_no, created_at);
INSERT INTO seed_guard SELECT 'Task 합계 20,000', SUM(total) <> 20000 FROM seed_projects;

INSERT INTO projects (id, workspace_id, team_id, name, description, status, start_date, due_date, owner_id, archived_at,
                      version, created_at, updated_at)
SELECT p.id, w.id, NULL, p.name, NULL, p.status,
       IF(p.personal = 0 AND p.project_no % 2 = 0, DATE(p.created_at), NULL),
       IF(p.personal = 0 AND p.project_no % 2 = 0, DATE(p.created_at) + INTERVAL 300 DAY, NULL),
       o.id, NULL, 0, p.created_at, p.created_at
  FROM seed_projects p
  JOIN seed_workspaces w ON w.ws_no = p.ws_no
  JOIN seed_users o ON o.user_no = p.owner_no
 ORDER BY p.project_no;

INSERT INTO project_settings (project_id, enforce_transitions, version, created_at, updated_at)
SELECT id, 0, 0, created_at, created_at FROM seed_projects ORDER BY project_no;

-- 기본 상태 4종(프로젝트 생성 연쇄 — DefaultStatuses 순서·이름, 색 없음, 기본 = 할 일).
CREATE TEMPORARY TABLE seed_statuses (
  project_no INT         NOT NULL,
  c          INT         NOT NULL,
  category   VARCHAR(20) NOT NULL,
  id         CHAR(36)    NOT NULL,
  PRIMARY KEY (project_no, c),
  UNIQUE KEY (project_no, category)
);
INSERT INTO seed_statuses
SELECT p.project_no, s.seq, ELT(s.seq, 'NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED'),
       seed_uuid(4, (p.project_no - 1) * 4 + s.seq, p.created_at)
  FROM seed_projects p JOIN seq_1_to_4 s;
INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, color, is_default, archived_at, version,
                               created_at, updated_at)
SELECT s.id, p.id, s.category, ELT(s.c, '할 일', '진행 중', '완료', '취소'), ELT(s.c, 'To Do', 'In Progress', 'Done', 'Cancelled'),
       s.c - 1, NULL, s.c = 1, NULL, 0, p.created_at, p.created_at
  FROM seed_statuses s
  JOIN seed_projects p ON p.project_no = s.project_no
 ORDER BY s.project_no, s.c;

-- ── 5. 프로젝트 구성원 — 생성자(MANAGER) + 워크스페이스 구성원의 약 절반(MANAGER 10% · MEMBER 70% · VIEWER 20%) ─────
-- M 은 m_role 이 있는 TEAM 프로젝트 11개에, B 는 P102 에만 명시적으로 들어간다(해시 규칙에서 둘을 뺀다).
CREATE TEMPORARY TABLE seed_project_members (
  project_no INT         NOT NULL,
  user_no    INT         NOT NULL,
  role       VARCHAR(10) NOT NULL,
  joined_at  DATETIME(6) NOT NULL,
  PRIMARY KEY (project_no, user_no)
);
INSERT INTO seed_project_members SELECT project_no, owner_no, 'MANAGER', created_at FROM seed_projects;
INSERT INTO seed_project_members
SELECT project_no, 1, m_role, created_at + INTERVAL 30 MINUTE FROM seed_projects WHERE personal = 0 AND m_role IS NOT NULL;
INSERT INTO seed_project_members
SELECT project_no, 2, b_role, created_at + INTERVAL 30 MINUTE FROM seed_projects WHERE personal = 0 AND b_role IS NOT NULL;
INSERT INTO seed_project_members
SELECT p.project_no, m.user_no,
       CASE WHEN seed_hash('pr', p.project_no * 1000 + m.user_no) % 100 < 10 THEN 'MANAGER'
            WHEN seed_hash('pr', p.project_no * 1000 + m.user_no) % 100 < 80 THEN 'MEMBER'
            ELSE 'VIEWER' END,
       p.created_at + INTERVAL 1 HOUR + INTERVAL (seed_hash('pj', p.project_no * 1000 + m.user_no) % 600) MINUTE
  FROM seed_projects p
  JOIN seed_ws_members m ON m.ws_no = p.ws_no
 WHERE p.personal = 0 AND m.user_no NOT IN (1, 2) AND m.user_no <> p.owner_no
   AND seed_hash('pm', p.project_no * 1000 + m.user_no) % 100 < 50;

INSERT INTO project_members (project_id, user_id, workspace_id, role, version, joined_at, updated_at)
SELECT p.id, u.id, w.id, m.role, 0, m.joined_at, m.joined_at
  FROM seed_project_members m
  JOIN seed_projects p ON p.project_no = m.project_no
  JOIN seed_workspaces w ON w.ws_no = p.ws_no
  JOIN seed_users u ON u.user_no = m.user_no
 ORDER BY m.project_no, m.user_no;

-- 담당·생성이 가능한 구성원(MANAGER·MEMBER — M 은 따로 20% 를 받으므로 뺀다)과 전체 구성원의 번호표.
CREATE TEMPORARY TABLE seed_assignable (project_no INT NOT NULL, idx INT NOT NULL, user_no INT NOT NULL, PRIMARY KEY (project_no, idx));
INSERT INTO seed_assignable
SELECT project_no, ROW_NUMBER() OVER (PARTITION BY project_no ORDER BY user_no) - 1, user_no
  FROM seed_project_members WHERE role IN ('MANAGER', 'MEMBER') AND user_no <> 1;
CREATE TEMPORARY TABLE seed_members (project_no INT NOT NULL, idx INT NOT NULL, user_no INT NOT NULL, PRIMARY KEY (project_no, idx));
INSERT INTO seed_members
SELECT project_no, ROW_NUMBER() OVER (PARTITION BY project_no ORDER BY user_no) - 1, user_no FROM seed_project_members;
CREATE TEMPORARY TABLE seed_project_counts (
  project_no   INT     NOT NULL PRIMARY KEY,
  assignable_n INT     NOT NULL,
  member_n     INT     NOT NULL,
  m_assignable TINYINT NOT NULL
);
INSERT INTO seed_project_counts
SELECT p.project_no,
       (SELECT COUNT(*) FROM seed_assignable a WHERE a.project_no = p.project_no),
       (SELECT COUNT(*) FROM seed_members m WHERE m.project_no = p.project_no),
       IFNULL(p.m_role IN ('MANAGER', 'MEMBER'), 0)
  FROM seed_projects p;
INSERT INTO seed_guard SELECT 'TEAM 프로젝트마다 담당 가능 구성원이 있다', COUNT(*) > 0
  FROM seed_project_counts c JOIN seed_projects p ON p.project_no = c.project_no WHERE p.personal = 0 AND c.assignable_n = 0;

-- ── 6. Task 20,000 ──────────────────────────────────────────────────────────────────────────────────────
-- 번호 범위: 프로젝트 번호순으로 이어 붙인다(개인 1~100 다음 TEAM 101~150).
CREATE TEMPORARY TABLE seed_ranges (project_no INT NOT NULL PRIMARY KEY, first_no INT NOT NULL, last_no INT NOT NULL);
INSERT INTO seed_ranges
SELECT project_no, SUM(total) OVER (ORDER BY project_no) - total + 1, SUM(total) OVER (ORDER BY project_no) FROM seed_projects;

-- 6a. 바탕: 보관(프로젝트마다 정확히 archived_n 개를 고르게 — 정수 비례), 카테고리(보관되지 않은 것은 진행 전 30 · 진행 중 20 ·
--     완료 35 · 취소 5 의 90 등분 = §12 의 50/35/5 + 보관 10, 보관된 것은 20/15/55/10), 단계 lvl(뜻한 깊이 — 아래), 생성 시각
--     (프로젝트 생성 다음 날 ~ 기준 3시간 전을 k 순으로 고르게).
--     lvl: 2단계 프로젝트는 하위 Task 표지 10%(k > 1 — V11 전과 같은 해시라 부모·wbs_position 이 그대로다). 다단계 프로젝트는 앞
--     levels 개가 깊이 0, 1, … 사슬(k = 1..5 는 보관되지 않는다 — 보관은 k = 10 부터)이라 뒤의 어느 단계든 부모 후보가 있고, 나머지는
--     해시로 3단계 6/24/70 %, 5단계 3/7/15/30/45 %(자식 수 평균 약 4·3 / 2.3·2.1·2·1.5).
CREATE TEMPORARY TABLE seed_task_base (
  task_no    INT         NOT NULL PRIMARY KEY,
  project_no INT         NOT NULL,
  k          INT         NOT NULL,
  personal   TINYINT     NOT NULL,
  archived   TINYINT     NOT NULL,
  category   VARCHAR(20) NOT NULL,
  lvl        TINYINT     NOT NULL,
  created_at DATETIME(6) NOT NULL,
  UNIQUE KEY (project_no, k)
);
INSERT INTO seed_task_base
SELECT b.task_no, b.project_no, b.k, b.personal, b.archived,
       IF(b.archived = 0,
          ELT(1 + (seed_hash('cat', b.task_no) % 90 >= 30) + (seed_hash('cat', b.task_no) % 90 >= 50)
                + (seed_hash('cat', b.task_no) % 90 >= 85), 'NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED'),
          ELT(1 + (seed_hash('acat', b.task_no) % 100 >= 20) + (seed_hash('acat', b.task_no) % 100 >= 35)
                + (seed_hash('acat', b.task_no) % 100 >= 90), 'NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED')),
       CASE WHEN b.levels = 2 THEN b.k > 1 AND seed_hash('sub', b.task_no) % 100 < 10
            WHEN b.k <= b.levels THEN b.k - 1
            WHEN b.levels = 3 THEN (seed_hash('lvl', b.task_no) % 100 >= 6) + (seed_hash('lvl', b.task_no) % 100 >= 30)
            ELSE (seed_hash('lvl', b.task_no) % 100 >= 3) + (seed_hash('lvl', b.task_no) % 100 >= 10)
                   + (seed_hash('lvl', b.task_no) % 100 >= 25) + (seed_hash('lvl', b.task_no) % 100 >= 55) END,
       b.t0 + INTERVAL FLOOR((b.k - 1) * b.span / b.total) SECOND
  FROM (SELECT s.seq AS task_no, r.project_no, s.seq - r.first_no + 1 AS k, p.personal, p.total, p.levels,
               FLOOR((s.seq - r.first_no + 1) * p.archived_n / p.total) > FLOOR((s.seq - r.first_no) * p.archived_n / p.total)
                 AS archived,
               p.created_at + INTERVAL 1 DAY AS t0,
               TIMESTAMPDIFF(SECOND, p.created_at + INTERVAL 1 DAY, @seed_now - INTERVAL 3 HOUR) AS span
          FROM seq_1_to_20000 s
          JOIN seed_ranges r ON s.seq BETWEEN r.first_no AND r.last_no
          JOIN seed_projects p ON p.project_no = r.project_no) b;

-- 6b. 완성: 부모(lvl ≥ 1 이면 앞쪽의 가장 가까운 "보관되지 않은 lvl − 1" Task — 2단계 프로젝트에서는 V11 전 그대로 "보관되지 않은
--     최상위", 없으면 최상위로. 부모는 늘 먼저 만든 보관되지 않은 Task 라 보관된 Task 는 잎이다), 열 안 위치(같은 상태 안 생성 순서
--     × 65,536), 담당자(TEAM: 15% 미배정 · M 이 담당 가능한 프로젝트면 20% M · 나머지는 구성원에 고루 / 개인: 60% 주인),
--     생성자(담당자가 있으면 20% 본인 생성, 아니면 구성원), 우선순위(30/20/25/15/10), 마감(끝나지 않은 것: 지연 10% — 70% 는
--     1~8일, 30% 는 9~59일 지남 · 임박 5% — 오늘~+3일 · 마감 없음 10% · 나머지 +4~+30일 / 끝난 것: 15% 없음, 나머지 −60~+9일),
--     시작(마감이 있으면 75% 가 마감 0~20일 전, 없으면 30% 가 오늘 ±30일), 제목·설명, 보관 시각(생성 1~30일 뒤 — 기준 1시간 전까지).
CREATE TEMPORARY TABLE seed_tasks (
  task_no     INT          NOT NULL PRIMARY KEY,
  project_no  INT          NOT NULL,
  k           INT          NOT NULL,
  personal    TINYINT      NOT NULL,
  archived    TINYINT      NOT NULL,
  category    VARCHAR(20)  NOT NULL,
  parent_k    INT          NULL,
  position    BIGINT       NOT NULL,
  assignee_no INT          NULL,
  creator_no  INT          NOT NULL,
  priority    VARCHAR(10)  NOT NULL,
  start_date  DATE         NULL,
  due_date    DATE         NULL,
  title       VARCHAR(200) NOT NULL,
  description TEXT         NULL,
  created_at  DATETIME(6)  NOT NULL,
  archived_at DATETIME(6)  NULL,
  end_at      DATETIME(6)  NOT NULL,
  id          CHAR(36)     NOT NULL,
  lvl         TINYINT      NOT NULL,
  levels      TINYINT      NOT NULL,
  anc2        INT          NULL,
  anc3        INT          NULL,
  anc4        INT          NULL,
  depth       TINYINT      NULL,
  UNIQUE KEY (project_no, k)
);
INSERT INTO seed_tasks
SELECT d.task_no, d.project_no, d.k, d.personal, d.archived, d.category, d.parent_k, d.pos * 65536,
       d.assignee_no, d.creator_no, d.priority,
       CASE WHEN d.due_date IS NOT NULL AND seed_hash('st', d.task_no) % 100 < 75
                 THEN d.due_date - INTERVAL ((seed_hash('st', d.task_no) DIV 100) % 21) DAY
            WHEN d.due_date IS NULL AND seed_hash('st', d.task_no) % 100 < 30
                 THEN @seed_today + INTERVAL ((seed_hash('st', d.task_no) DIV 100) % 60 - 30) DAY
            ELSE NULL END,
       d.due_date, d.title, d.description, d.created_at, d.archived_at,
       COALESCE(d.archived_at, @seed_now) - INTERVAL 1 MINUTE,
       seed_uuid(5, d.task_no, d.created_at), d.lvl, d.levels, NULL, NULL, NULL, NULL
  FROM (SELECT y.*,
               IF(y.personal = 1, y.owner_no,
                  IF(y.assignee_no IS NOT NULL AND seed_hash('crt', y.task_no) % 100 < 20, y.assignee_no, a2.user_no))
                 AS creator_no,
               ELT(1 + (seed_hash('pri', y.task_no) % 100 >= 30) + (seed_hash('pri', y.task_no) % 100 >= 50)
                     + (seed_hash('pri', y.task_no) % 100 >= 75) + (seed_hash('pri', y.task_no) % 100 >= 90),
                   'NONE', 'LOW', 'MEDIUM', 'HIGH', 'URGENT') AS priority,
               CASE WHEN y.category IN ('NOT_STARTED', 'IN_PROGRESS') THEN
                         CASE WHEN seed_hash('due', y.task_no) % 100 < 10
                                   THEN @seed_today - INTERVAL IF(seed_hash('dux', y.task_no) % 100 < 70,
                                                                  1 + (seed_hash('dux', y.task_no) DIV 100) % 8,
                                                                  9 + (seed_hash('dux', y.task_no) DIV 100) % 51) DAY
                              WHEN seed_hash('due', y.task_no) % 100 < 15
                                   THEN @seed_today + INTERVAL ((seed_hash('dux', y.task_no) DIV 100) % 4) DAY
                              WHEN seed_hash('due', y.task_no) % 100 < 25 THEN NULL
                              ELSE @seed_today + INTERVAL (4 + (seed_hash('dux', y.task_no) DIV 100) % 27) DAY END
                    WHEN seed_hash('due', y.task_no) % 100 < 15 THEN NULL
                    ELSE @seed_today + INTERVAL ((seed_hash('dux', y.task_no) DIV 100) % 70 - 60) DAY END AS due_date,
               IF(y.personal = 1,
                  CONCAT(ELT(1 + seed_hash('ttl', y.task_no) % 6, '장보기', '운동 30분', '책 읽기', '공과금 납부', '병원 예약',
                             '여행 계획'), ' · 할 일 ', LPAD(y.k, 3, '0')),
                  CONCAT(ELT(1 + seed_hash('ttl', y.task_no) % 8, '회의 준비', '주간 보고서 작성', '배포 점검', '코드 검토',
                             'API 설계 정리', '디자인 시안 확인', '고객 문의 대응', 'Release notes 정리'),
                         ' · P', y.project_no, '-', LPAD(y.k, 4, '0'))) AS title,
               IF(seed_hash('dsc', y.task_no) % 100 < 30,
                  CONCAT('업무 설명 ', y.task_no, ' — ', REPEAT('세부 내용을 확인하고 정리한다. ', 1 + seed_hash('dsl', y.task_no) % 15)),
                  NULL) AS description,
               IF(y.archived = 1,
                  LEAST(y.created_at + INTERVAL (1 + seed_hash('arc', y.task_no) % 30) DAY, @seed_now - INTERVAL 1 HOUR),
                  NULL) AS archived_at
          FROM (SELECT x.*, p.owner_no, p.levels,
                       CASE WHEN x.personal = 1 THEN IF(seed_hash('asg', x.task_no) % 100 < 60, p.owner_no, NULL)
                            WHEN seed_hash('asg', x.task_no) % 100 < 15 THEN NULL
                            WHEN seed_hash('asg', x.task_no) % 100 < 35 AND c.m_assignable = 1 THEN 1
                            ELSE a1.user_no END AS assignee_no,
                       c.assignable_n
                  FROM (SELECT b.*,
                               CASE b.lvl
                                 WHEN 0 THEN NULL
                                 WHEN 1 THEN MAX(IF(b.lvl = 0 AND b.archived = 0, b.k, NULL))
                                   OVER (PARTITION BY b.project_no ORDER BY b.k ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)
                                 WHEN 2 THEN MAX(IF(b.lvl = 1 AND b.archived = 0, b.k, NULL))
                                   OVER (PARTITION BY b.project_no ORDER BY b.k ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)
                                 WHEN 3 THEN MAX(IF(b.lvl = 2 AND b.archived = 0, b.k, NULL))
                                   OVER (PARTITION BY b.project_no ORDER BY b.k ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)
                                 ELSE MAX(IF(b.lvl = 3 AND b.archived = 0, b.k, NULL))
                                   OVER (PARTITION BY b.project_no ORDER BY b.k ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING)
                               END AS parent_k,
                               ROW_NUMBER() OVER (PARTITION BY b.project_no, b.category ORDER BY b.k) AS pos
                          FROM seed_task_base b) x
                  JOIN seed_projects p ON p.project_no = x.project_no
                  JOIN seed_project_counts c ON c.project_no = x.project_no
                  LEFT JOIN seed_assignable a1
                         ON a1.project_no = x.project_no AND a1.idx = seed_hash('who', x.task_no) % GREATEST(c.assignable_n, 1)) y
          LEFT JOIN seed_assignable a2
                 ON a2.project_no = y.project_no AND a2.idx = seed_hash('crt2', y.task_no) % GREATEST(y.assignable_n, 1)) d;

CREATE TEMPORARY TABLE seed_task_ids (
  project_no INT          NOT NULL,
  k          INT          NOT NULL,
  task_no    INT          NOT NULL,
  archived   TINYINT      NOT NULL,
  title      VARCHAR(200) NOT NULL,
  id         CHAR(36)     NOT NULL,
  parent_k   INT          NULL,
  depth      TINYINT      NULL,
  start_date DATE         NULL,
  due_date   DATE         NULL,
  PRIMARY KEY (project_no, k),
  UNIQUE KEY (task_no)
);
INSERT INTO seed_task_ids SELECT project_no, k, task_no, archived, title, id, parent_k, NULL, start_date, due_date FROM seed_tasks;
INSERT INTO seed_guard SELECT '부모당 하위 Task 200 이하(D-049 — 보관 포함)', COALESCE(MAX(n), 0) > 200
  FROM (SELECT COUNT(*) AS n FROM seed_tasks WHERE parent_k IS NOT NULL GROUP BY project_no, parent_k) c;

-- 6c. 계층(D-128): 조상 사슬 anc2..anc4(2~4 단계 위 — 임시 표는 한 문장에서 한 번만 열 수 있어 복사본 seed_task_ids 로 한 단계씩)과
--     깊이. 가드: 깊이 0..4(넷째 조상의 부모 없음 — 순환도 여기서 걸린다), 다단계 프로젝트의 깊이 = lvl(뜻한 모양 그대로), 5단계 트리가
--     있다, 부모는 보관되지 않은 Task.
UPDATE seed_tasks t JOIN seed_task_ids a ON a.project_no = t.project_no AND a.k = t.parent_k SET t.anc2 = a.parent_k;
UPDATE seed_tasks t JOIN seed_task_ids a ON a.project_no = t.project_no AND a.k = t.anc2 SET t.anc3 = a.parent_k;
UPDATE seed_tasks t JOIN seed_task_ids a ON a.project_no = t.project_no AND a.k = t.anc3 SET t.anc4 = a.parent_k;
UPDATE seed_tasks SET depth = (parent_k IS NOT NULL) + (anc2 IS NOT NULL) + (anc3 IS NOT NULL) + (anc4 IS NOT NULL);
UPDATE seed_task_ids c JOIN seed_tasks t ON t.project_no = c.project_no AND t.k = c.k SET c.depth = t.depth;
INSERT INTO seed_guard SELECT '깊이 0..4 — 5단계 이하·순환 없음(D-128)', COUNT(*) > 0
  FROM seed_tasks t JOIN seed_task_ids a ON a.project_no = t.project_no AND a.k = t.anc4 WHERE a.parent_k IS NOT NULL;
INSERT INTO seed_guard SELECT '다단계 프로젝트의 깊이 = 뜻한 단계(lvl)', COUNT(*) > 0 FROM seed_tasks WHERE levels > 2 AND depth <> lvl;
INSERT INTO seed_guard SELECT '5단계(깊이 4) 트리가 있다', COUNT(*) = 0 FROM seed_tasks WHERE depth = 4;
INSERT INTO seed_guard SELECT '부모는 보관되지 않은 Task(D-018)', COUNT(*) > 0
  FROM seed_tasks t JOIN seed_task_ids a ON a.project_no = t.project_no AND a.k = t.parent_k WHERE a.archived = 1;

-- 6d. 요약 날짜(D-129 — V11 ②(a) 와 같은 식): 보관되지 않은 부모 ← 보관되지 않은 자식의 MIN(COALESCE(start, due))·
--     MAX(COALESCE(due, start)) — 날짜 하나인 자식은 그날 하루, 날짜 없는 자식은 무시, 날짜 있는 자식이 없으면 둘 다 NULL, 보관되지 않은
--     자식이 없는 Task 는 자기 날짜 그대로(보관된 Task 는 잎이라 V11 ②(b) 의 경우는 없다). 가장 깊은 부모(깊이 3)부터 위로 한 단계씩,
--     바꾼 값을 seed_task_ids 에 옮겨 다음 단계가 읽는다 — 자식이 늘 끝난 값이라 한 번 훑으면 고정점이다(tasks 에 넣은 뒤 가드가 다시 본다).
--     앱과 다른 점: V11 의 한 번 덮어쓰기처럼 version·updated_at 은 그대로이고 활동(UPDATED · 원인 SUBTASK_ROLLUP)·알림 행이 없다 — 앱은
--     자식을 만들 때마다 부모를 다시 계산하며 그 둘을 남긴다(측정 경로가 읽지 않는다 — 감사 로그를 넣지 않는 것과 같은 이유).
UPDATE seed_tasks p
  JOIN (SELECT c.project_no, c.parent_k, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM seed_task_ids c
         WHERE c.depth = 4 AND c.archived = 0
         GROUP BY c.project_no, c.parent_k) r ON r.project_no = p.project_no AND r.parent_k = p.k
   SET p.start_date = r.range_start, p.due_date = r.range_due
 WHERE p.archived = 0;
UPDATE seed_task_ids c JOIN seed_tasks p ON p.project_no = c.project_no AND p.k = c.k
   SET c.start_date = p.start_date, c.due_date = p.due_date
 WHERE c.depth = 3;
UPDATE seed_tasks p
  JOIN (SELECT c.project_no, c.parent_k, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM seed_task_ids c
         WHERE c.depth = 3 AND c.archived = 0
         GROUP BY c.project_no, c.parent_k) r ON r.project_no = p.project_no AND r.parent_k = p.k
   SET p.start_date = r.range_start, p.due_date = r.range_due
 WHERE p.archived = 0;
UPDATE seed_task_ids c JOIN seed_tasks p ON p.project_no = c.project_no AND p.k = c.k
   SET c.start_date = p.start_date, c.due_date = p.due_date
 WHERE c.depth = 2;
UPDATE seed_tasks p
  JOIN (SELECT c.project_no, c.parent_k, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM seed_task_ids c
         WHERE c.depth = 2 AND c.archived = 0
         GROUP BY c.project_no, c.parent_k) r ON r.project_no = p.project_no AND r.parent_k = p.k
   SET p.start_date = r.range_start, p.due_date = r.range_due
 WHERE p.archived = 0;
UPDATE seed_task_ids c JOIN seed_tasks p ON p.project_no = c.project_no AND p.k = c.k
   SET c.start_date = p.start_date, c.due_date = p.due_date
 WHERE c.depth = 1;
UPDATE seed_tasks p
  JOIN (SELECT c.project_no, c.parent_k, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM seed_task_ids c
         WHERE c.depth = 1 AND c.archived = 0
         GROUP BY c.project_no, c.parent_k) r ON r.project_no = p.project_no AND r.parent_k = p.k
   SET p.start_date = r.range_start, p.due_date = r.range_due
 WHERE p.archived = 0;
UPDATE seed_task_ids c JOIN seed_tasks p ON p.project_no = c.project_no AND p.k = c.k
   SET c.start_date = p.start_date, c.due_date = p.due_date
 WHERE c.depth = 0;

-- 최상위 먼저, 그다음 하위 Task 를 번호순으로(복합 FK fk_tasks__tasks__parent 가 부모 행을 요구한다 — 부모는 늘 앞 번호라 같은 문장
-- 안에서도 먼저 들어간다).
-- wbs_position(V11, D-130): 형제 묶음(프로젝트의 최상위 / 부모의 하위) 안에서 만든 순서대로 65,536 간격 — 앱이 생성 때 쓰는 "형제 맨 뒤"와 같다.
INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, description,
                   assignee_id, priority, start_date, due_date, position, wbs_position, completed_at, archived_at, archived_by,
                   archived_via_parent, created_by, version, created_at, updated_at)
SELECT t.id, p.id, NULL, st.id, t.category, t.title, t.description, au.id, t.priority, t.start_date, t.due_date,
       t.position, 65536 * ROW_NUMBER() OVER (PARTITION BY t.project_no ORDER BY t.created_at, t.task_no),
       IF(t.category = 'DONE', t.created_at, NULL), t.archived_at, IF(t.archived = 1, cu.id, NULL), 0, cu.id,
       t.archived, t.created_at, COALESCE(t.archived_at, t.created_at)
  FROM seed_tasks t
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_statuses st ON st.project_no = t.project_no AND st.category = t.category
  LEFT JOIN seed_users au ON au.user_no = t.assignee_no
  JOIN seed_users cu ON cu.user_no = t.creator_no
 WHERE t.parent_k IS NULL
 ORDER BY t.task_no;
INSERT INTO tasks (id, project_id, parent_task_id, status_id, status_category, title, description,
                   assignee_id, priority, start_date, due_date, position, wbs_position, completed_at, archived_at, archived_by,
                   archived_via_parent, created_by, version, created_at, updated_at)
SELECT t.id, p.id, pt.id, st.id, t.category, t.title, t.description, au.id, t.priority, t.start_date, t.due_date,
       t.position, 65536 * ROW_NUMBER() OVER (PARTITION BY t.project_no, t.parent_k ORDER BY t.created_at, t.task_no),
       IF(t.category = 'DONE', t.created_at, NULL), t.archived_at, IF(t.archived = 1, cu.id, NULL), 0, cu.id,
       t.archived, t.created_at, COALESCE(t.archived_at, t.created_at)
  FROM seed_tasks t
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_statuses st ON st.project_no = t.project_no AND st.category = t.category
  JOIN seed_task_ids pt ON pt.project_no = t.project_no AND pt.k = t.parent_k
  LEFT JOIN seed_users au ON au.user_no = t.assignee_no
  JOIN seed_users cu ON cu.user_no = t.creator_no
 WHERE t.parent_k IS NOT NULL
 ORDER BY t.task_no;

-- 계층 가드(tasks — representative-seed-check.sql 의 같은 검사): Task 당 보관되지 않은 자손 1,999 이하(뿌리를 포함한 하위 트리
-- ≤ 2,000 — D-128), 요약 날짜 = 보관되지 않은 자식의 집계(6d 가 고정점에 닿았다 — D-129).
INSERT INTO seed_guard
SELECT 'Task 당 보관되지 않은 자손 1,999 이하(D-128)', COALESCE(MAX(d.n), 0) > 1999
  FROM (SELECT ELT(s.seq, c.a1, c.a2, c.a3, c.a4) AS anc, COUNT(*) AS n
          FROM (SELECT a1.id AS a1, a2.id AS a2, a3.id AS a3, a4.id AS a4
                  FROM tasks t
                  JOIN tasks a1 ON a1.project_id = t.project_id AND a1.id = t.parent_task_id
                  LEFT JOIN tasks a2 ON a2.project_id = a1.project_id AND a2.id = a1.parent_task_id
                  LEFT JOIN tasks a3 ON a3.project_id = a2.project_id AND a3.id = a2.parent_task_id
                  LEFT JOIN tasks a4 ON a4.project_id = a3.project_id AND a4.id = a3.parent_task_id
                 WHERE t.archived_at IS NULL) c
          JOIN seq_1_to_4 s ON ELT(s.seq, c.a1, c.a2, c.a3, c.a4) IS NOT NULL
         GROUP BY anc) d;
INSERT INTO seed_guard
SELECT '요약 날짜 = 보관되지 않은 자식의 집계(D-129)', COUNT(*) > 0
  FROM tasks p
  JOIN (SELECT c.project_id, c.parent_task_id, MIN(COALESCE(c.start_date, c.due_date)) AS range_start,
               MAX(COALESCE(c.due_date, c.start_date)) AS range_due
          FROM tasks c
         WHERE c.parent_task_id IS NOT NULL AND c.archived_at IS NULL
         GROUP BY c.project_id, c.parent_task_id) r ON r.project_id = p.project_id AND r.parent_task_id = p.id
 WHERE p.archived_at IS NULL AND NOT (p.start_date <=> r.range_start AND p.due_date <=> r.range_due);

-- 활동 이력: 생성(CREATED — 생성자, 생성 시각)과 보관(ARCHIVED — 보관한 사람 = 생성자, 보관 시각).
INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value,
                             created_at)
SELECT seed_uuid(6, t.task_no, t.created_at), p.id, t.id, cu.id, 'CREATED', NULL, NULL, 'USER', NULL, NULL, t.created_at
  FROM seed_tasks t
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_users cu ON cu.user_no = t.creator_no
 ORDER BY t.task_no;
INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value,
                             created_at)
SELECT seed_uuid(6, 100000 + t.task_no, t.archived_at), p.id, t.id, cu.id, 'ARCHIVED', NULL, NULL, 'USER', NULL, NULL,
       t.archived_at
  FROM seed_tasks t
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_users cu ON cu.user_no = t.creator_no
 WHERE t.archived = 1
 ORDER BY t.task_no;

-- ── 7. 참여자 — TEAM Task 의 30% 에 1명, 10% 에 2명(담당자 아닌 구성원, 생성 요청에 함께) ──────────────────
CREATE TEMPORARY TABLE seed_participants (task_no INT NOT NULL, user_no INT NOT NULL, PRIMARY KEY (task_no, user_no));
INSERT INTO seed_participants
SELECT DISTINCT t.task_no, m.user_no
  FROM seed_tasks t
  JOIN seed_project_counts c ON c.project_no = t.project_no
  JOIN seq_1_to_2 s ON s.seq <= IF(seed_hash('par', t.task_no) % 100 < 30, 1, IF(seed_hash('par', t.task_no) % 100 < 40, 2, 0))
  JOIN seed_members m ON m.project_no = t.project_no AND m.idx = (seed_hash('pm1', t.task_no) + s.seq) % c.member_n
 WHERE t.personal = 0 AND (t.assignee_no IS NULL OR m.user_no <> t.assignee_no);
INSERT INTO task_participants (task_id, user_id, project_id, created_at)
SELECT t.id, u.id, p.id, t.created_at
  FROM seed_participants sp
  JOIN seed_tasks t ON t.task_no = sp.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_users u ON u.user_no = sp.user_no
 ORDER BY sp.task_no, sp.user_no;

-- 댓글 알림의 대상(담당자 ∪ 참여자 — CommentNotificationListener).
CREATE TEMPORARY TABLE seed_audience (task_no INT NOT NULL, user_no INT NOT NULL, PRIMARY KEY (task_no, user_no));
INSERT INTO seed_audience SELECT task_no, assignee_no FROM seed_tasks WHERE assignee_no IS NOT NULL;
INSERT INTO seed_audience SELECT task_no, user_no FROM seed_participants ON DUPLICATE KEY UPDATE user_no = VALUES(user_no);

-- ── 8. 사용자 정의 필드 — TEAM 프로젝트마다 10개(유형 8종 모두), 선택형 옵션 4·6개 ─────────────────────────────
CREATE TEMPORARY TABLE seed_fields (
  field_no   INT         NOT NULL PRIMARY KEY,
  project_no INT         NOT NULL,
  f          INT         NOT NULL,
  field_type VARCHAR(20) NOT NULL,
  id         CHAR(36)    NOT NULL,
  UNIQUE KEY (project_no, f)
);
INSERT INTO seed_fields
SELECT (p.project_no - 101) * 10 + s.seq, p.project_no, s.seq,
       ELT(s.seq, 'TEXT', 'TEXT', 'NUMBER', 'NUMBER', 'DATE', 'DATETIME', 'BOOLEAN', 'SINGLE_SELECT', 'MULTI_SELECT', 'USER'),
       seed_uuid(8, (p.project_no - 101) * 10 + s.seq, p.created_at + INTERVAL 1 HOUR)
  FROM seed_projects p JOIN seq_1_to_10 s
 WHERE p.personal = 0;
INSERT INTO custom_field_definitions (id, project_id, field_key, name, field_type, required, position, settings, archived_at,
                                      version, created_at, updated_at)
SELECT f.id, p.id,
       ELT(f.f, 'notes', 'ticket_ref', 'estimate_hours', 'story_points', 'review_date', 'release_at', 'blocked', 'severity',
           'labels', 'reviewer'),
       ELT(f.f, '메모', '티켓 번호', '예상 시간', '스토리 포인트', '검토일', '배포 시각', '막힘', '심각도', '라벨', '검토자'),
       f.field_type, 0, f.f - 1,
       ELT(f.f, '{"multiline":true}', '{"multiline":false}', '{"decimalPlaces":1}', '{}', '{}', '{}', '{}', '{}', '{}', '{}'),
       NULL, 0, p.created_at + INTERVAL 1 HOUR, p.created_at + INTERVAL 1 HOUR
  FROM seed_fields f
  JOIN seed_projects p ON p.project_no = f.project_no
 ORDER BY f.field_no;

CREATE TEMPORARY TABLE seed_options (field_no INT NOT NULL, o INT NOT NULL, id CHAR(36) NOT NULL, PRIMARY KEY (field_no, o));
INSERT INTO seed_options
SELECT f.field_no, s.seq, seed_uuid(9, f.field_no * 10 + s.seq, p.created_at + INTERVAL 1 HOUR)
  FROM seed_fields f
  JOIN seed_projects p ON p.project_no = f.project_no
  JOIN seq_1_to_6 s ON s.seq <= IF(f.f = 8, 4, 6)
 WHERE f.f IN (8, 9);
INSERT INTO custom_field_options (id, field_id, label, color, position, archived_at, version, created_at, updated_at)
SELECT o.id, f.id,
       IF(f.f = 8, ELT(o.o, '낮음', '보통', '높음', '치명'), ELT(o.o, '백엔드', '프런트', 'DB', '인프라', '디자인', 'QA')),
       IF(f.f = 8, ELT(o.o, '#9ca3af', '#3b82f6', '#f59e0b', '#ef4444'), NULL),
       o.o - 1, NULL, 0, p.created_at + INTERVAL 1 HOUR, p.created_at + INTERVAL 1 HOUR
  FROM seed_options o
  JOIN seed_fields f ON f.field_no = o.field_no
  JOIN seed_projects p ON p.project_no = f.project_no
 ORDER BY o.field_no, o.o;

-- 값(생성 요청의 customFieldValues — 활동 이력 없음): TEAM Task × 필드마다 확률(%) 50·60·60·50·50·40·60·60·40·40,
-- 다중 선택은 1~2개 → 약 100,000행.
CREATE TEMPORARY TABLE seed_values (task_no INT NOT NULL, f INT NOT NULL, PRIMARY KEY (task_no, f));
INSERT INTO seed_values
SELECT t.task_no, s.seq
  FROM seed_tasks t JOIN seq_1_to_10 s
 WHERE t.personal = 0
   AND seed_hash(CONCAT('v', s.seq), t.task_no) % 100 < ELT(s.seq, 50, 60, 60, 50, 50, 40, 60, 60, 40, 40);

INSERT INTO task_field_text_values (task_id, field_id, project_id, field_type, text_value)
SELECT t.id, fd.id, p.id, 'TEXT',
       IF(v.f = 1, CONCAT('검토 메모 — ', t.title, ' 관련 확인 사항을 정리했다.'), CONCAT('TF-', LPAD(t.task_no, 5, '0')))
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
 WHERE v.f IN (1, 2)
 ORDER BY v.task_no, v.f;
INSERT INTO task_field_number_values (task_id, field_id, project_id, field_type, number_value)
SELECT t.id, fd.id, p.id, 'NUMBER',
       IF(v.f = 3, (seed_hash('n3', t.task_no) % 400) / 10, ELT(1 + seed_hash('n4', t.task_no) % 6, 1, 2, 3, 5, 8, 13))
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
 WHERE v.f IN (3, 4)
 ORDER BY v.task_no, v.f;
INSERT INTO task_field_date_values (task_id, field_id, project_id, field_type, date_value)
SELECT t.id, fd.id, p.id, 'DATE', @seed_today + INTERVAL (seed_hash('d5', t.task_no) % 90 - 30) DAY
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
 WHERE v.f = 5
 ORDER BY v.task_no;
INSERT INTO task_field_datetime_values (task_id, field_id, project_id, field_type, datetime_value)
SELECT t.id, fd.id, p.id, 'DATETIME',
       TIMESTAMP(@seed_today + INTERVAL (seed_hash('d6', t.task_no) % 60 - 20) DAY, '09:00:00')
         + INTERVAL (seed_hash('d6m', t.task_no) % 480) MINUTE
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
 WHERE v.f = 6
 ORDER BY v.task_no;
INSERT INTO task_field_boolean_values (task_id, field_id, project_id, field_type, boolean_value)
SELECT t.id, fd.id, p.id, 'BOOLEAN', seed_hash('b7', t.task_no) % 100 < 20
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
 WHERE v.f = 7
 ORDER BY v.task_no;
INSERT INTO task_field_option_values (task_id, field_id, project_id, field_type, option_id)
SELECT t.id, fd.id, p.id, 'SINGLE_SELECT', o.id
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
  JOIN seed_options o ON o.field_no = fd.field_no AND o.o = 1 + seed_hash('o8', t.task_no) % 4
 WHERE v.f = 8
 ORDER BY v.task_no;
INSERT INTO task_field_multi_option_values (task_id, field_id, project_id, field_type, option_id)
SELECT t.id, fd.id, p.id, 'MULTI_SELECT', o.id
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
  JOIN seq_1_to_2 s ON s.seq = 1 OR seed_hash('o9b', t.task_no) % 2 = 0
  JOIN seed_options o ON o.field_no = fd.field_no
                     AND o.o = IF(s.seq = 1, 1 + seed_hash('o9', t.task_no) % 6,
                                  1 + (seed_hash('o9', t.task_no) % 6 + 1 + seed_hash('o9c', t.task_no) % 5) % 6)
 WHERE v.f = 9
 ORDER BY v.task_no, s.seq;
INSERT INTO task_field_user_values (task_id, field_id, project_id, field_type, user_id)
SELECT t.id, fd.id, p.id, 'USER', u.id
  FROM seed_values v
  JOIN seed_tasks t ON t.task_no = v.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_project_counts c ON c.project_no = t.project_no
  JOIN seed_fields fd ON fd.project_no = t.project_no AND fd.f = v.f
  JOIN seed_members m ON m.project_no = t.project_no AND m.idx = seed_hash('u10', t.task_no) % c.member_n
  JOIN seed_users u ON u.user_no = m.user_no
 WHERE v.f = 10
 ORDER BY v.task_no;

-- ── 9. 마일스톤 — TEAM 프로젝트마다 3개(1번은 지난 마감·완료, 2·3번은 열림), TEAM Task 의 30% 를 연결 ─────────────
CREATE TEMPORARY TABLE seed_milestones (
  milestone_no INT          NOT NULL PRIMARY KEY,
  project_no   INT          NOT NULL,
  i            INT          NOT NULL,
  name         VARCHAR(100) NOT NULL,
  created_at   DATETIME(6)  NOT NULL,
  id           CHAR(36)     NOT NULL,
  UNIQUE KEY (project_no, i)
);
INSERT INTO seed_milestones
SELECT (p.project_no - 101) * 3 + s.seq, p.project_no, s.seq, CONCAT('P', p.project_no, ' 릴리스 ', s.seq),
       p.created_at + INTERVAL 2 HOUR, seed_uuid(10, (p.project_no - 101) * 3 + s.seq, p.created_at + INTERVAL 2 HOUR)
  FROM seed_projects p JOIN seq_1_to_3 s
 WHERE p.personal = 0;
INSERT INTO milestones (id, project_id, name, description, due_date, status, archived_at, version, created_at, updated_at)
SELECT m.id, p.id, m.name, NULL, @seed_today + INTERVAL (m.i * 30 - 45) DAY, IF(m.i = 1, 'COMPLETED', 'OPEN'), NULL,
       IF(m.i = 1, 1, 0), m.created_at, IF(m.i = 1, TIMESTAMP(@seed_today - INTERVAL 15 DAY, '09:00:00'), m.created_at)
  FROM seed_milestones m
  JOIN seed_projects p ON p.project_no = m.project_no
 ORDER BY m.milestone_no;

CREATE TEMPORARY TABLE seed_links (task_no INT NOT NULL PRIMARY KEY, milestone_no INT NOT NULL, linked_at DATETIME(6) NOT NULL);
INSERT INTO seed_links
SELECT t.task_no, (t.project_no - 101) * 3 + 1 + seed_hash('ms2', t.task_no) % 3, t.created_at + INTERVAL 1 HOUR
  FROM seed_tasks t
 WHERE t.personal = 0 AND seed_hash('ms', t.task_no) % 100 < 30;
INSERT INTO milestone_tasks (task_id, milestone_id, project_id, created_at)
SELECT t.id, m.id, p.id, l.linked_at
  FROM seed_links l
  JOIN seed_tasks t ON t.task_no = l.task_no
  JOIN seed_milestones m ON m.milestone_no = l.milestone_no
  JOIN seed_projects p ON p.project_no = t.project_no
 ORDER BY l.task_no;
INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value,
                             created_at)
SELECT seed_uuid(6, 400000 + l.task_no, l.linked_at), p.id, t.id, cu.id, 'UPDATED', 'MILESTONE', NULL, 'USER', NULL,
       JSON_COMPACT(JSON_OBJECT('id', m.id, 'name', m.name)), l.linked_at
  FROM seed_links l
  JOIN seed_tasks t ON t.task_no = l.task_no
  JOIN seed_milestones m ON m.milestone_no = l.milestone_no
  JOIN seed_projects p ON p.project_no = t.project_no
  JOIN seed_users cu ON cu.user_no = t.creator_no
 ORDER BY l.task_no;

-- ── 10. 의존성 — 보관되지 않은 TEAM Task 사이, 앞(먼저 만든 것) → 뒤로만(순환 없음): 바로 앞 30% + 2~20칸 앞 8% ─────────────
-- 다단계 프로젝트(V11 뒤에 만든 트리)는 조상 → 자손 간선을 넣지 않는다 — 새 간선이면 422 DEPENDENCY_CYCLE(D-131 의존성 규칙; 뒤에 만든
-- 것은 앞의 것의 조상일 수 없다). 2단계 프로젝트의 부모 → 하위 간선은 V11 전에 만든 간선이라 그대로 남는다(같은 결정 — 지우지 않는다).
CREATE TEMPORARY TABLE seed_deps (pred_task_no INT NOT NULL, succ_task_no INT NOT NULL, PRIMARY KEY (pred_task_no, succ_task_no));
INSERT INTO seed_deps
SELECT pt.task_no, t.task_no
  FROM seed_tasks t
  JOIN seed_task_ids pt ON pt.project_no = t.project_no AND pt.k = t.k - 1
 WHERE t.personal = 0 AND t.archived = 0 AND pt.archived = 0 AND seed_hash('dn', t.task_no) % 100 < 30
   AND (t.levels = 2 OR pt.k NOT IN (COALESCE(t.parent_k, 0), COALESCE(t.anc2, 0), COALESCE(t.anc3, 0), COALESCE(t.anc4, 0)));
INSERT INTO seed_deps
SELECT pt.task_no, t.task_no
  FROM seed_tasks t
  JOIN seed_task_ids pt ON pt.project_no = t.project_no AND pt.k = t.k - 2 - seed_hash('dj', t.task_no) % 19
 WHERE t.personal = 0 AND t.archived = 0 AND pt.archived = 0 AND t.k > 21 AND seed_hash('dr', t.task_no) % 100 < 8
   AND (t.levels = 2 OR pt.k NOT IN (COALESCE(t.parent_k, 0), COALESCE(t.anc2, 0), COALESCE(t.anc3, 0), COALESCE(t.anc4, 0)))
    ON DUPLICATE KEY UPDATE succ_task_no = VALUES(succ_task_no);
CREATE TEMPORARY TABLE seed_dep_rows (
  dep_no       INT         NOT NULL PRIMARY KEY,
  pred_task_no INT         NOT NULL,
  succ_task_no INT         NOT NULL,
  created_at   DATETIME(6) NOT NULL,
  id           CHAR(36)    NULL
);
INSERT INTO seed_dep_rows (dep_no, pred_task_no, succ_task_no, created_at)
SELECT ROW_NUMBER() OVER (ORDER BY t.created_at, d.succ_task_no, d.pred_task_no), d.pred_task_no, d.succ_task_no,
       t.created_at + INTERVAL 30 MINUTE
  FROM seed_deps d
  JOIN seed_tasks t ON t.task_no = d.succ_task_no;
UPDATE seed_dep_rows SET id = seed_uuid(7, dep_no, created_at);
INSERT INTO task_dependencies (id, project_id, predecessor_task_id, successor_task_id, type, created_by, created_at)
SELECT d.id, p.id, pt.id, st.id, 'FINISH_TO_START', cu.id, d.created_at
  FROM seed_dep_rows d
  JOIN seed_tasks st ON st.task_no = d.succ_task_no
  JOIN seed_task_ids pt ON pt.task_no = d.pred_task_no
  JOIN seed_projects p ON p.project_no = st.project_no
  JOIN seed_users cu ON cu.user_no = st.creator_no
 ORDER BY d.dep_no;
INSERT INTO seed_guard SELECT 'Task 당 의존성 100 이하(D-049)', COALESCE(MAX(n), 0) > 100
  FROM (SELECT task_no, COUNT(*) AS n
          FROM (SELECT pred_task_no AS task_no FROM seed_dep_rows UNION ALL SELECT succ_task_no FROM seed_dep_rows) e
         GROUP BY task_no) c;
-- 활동 이력: 두 Task 모두에 DEPENDENCY_ADDED(역할은 상대 Task 의 것 — TaskActivityRecorder.dependency).
INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value,
                             created_at)
SELECT seed_uuid(6, 200000 + 2 * d.dep_no - 1, d.created_at), p.id, st.id, cu.id, 'DEPENDENCY_ADDED', NULL, NULL, 'USER', NULL,
       JSON_COMPACT(JSON_OBJECT('dependencyId', d.id, 'role', 'PREDECESSOR', 'task', JSON_OBJECT('id', pt.id, 'title', pt.title))),
       d.created_at
  FROM seed_dep_rows d
  JOIN seed_tasks st ON st.task_no = d.succ_task_no
  JOIN seed_task_ids pt ON pt.task_no = d.pred_task_no
  JOIN seed_projects p ON p.project_no = st.project_no
  JOIN seed_users cu ON cu.user_no = st.creator_no
 ORDER BY d.dep_no;
INSERT INTO task_activities (id, project_id, task_id, actor_id, type, field, custom_field_id, cause, old_value, new_value,
                             created_at)
SELECT seed_uuid(6, 200000 + 2 * d.dep_no, d.created_at), p.id, pt.id, cu.id, 'DEPENDENCY_ADDED', NULL, NULL, 'USER', NULL,
       JSON_COMPACT(JSON_OBJECT('dependencyId', d.id, 'role', 'SUCCESSOR', 'task', JSON_OBJECT('id', st.id, 'title', st.title))),
       d.created_at
  FROM seed_dep_rows d
  JOIN seed_tasks st ON st.task_no = d.succ_task_no
  JOIN seed_task_ids pt ON pt.task_no = d.pred_task_no
  JOIN seed_projects p ON p.project_no = st.project_no
  JOIN seed_users cu ON cu.user_no = st.creator_no
 ORDER BY d.dep_no;

-- ── 11. 댓글 약 40,000 — Task 마다 0~4개(평균 2), 2번째부터 40% 는 첫 댓글의 대댓글, 2번째부터 3% 삭제·5% 수정 ─────────────
-- 작성자: 개인 Task 는 주인, TEAM 은 담당자가 있으면 35% 담당자, 나머지는 구성원(역할 무관 — VIEWER 도 댓글을 쓴다).
-- 시각: Task 생성 ~ (보관 시각 또는 기준) 1분 전 구간을 댓글 수 + 1 로 나눈 자리. 첫 댓글(유일한 부모)은 지우지 않는다.
CREATE TEMPORARY TABLE seed_comments (
  comment_no INT         NOT NULL PRIMARY KEY,
  task_no    INT         NOT NULL,
  j          INT         NOT NULL,
  author_no  INT         NOT NULL,
  is_reply   TINYINT     NOT NULL,
  created_at DATETIME(6) NOT NULL,
  deleted_at DATETIME(6) NULL,
  edited_at  DATETIME(6) NULL,
  id         CHAR(36)    NULL,
  UNIQUE KEY (task_no, j)
);
INSERT INTO seed_comments (comment_no, task_no, j, author_no, is_reply, created_at, deleted_at, edited_at)
SELECT ROW_NUMBER() OVER (ORDER BY x.task_no, x.j), x.task_no, x.j, x.author_no, x.is_reply, x.created_at,
       IF(x.deleted = 1, x.created_at + INTERVAL FLOOR(TIMESTAMPDIFF(SECOND, x.created_at, x.end_at) / 2) SECOND, NULL),
       IF(x.deleted = 0 AND x.edited = 1,
          x.created_at + INTERVAL FLOOR(TIMESTAMPDIFF(SECOND, x.created_at, x.end_at) / 3) SECOND, NULL)
  FROM (SELECT t.task_no, s.seq AS j, t.end_at,
               t.created_at + INTERVAL FLOOR(s.seq * TIMESTAMPDIFF(SECOND, t.created_at, t.end_at)
                                             / (seed_hash('cc', t.task_no) % 5 + 1)) SECOND AS created_at,
               CASE WHEN t.personal = 1 THEN t.creator_no
                    WHEN t.assignee_no IS NOT NULL AND seed_hash('ca', t.task_no * 10 + s.seq) % 100 < 35 THEN t.assignee_no
                    ELSE m.user_no END AS author_no,
               s.seq >= 2 AND seed_hash('cp', t.task_no * 10 + s.seq) % 100 < 40 AS is_reply,
               s.seq >= 2 AND seed_hash('cd', t.task_no * 10 + s.seq) % 100 < 3 AS deleted,
               seed_hash('ce', t.task_no * 10 + s.seq) % 100 < 5 AS edited
          FROM seed_tasks t
          JOIN seq_1_to_4 s ON s.seq <= seed_hash('cc', t.task_no) % 5
          JOIN seed_project_counts c ON c.project_no = t.project_no
          LEFT JOIN seed_members m ON m.project_no = t.project_no AND m.idx = seed_hash('cm', t.task_no * 10 + s.seq) % c.member_n) x;
UPDATE seed_comments SET id = seed_uuid(11, comment_no, created_at);
CREATE TEMPORARY TABLE seed_comment_ids (task_no INT NOT NULL, j INT NOT NULL, author_no INT NOT NULL, id CHAR(36) NOT NULL,
                                         PRIMARY KEY (task_no, j));
INSERT INTO seed_comment_ids SELECT task_no, j, author_no, id FROM seed_comments;

INSERT INTO task_comments (id, task_id, parent_comment_id, author_id, body, edited_at, deleted_at, deleted_by, version, created_at,
                           updated_at)
SELECT c.id, t.id, IF(c.is_reply = 1, pc.id, NULL), au.id,
       IF(c.deleted_at IS NULL,
          CONCAT(ELT(1 + seed_hash('cb', c.comment_no) % 6, '확인했습니다. 오늘 안에 반영하겠습니다.',
                     '일정이 조금 밀릴 것 같습니다 — 내일 다시 공유드릴게요.', '테스트 환경에서 재현됩니다. 로그를 첨부합니다.',
                     '검토 완료했습니다. 이대로 진행해 주세요.', 'Looks good to me — merging after the review.',
                     '관련 문서 링크를 정리해 두었습니다.'), ' (#', c.j, ')'),
          NULL),
       c.edited_at, c.deleted_at, IF(c.deleted_at IS NULL, NULL, au.id),
       (c.edited_at IS NOT NULL) + (c.deleted_at IS NOT NULL), c.created_at, COALESCE(c.deleted_at, c.edited_at, c.created_at)
  FROM seed_comments c
  JOIN seed_tasks t ON t.task_no = c.task_no
  JOIN seed_users au ON au.user_no = c.author_no
  LEFT JOIN seed_comment_ids pc ON c.is_reply = 1 AND pc.task_no = c.task_no AND pc.j = 1
 ORDER BY c.is_reply, c.comment_no;

-- ── 12. 첨부 메타데이터 약 5,000 — TEAM Task 의 18% 에 Task 첨부 1개(올린 사람 = 담당자 또는 생성자 — MEMBER 이상), TEAM 댓글의 4%
-- 에 댓글 첨부 1개(올린 사람 = 댓글 작성자 — D-044). 저장 키 = StorageKeys.forAttachment(<aa>/<bb>/<id>), 형식은 FileKind 의
-- 허용 목록, SHA-256 은 번호에서. Task 첨부의 2% 는 삭제(올린 사람), 삭제된 댓글의 첨부는 댓글과 함께 삭제(D-078·D-079).
CREATE TEMPORARY TABLE seed_attachments (
  attachment_no INT         NOT NULL PRIMARY KEY,
  task_no       INT         NOT NULL,
  comment_no    INT         NULL,
  uploader_no   INT         NOT NULL,
  created_at    DATETIME(6) NOT NULL,
  deleted_at    DATETIME(6) NULL,
  deleter_no    INT         NULL,
  id            CHAR(36)    NULL
);
INSERT INTO seed_attachments (attachment_no, task_no, comment_no, uploader_no, created_at, deleted_at, deleter_no)
SELECT ROW_NUMBER() OVER (ORDER BY y.src, y.ord), y.task_no, y.comment_no, y.uploader_no, y.created_at, y.deleted_at, y.deleter_no
  FROM (SELECT 1 AS src, t.task_no AS ord, t.task_no, NULL AS comment_no, COALESCE(t.assignee_no, t.creator_no) AS uploader_no,
               t.created_at + INTERVAL FLOOR(TIMESTAMPDIFF(SECOND, t.created_at, t.end_at) / 3) SECOND AS created_at,
               IF(seed_hash('ad', t.task_no) % 100 < 2,
                  t.created_at + INTERVAL FLOOR(TIMESTAMPDIFF(SECOND, t.created_at, t.end_at) / 2) SECOND, NULL) AS deleted_at,
               IF(seed_hash('ad', t.task_no) % 100 < 2, COALESCE(t.assignee_no, t.creator_no), NULL) AS deleter_no
          FROM seed_tasks t
         WHERE t.personal = 0 AND seed_hash('at', t.task_no) % 100 < 18
        UNION ALL
        SELECT 2, c.comment_no, c.task_no, c.comment_no, c.author_no, c.created_at + INTERVAL 1 SECOND, c.deleted_at,
               IF(c.deleted_at IS NULL, NULL, c.author_no)
          FROM seed_comments c
          JOIN seed_tasks t ON t.task_no = c.task_no
         WHERE t.personal = 0 AND seed_hash('ac', c.comment_no) % 100 < 4) y;
UPDATE seed_attachments SET id = seed_uuid(12, attachment_no, created_at);
INSERT INTO attachments (id, task_id, comment_id, uploaded_by, file_name, storage_key, content_type, size_bytes, sha256, deleted_at,
                         deleted_by, created_at)
SELECT a.id, t.id, c.id, uu.id,
       CONCAT(ELT(z.kind, '회의록', '화면 캡처', '현장 사진', '요구사항 정의서', '일정표', '로그', '자료 묶음', '데이터'), '-',
              LPAD(a.attachment_no, 4, '0'), ELT(z.kind, '.pdf', '.png', '.jpg', '.docx', '.xlsx', '.txt', '.zip', '.csv')),
       CONCAT(SUBSTR(a.id, 33, 2), '/', SUBSTR(a.id, 35, 2), '/', a.id),
       ELT(z.kind, 'application/pdf', 'image/png', 'image/jpeg',
           'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
           'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet', 'text/plain', 'application/zip', 'text/csv'),
       1024 + seed_hash('as', a.attachment_no) % 5000000,
       UNHEX(SHA2(CONCAT('taskflow-seed-attachment:', a.attachment_no), 256)),
       a.deleted_at, du.id, a.created_at
  FROM seed_attachments a
  JOIN (SELECT attachment_no,
               1 + (seed_hash('ak', attachment_no) % 20 >= 6) + (seed_hash('ak', attachment_no) % 20 >= 10)
                 + (seed_hash('ak', attachment_no) % 20 >= 12) + (seed_hash('ak', attachment_no) % 20 >= 14)
                 + (seed_hash('ak', attachment_no) % 20 >= 16) + (seed_hash('ak', attachment_no) % 20 >= 18)
                 + (seed_hash('ak', attachment_no) % 20 >= 19) AS kind
          FROM seed_attachments) z ON z.attachment_no = a.attachment_no
  JOIN seed_tasks t ON t.task_no = a.task_no
  LEFT JOIN seed_comments c ON c.comment_no = a.comment_no
  JOIN seed_users uu ON uu.user_no = a.uploader_no
  LEFT JOIN seed_users du ON du.user_no = a.deleter_no
 ORDER BY a.attachment_no;

-- ── 13. 알림 약 50,000 — 위 사건들이 앱에서 만들었을 것 그대로(ADR-012 §3.3) ─────────────────────────────────────
-- TASK_ASSIGNED: 담당자 ≠ 생성자인 Task(키 task_assigned:<task>:<CREATED 활동 id>). COMMENT_REPLIED: 부모 작성자 ≠ 답글 작성자.
-- TASK_COMMENTED: 담당자 ∪ 참여자 − {작성자, 답글을 받은 부모 작성자}. 마감 임박·지연 알림은 넣지 않는다 — 마감 작업
-- (DueReminderService)이 시드 뒤 첫 실행에서 만든다. 읽음 60%(1~72시간 뒤).
CREATE TEMPORARY TABLE seed_notifications (
  src          TINYINT     NOT NULL,
  ref_no       INT         NOT NULL,
  recipient_no INT         NOT NULL,
  type         VARCHAR(30) NOT NULL,
  actor_no     INT         NOT NULL,
  task_no      INT         NOT NULL,
  comment_no   INT         NULL,
  created_at   DATETIME(6) NOT NULL,
  PRIMARY KEY (src, ref_no, recipient_no)
);
INSERT INTO seed_notifications
SELECT 1, t.task_no, t.assignee_no, 'TASK_ASSIGNED', t.creator_no, t.task_no, NULL, t.created_at
  FROM seed_tasks t
 WHERE t.assignee_no IS NOT NULL AND t.assignee_no <> t.creator_no;
INSERT INTO seed_notifications
SELECT 2, c.comment_no, p.author_no, 'COMMENT_REPLIED', c.author_no, c.task_no, c.comment_no, c.created_at
  FROM seed_comments c
  JOIN seed_comment_ids p ON p.task_no = c.task_no AND p.j = 1
 WHERE c.is_reply = 1 AND p.author_no <> c.author_no;
INSERT INTO seed_notifications
SELECT 3, c.comment_no, a.user_no, 'TASK_COMMENTED', c.author_no, c.task_no, c.comment_no, c.created_at
  FROM seed_comments c
  JOIN seed_audience a ON a.task_no = c.task_no
  LEFT JOIN seed_comment_ids p ON c.is_reply = 1 AND p.task_no = c.task_no AND p.j = 1
 WHERE a.user_no <> c.author_no AND (p.author_no IS NULL OR a.user_no <> p.author_no);

CREATE TEMPORARY TABLE seed_notification_rows (
  notification_no INT         NOT NULL PRIMARY KEY,
  src             TINYINT     NOT NULL,
  ref_no          INT         NOT NULL,
  recipient_no    INT         NOT NULL,
  type            VARCHAR(30) NOT NULL,
  actor_no        INT         NOT NULL,
  task_no         INT         NOT NULL,
  comment_no      INT         NULL,
  created_at      DATETIME(6) NOT NULL
);
INSERT INTO seed_notification_rows
SELECT ROW_NUMBER() OVER (ORDER BY created_at, src, ref_no, recipient_no), src, ref_no, recipient_no, type, actor_no, task_no,
       comment_no, created_at
  FROM seed_notifications;
INSERT INTO notifications (id, recipient_id, type, actor_id, project_id, task_id, comment_id, dedupe_key, created_at, read_at)
SELECT seed_uuid(13, n.notification_no, n.created_at), ru.id, n.type, au.id, p.id, t.id, c.id,
       CASE n.type WHEN 'TASK_ASSIGNED' THEN CONCAT('task_assigned:', t.id, ':', seed_uuid(6, t.task_no, t.created_at))
                   WHEN 'COMMENT_REPLIED' THEN CONCAT('replied:', c.id)
                   ELSE CONCAT('commented:', c.id) END,
       n.created_at,
       IF(seed_hash('nr', n.notification_no) % 100 < 60,
          LEAST(n.created_at + INTERVAL (1 + seed_hash('nrt', n.notification_no) % 72) HOUR, @seed_now - INTERVAL 1 MINUTE), NULL)
  FROM seed_notification_rows n
  JOIN seed_users ru ON ru.user_no = n.recipient_no
  JOIN seed_users au ON au.user_no = n.actor_no
  JOIN seed_tasks t ON t.task_no = n.task_no
  JOIN seed_projects p ON p.project_no = t.project_no
  LEFT JOIN seed_comments c ON c.comment_no = n.comment_no
 ORDER BY n.notification_no;

-- ── 14. 통계 — 실행 계획이 실제 분포를 보게(PerformanceSeed.analyze 와 같은 이유 — D-069·D-071) ─────────────────────
ANALYZE TABLE users, workspaces, workspace_members, projects, project_members, project_settings, workflow_statuses, tasks,
              task_participants, task_dependencies, task_activities, custom_field_definitions, custom_field_options,
              task_field_text_values, task_field_number_values, task_field_date_values, task_field_datetime_values,
              task_field_boolean_values, task_field_option_values, task_field_multi_option_values, task_field_user_values,
              milestones, milestone_tasks, task_comments, attachments, notifications;

-- ── 15. 정리 — 도우미 함수를 지운다(임시 표는 세션이 끝나면 사라진다) ─────────────────────────────────────────────
DROP FUNCTION seed_uuid;
DROP FUNCTION seed_hash;

SELECT @seed_today AS seed_today, @seed_now AS seed_now_utc,
       (SELECT COUNT(*) FROM users) AS users, (SELECT COUNT(*) FROM workspaces) AS workspaces,
       (SELECT COUNT(*) FROM projects) AS projects, (SELECT COUNT(*) FROM tasks) AS tasks,
       (SELECT COUNT(*) FROM tasks WHERE parent_task_id IS NOT NULL) AS subtasks,
       (SELECT COUNT(*) FROM task_comments) AS comments, (SELECT COUNT(*) FROM attachments) AS attachments,
       (SELECT (SELECT COUNT(*) FROM task_field_text_values) + (SELECT COUNT(*) FROM task_field_number_values)
             + (SELECT COUNT(*) FROM task_field_date_values) + (SELECT COUNT(*) FROM task_field_datetime_values)
             + (SELECT COUNT(*) FROM task_field_boolean_values) + (SELECT COUNT(*) FROM task_field_option_values)
             + (SELECT COUNT(*) FROM task_field_multi_option_values) + (SELECT COUNT(*) FROM task_field_user_values))
         AS field_values,
       (SELECT COUNT(*) FROM notifications) AS notifications;
