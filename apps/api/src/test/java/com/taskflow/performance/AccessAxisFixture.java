package com.taskflow.performance;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * 접근 프로젝트 수 축의 추가 데이터 (P7-S-04 — D-086, P7-T03 2단계 기록). 같은 워크스페이스의 MEMBER(내부자)가 빈 프로젝트를 대량으로
 * 만든 상태 — 워크스페이스 OWNER·ADMIN(암묵 MANAGER)은 그 전부에 접근한다. 행은 앱의 프로젝트 생성 연쇄({@code ProjectCreator} +
 * {@code ProjectCreated} → 기본 상태)와 같은 모양이다: 프로젝트(소유자 = 만든 사람) · 프로젝트 설정(전이 강제 끔) · 만든 사람의 명시적
 * MANAGER 구성원 · 기본 상태 4종(할 일·진행 중·완료·취소, 기본 = 할 일). Task 는 없다(만들기 가장 싼 경우 — 비용은 범위의 크기만 본다).
 *
 * <ul>
 *   <li><b>시드 뒤에 측정 DB 에 더한다</b> — 시드 파일·결정성 검사합은 그대로다(검사합은 적재 직후에 찍었다). 그래서 이 축은 클래스의 마지막
 *       측정이다(다른 측정이 늘어난 표를 보지 않게).</li>
 *   <li>결정적: 난수 없이 시퀀스 엔진({@code seq_1_to_N})의 번호에서 만든다. ID 는 시드와 같은 UUIDv7 모양(앞 48비트 = 행의 시각, 표 코드
 *       {@value #PROJECT_KIND}·{@value #STATUS_KIND} — 시드의 1~13 과 겹치지 않는다), 시각은 시드의 "지금" 하루 전부터 1초 간격(모두 "지금"
 *       전 — 내부자가 스크립트로 만든 모양).</li>
 *   <li>모든 제약(복합 FK — 소유자·구성원은 워크스페이스 구성원, 상태 CHECK)을 통과해야 한다 — root 연결이어도 제약은 그대로 걸린다.</li>
 * </ul>
 */
final class AccessAxisFixture {

    /** 표 코드 — 축 프로젝트(시드의 표 코드 1~13 과 다르게). */
    static final int PROJECT_KIND = 0xf1;
    /** 표 코드 — 축 프로젝트의 기본 상태. */
    static final int STATUS_KIND = 0xf2;

    private static final DateTimeFormatter LITERAL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC);

    private final String database;
    private final UUID workspaceId;
    private final UUID creatorId;
    private final String base;
    private int added;

    /**
     * @param database    측정 DB
     * @param workspaceId 프로젝트를 만들 워크스페이스
     * @param creatorId   만드는 사람(그 워크스페이스의 구성원 — 소유자·MANAGER 가 된다)
     * @param firstAt     첫 프로젝트 시각 − 1초(행 n 의 시각 = 이것 + n 초)
     */
    AccessAxisFixture(String database, UUID workspaceId, UUID creatorId, Instant firstAt) {
        this.database = database;
        this.workspaceId = workspaceId;
        this.creatorId = creatorId;
        this.base = LITERAL.format(firstAt);
    }

    /** 지금까지 더한 프로젝트 수. */
    int added() {
        return added;
    }

    /** 프로젝트를 {@code count} 개 더 만든다(앞의 번호 다음부터) — 통계까지 갱신하고 걸린 시간을 돌려준다. */
    Duration add(int count) throws SQLException {
        if (count <= 0) {
            return Duration.ZERO;
        }
        long started = System.nanoTime();
        String rows = "(SELECT s.seq + " + added + " AS axis_no, TIMESTAMP '" + base + "' + INTERVAL (s.seq + " + added
                + ") SECOND AS at FROM seq_1_to_" + count + " s) x";
        String projectId = uuid(PROJECT_KIND, "x.at", "x.axis_no");
        try (Connection root = RepresentativeSeedDatabase.rootOn(database)) {
            try (Statement session = root.createStatement()) {
                session.execute("SET time_zone = '+00:00'");
            }
            insert(root, """
                    INSERT INTO projects (id, workspace_id, team_id, name, description, status, start_date, due_date, owner_id,
                                          archived_at, version, created_at, updated_at)
                    SELECT %s, ?, NULL, CONCAT('접근 축 프로젝트 ', LPAD(x.axis_no, 5, '0')), NULL, 'ACTIVE', NULL, NULL, ?, NULL,
                           0, x.at, x.at
                      FROM %s ORDER BY x.axis_no
                    """.formatted(projectId, rows), workspaceId, creatorId);
            insert(root, """
                    INSERT INTO project_settings (project_id, enforce_transitions, version, created_at, updated_at)
                    SELECT %s, 0, 0, x.at, x.at FROM %s ORDER BY x.axis_no
                    """.formatted(projectId, rows));
            insert(root, """
                    INSERT INTO project_members (project_id, user_id, workspace_id, role, version, joined_at, updated_at)
                    SELECT %s, ?, ?, 'MANAGER', 0, x.at, x.at FROM %s ORDER BY x.axis_no
                    """.formatted(projectId, rows), creatorId, workspaceId);
            insert(root, """
                    INSERT INTO workflow_statuses (id, project_id, category, name_ko, name_en, position, color, is_default,
                                                   archived_at, version, created_at, updated_at)
                    SELECT %s, %s, ELT(c.seq, 'NOT_STARTED', 'IN_PROGRESS', 'DONE', 'CANCELLED'),
                           ELT(c.seq, '할 일', '진행 중', '완료', '취소'), ELT(c.seq, 'To Do', 'In Progress', 'Done', 'Cancelled'),
                           c.seq - 1, NULL, c.seq = 1, NULL, 0, x.at, x.at
                      FROM %s JOIN seq_1_to_4 c ORDER BY x.axis_no, c.seq
                    """.formatted(uuid(STATUS_KIND, "x.at", "(x.axis_no - 1) * 4 + c.seq"), projectId, rows));
            try (Statement analyze = root.createStatement()) {
                analyze.execute("ANALYZE TABLE projects, project_members, project_settings, workflow_statuses");
            }
        }
        added += count;
        return Duration.ofNanos(System.nanoTime() - started);
    }

    private static void insert(Connection connection, String sql, UUID... values) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i].toString());
            }
            statement.executeUpdate();
        }
    }

    /** 시드의 {@code seed_uuid} 와 같은 모양 — 시각(ms) 48비트 · 버전 7 · 표 코드 12비트 · 변형 10 · 순번 60비트. */
    private static String uuid(int kind, String at, String number) {
        String millis = "LPAD(LOWER(HEX(FLOOR(UNIX_TIMESTAMP(" + at + ") * 1000))), 12, '0')";
        String serial = "LPAD(LOWER(HEX(" + number + ")), 15, '0')";
        return "CONCAT(SUBSTR(" + millis + ", 1, 8), '-', SUBSTR(" + millis + ", 9, 4), '-7"
                + String.format("%03x", kind) + "-8', SUBSTR(" + serial + ", 1, 3), '-', SUBSTR(" + serial + ", 4, 12))";
    }
}
