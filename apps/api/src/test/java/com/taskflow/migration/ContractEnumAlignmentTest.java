package com.taskflow.migration;

import static org.assertj.core.api.Assumptions.assumeThat;

import com.taskflow.support.IntegrationTest;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * DB 코드 CHECK 의 허용 목록 = 계약(OpenAPI) enum — D-028 드리프트 방어의 DB 쪽. 계약 enum 에 값이 생기거나 빠지면 새 버전
 * 마이그레이션으로 CHECK 를 함께 바꿔야 하므로 이 테스트가 먼저 실패한다(예: D-048 A-02 의 {@code TaskActivityCause} 6값).
 * 계약 파일은 빌드가 {@code taskflow.contract.path} 로 넘긴다 — 없으면 통과가 아니라 건너뜀.
 *
 * <p>대상이 아닌 것: 목록을 DB 가 정하지 않고 형식만 보는 코드(활동 {@code type}·{@code field}, 감사 {@code event_type} — 명세 §7.3
 * N-11), 계약에 없는 코드(미사용 {@code project_views.view_type}), 값 테이블의 고정 타입({@code field_type = 'TEXT'} 등 — INV-19).
 */
class ContractEnumAlignmentTest extends IntegrationTest {

    /** CHECK 제약 이름 → 같은 값 집합이어야 하는 계약 {@code components.schemas} 의 enum. */
    static final Map<String, String> CHECK_TO_CONTRACT_ENUM = new TreeMap<>(Map.ofEntries(
            Map.entry("ck_users__locale", "Locale"),
            Map.entry("ck_workspaces__type", "WorkspaceType"),
            Map.entry("ck_workspace_members__workspace_type", "WorkspaceType"),
            Map.entry("ck_workspace_members__role", "WorkspaceRole"),
            Map.entry("ck_projects__status", "ProjectStatus"),
            Map.entry("ck_project_members__role", "ProjectRole"),
            Map.entry("ck_workflow_statuses__category", "StatusCategory"),
            Map.entry("ck_tasks__status_category", "StatusCategory"),
            Map.entry("ck_tasks__priority", "Priority"),
            Map.entry("ck_task_dependencies__type", "DependencyType"),
            Map.entry("ck_task_activities__cause", "TaskActivityCause"),
            Map.entry("ck_custom_field_definitions__field_type", "CustomFieldType"),
            Map.entry("ck_milestones__status", "MilestoneStatus"),
            Map.entry("ck_notifications__type", "NotificationType")));

    /** 서버가 정규화한 CHECK 식의 문자열 리터럴({@code 'A'}, 작은따옴표는 {@code ''}). */
    private static final Pattern SQL_LITERAL = Pattern.compile("'((?:[^']|'')*)'");

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("DB 코드 CHECK 14개의 허용 목록이 계약 enum 과 정확히 같다 — TaskActivityCause(D-048 A-02) 포함")
    void codeChecksMatchContractEnums() throws IOException {
        Map<String, Object> schemas = contractSchemas();
        SoftAssertions softly = new SoftAssertions();
        for (Map.Entry<String, String> e : CHECK_TO_CONTRACT_ENUM.entrySet()) {
            List<String> clauses = jdbc.sql("SELECT CHECK_CLAUSE FROM information_schema.CHECK_CONSTRAINTS "
                            + "WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_NAME = ?")
                    .param(e.getKey()).query(String.class).list();
            softly.assertThat(clauses).as("CHECK %s 가 정확히 하나 있다", e.getKey()).hasSize(1);
            List<String> contractValues = enumOf(schemas, e.getValue());
            softly.assertThat(contractValues).as("계약 enum %s", e.getValue()).isNotEmpty();
            if (clauses.size() == 1 && !contractValues.isEmpty()) {
                softly.assertThat(literals(clauses.getFirst()))
                        .as("%s 의 허용 목록 = 계약 %s — 식: %s", e.getKey(), e.getValue(), clauses.getFirst())
                        .containsExactlyInAnyOrderElementsOf(contractValues);
            }
        }
        softly.assertAll();
    }

    private static List<String> literals(String clause) {
        List<String> values = new ArrayList<>();
        Matcher m = SQL_LITERAL.matcher(clause);
        while (m.find()) {
            values.add(m.group(1).replace("''", "'"));
        }
        return values;
    }

    private static List<String> enumOf(Map<String, Object> schemas, String name) {
        Object schema = schemas.get(name);
        if (schema instanceof Map<?, ?> map && map.get("enum") instanceof List<?> values) {
            return values.stream().map(String::valueOf).toList();
        }
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> contractSchemas() throws IOException {
        Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml")).toAbsolutePath().normalize();
        assumeThat(Files.isRegularFile(path)).as("계약 파일이 없다: %s — 건너뛴다(통과 아님)", path).isTrue();
        LoaderOptions options = new LoaderOptions();
        options.setCodePointLimit(20 * 1024 * 1024);
        options.setAllowDuplicateKeys(false);
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Map<String, Object> root = new Yaml(new SafeConstructor(options)).load(reader);
            Map<String, Object> components = (Map<String, Object>) root.getOrDefault("components", Map.of());
            return (Map<String, Object>) components.getOrDefault("schemas", Map.of());
        }
    }
}
