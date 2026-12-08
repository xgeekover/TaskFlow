package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code database/seed/representative-seed-check.sql} ② 의 "조상–자손 사이 의존성 간선 없음" 줄(D-131 — WBS-13 리뷰 R4, 카드 WBS-15)이
 * 실제로 그런 간선을 센다. perfTest({@code RepresentativeScalePerformanceTest})는 위반 없는 대표 시드에서 0 만 보므로, 늘 0 을 내는
 * 거짓 녹색을 여기서 막는다. 검사 문장은 그 파일에서 읽어(perfTest 와 같은 글자) 이 테스트의 트랜잭션(늘 롤백) 안에서 돌린다 — 같은 DB 에
 * 다른 테스트의 데이터가 있으므로 간선을 넣기 전후의 차이만 본다.
 */
class SeedHierarchyCheckSqlTest extends ConstraintTestSupport {

    private static final String RULE = "조상–자손 사이 의존성 간선 없음";
    private static final String INSERT_DEPENDENCY = "INSERT INTO task_dependencies (id, project_id, predecessor_task_id, "
            + "successor_task_id, created_by, created_at) VALUES (?, ?, ?, ?, ?, ?)";

    @Test
    @DisplayName("시드 검사 ②: 3단계 이상 프로젝트의 조상–자손 의존성 간선을 방향과 관계없이 세고, 그 밖의 간선·2단계 프로젝트의 부모–하위 간선은 세지 않는다")
    void theAncestorDescendantDependencyRuleCountsOnlyThoseEdges() throws Exception {
        World w = world();
        UUID root = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID child = fx.subtask(w.project(), root, w.todo(), "NOT_STARTED", w.owner());
        UUID grandchild = fx.subtask(w.project(), child, w.todo(), "NOT_STARTED", w.owner()); // 3단계 프로젝트
        UUID other = fx.task(w.project(), w.todo(), "NOT_STARTED", w.owner());
        UUID otherChild = fx.subtask(w.project(), other, w.todo(), "NOT_STARTED", w.owner());
        UUID twoLevelParent = fx.task(w.otherProject(), w.otherTodo(), "NOT_STARTED", w.owner());
        UUID twoLevelChild = fx.subtask(w.otherProject(), twoLevelParent, w.otherTodo(), "NOT_STARTED", w.owner());
        Map<String, Long> before = hierarchyCheck();
        long base = rule(before);

        dependency(w.project(), grandchild, otherChild, w);   // 사촌
        dependency(w.project(), child, other, w);             // 남의 뿌리
        dependency(w.otherProject(), twoLevelParent, twoLevelChild, w); // 2단계 프로젝트의 부모 → 하위 — V11 전 간선, 남는다
        assertThat(rule(hierarchyCheck())).as("조상–자손이 아닌 간선·2단계 프로젝트의 부모–하위 간선은 세지 않는다").isEqualTo(base);

        dependency(w.project(), root, grandchild, w);         // 조상 → 자손(두 단계)
        assertThat(rule(hierarchyCheck())).as("조상 → 자손").isEqualTo(base + 1);
        dependency(w.project(), grandchild, child, w);        // 자손 → 조상(부모)
        assertThat(rule(hierarchyCheck())).as("자손 → 조상").isEqualTo(base + 2);

        fx.subtask(w.otherProject(), twoLevelChild, w.otherTodo(), "NOT_STARTED", w.owner()); // 그 프로젝트가 3단계가 된다
        Map<String, Long> after = hierarchyCheck();
        assertThat(rule(after)).as("3단계가 된 프로젝트의 부모 → 하위 간선도 센다").isEqualTo(base + 3);
        assertThat(after.keySet()).as("규칙 줄(perfTest 가 9줄을 단언)").containsExactlyElementsOf(before.keySet()).hasSize(9);
    }

    private void dependency(UUID project, UUID predecessor, UUID successor, World w) {
        ok(INSERT_DEPENDENCY, Fixture.newId(), project, predecessor, successor, w.owner(), Fixture.TS);
    }

    private static long rule(Map<String, Long> violations) {
        List<Long> matches = violations.entrySet().stream().filter(entry -> entry.getKey().startsWith(RULE))
                .map(Map.Entry::getValue).toList();
        assertThat(matches).as("검사 파일에 '%s…' 줄이 하나: %s", RULE, violations.keySet()).hasSize(1);
        return matches.get(0);
    }

    /** 검사 파일의 {@code hierarchy_check} 문장을 이 트랜잭션에서 돌린다 — 규칙 → 위반 수. */
    private Map<String, Long> hierarchyCheck() throws SQLException {
        Map<String, Long> violations = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(hierarchyCheckStatement())) {
            while (rs.next()) {
                violations.put(rs.getString(1), rs.getLong(2));
            }
        }
        return violations;
    }

    /**
     * 파일의 문장들 중 {@code AS hierarchy_check} 를 쓰는 하나 — {@code RepresentativeSeedDatabase} 와 같게 {@code --} 로 시작하는 줄을
     * 빼고 줄 끝의 {@code ;} 에서 끊는다. 경로도 같다({@code taskflow.seed.dir}, 기본 {@code ../../database/seed}).
     */
    private static String hierarchyCheckStatement() {
        Path file = Path.of(System.getProperty("taskflow.seed.dir", "../../database/seed"))
                .resolve("representative-seed-check.sql");
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                    continue;
                }
                if (trimmed.endsWith(";")) {
                    current.append(line, 0, line.lastIndexOf(';'));
                    statements.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(line).append('\n');
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("시드 검사 파일을 읽을 수 없다: " + file.toAbsolutePath(), e);
        }
        List<String> checks = statements.stream().filter(sql -> sql.contains("AS hierarchy_check")).toList();
        assertThat(checks).as("hierarchy_check 문장 하나 — %s", file).hasSize(1);
        return checks.get(0);
    }
}
