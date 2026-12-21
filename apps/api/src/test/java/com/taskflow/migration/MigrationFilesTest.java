package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * 마이그레이션 파일 정적 검사 (DB 없이). 파일 목록·순서, Spring Session 공식 DDL 원문 보존(체크섬), 금지 구문을 고정한다.
 */
class MigrationFilesTest {

    /** spring-session-jdbc-4.1.1.jar!/org/springframework/session/jdbc/schema-mysql.sql 의 SHA-256 (P0-T04 에서 jar 로 확인). */
    static final String SPRING_SESSION_DDL_SHA256 = "12681613b92971e864acd78fd83f4124fa84a167585c09286ecafcc5aaa7a5f9";

    static final List<String> FILE_NAMES = List.of(
            "V1__create_identity_tables.sql",
            "V2__create_workspace_and_team_tables.sql",
            "V3__create_project_tables.sql",
            "V4__create_workflow_tables.sql",
            "V5__create_task_tables.sql",
            "V6__create_custom_field_tables.sql",
            "V7__create_milestone_tables.sql",
            "V8__create_comment_and_attachment_tables.sql",
            "V9__create_notification_tables.sql",
            "V10__create_wiki_tables.sql",
            "V11__task_hierarchy_multi_level.sql",
            "V12__attachment_limit_settings.sql");

    /**
     * 테이블을 만들기만 하는 마이그레이션(V1~V10) — 데이터 문장(DROP/INSERT/UPDATE/DELETE)이 없다. V11 은 기존 데이터를 바꾸는 첫
     * 마이그레이션이라 따로 본다({@link #v11OnlyAltersTasksAndBackfillsTasks}).
     */
    static final List<String> CREATE_ONLY = FILE_NAMES.subList(0, 10);

    /** V11 이 허용하는 문장의 시작(명세 §2.16.1) — {@code tasks}·{@code task_activities} 의 ALTER 와 {@code tasks} 의 채우기 UPDATE 뿐. */
    private static final Pattern V11_STATEMENT = Pattern.compile("^(ALTER TABLE (tasks|task_activities)|UPDATE tasks [a-z_]+)\\s");

    private static final String TABLE_OPTIONS = ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_uca1400_ai_ci;";

    @Test
    @DisplayName("db/migration 에는 V1~V12 열두 파일만 있다")
    void filesAreExactlyV1ToV12() throws IOException {
        assertThat(migrations().keySet()).containsExactlyElementsOf(FILE_NAMES);
    }

    @Test
    @DisplayName("V1 의 Spring Session 블록은 4.1.1 jar 의 schema-mysql.sql 원문 그대로다 (SHA-256)")
    void springSessionDdlIsVerbatim() throws Exception {
        String v1 = migrations().get("V1__create_identity_tables.sql");
        String begin = "-- spring-session-jdbc:begin\n";
        String end = "-- spring-session-jdbc:end\n";
        assertThat(v1).contains(begin, end);
        String block = v1.substring(v1.indexOf(begin) + begin.length(), v1.indexOf(end));
        assertThat(sha256(block)).isEqualTo(SPRING_SESSION_DDL_SHA256);
    }

    @Test
    @DisplayName("금지 구문 없음 — utf8mb4_bin(→ nopad_bin), SET NULL, ON UPDATE CASCADE, DB 시각 기본값, USE/DROP/INSERT, 검사 끄기")
    void noForbiddenConstructs() throws IOException {
        Map<String, Pattern> forbidden = new LinkedHashMap<>();
        forbidden.put("PAD SPACE 콜레이션", Pattern.compile("\\butf8mb4_bin\\b"));
        forbidden.put("SET NULL", Pattern.compile("SET\\s+NULL", Pattern.CASE_INSENSITIVE));
        forbidden.put("ON UPDATE CASCADE", Pattern.compile("ON\\s+UPDATE\\s+CASCADE", Pattern.CASE_INSENSITIVE));
        forbidden.put("DB 시각 기본값", Pattern.compile("CURRENT_TIMESTAMP|\\bNOW\\s*\\(", Pattern.CASE_INSENSITIVE));
        forbidden.put("USE/CREATE DATABASE", Pattern.compile("^\\s*USE\\s|CREATE\\s+DATABASE", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE));
        forbidden.put("검사 끄기", Pattern.compile("FOREIGN_KEY_CHECKS|check_constraint_checks", Pattern.CASE_INSENSITIVE));
        forbidden.put("TRUNCATE/RENAME/임시 테이블", Pattern.compile("\\bTRUNCATE\\b|\\bRENAME\\b|CREATE\\s+TEMPORARY", Pattern.CASE_INSENSITIVE));
        Pattern dataStatement = Pattern.compile("^\\s*(DROP|INSERT|UPDATE|DELETE)\\s", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
        for (Map.Entry<String, String> file : migrations().entrySet()) {
            String sql = withoutComments(file.getValue());
            for (Map.Entry<String, Pattern> rule : forbidden.entrySet()) {
                Matcher m = rule.getValue().matcher(sql);
                assertThat(m.find()).as("%s 에 %s", file.getKey(), rule.getKey()).isFalse();
            }
            if (CREATE_ONLY.contains(file.getKey())) {
                assertThat(dataStatement.matcher(sql).find()).as("%s 에 DROP/INSERT/UPDATE/DELETE", file.getKey()).isFalse();
            }
        }
    }

    @Test
    @DisplayName("V11 의 문장은 tasks·task_activities 의 ALTER TABLE 과 tasks 채우기 UPDATE 세 개뿐 — INSERT·DELETE·DROP TABLE 없음, 채우기는 version·updated_at 을 쓰지 않는다 (명세 §2.16.1, D-129)")
    void v11OnlyAltersTasksAndBackfillsTasks() throws IOException {
        String sql = withoutComments(migrations().get("V11__task_hierarchy_multi_level.sql"));
        List<String> statements = Arrays.stream(sql.split(";")).map(s -> s.strip().replaceAll("\\s+", " "))
                .filter(s -> !s.isEmpty()).toList();
        assertThat(statements).allSatisfy(statement ->
                assertThat(V11_STATEMENT.matcher(statement).find()).as("허용하지 않는 문장: %s", statement).isTrue());
        List<String> updates = statements.stream().filter(s -> s.startsWith("UPDATE ")).toList();
        assertThat(updates).as("① 형제 순서 ②(a) 보관되지 않은 부모 ②(b) 보관된 부모").hasSize(3);
        assertThat(updates).allSatisfy(update -> {
            String assignments = update.substring(update.indexOf(" SET ") + 5);
            assertThat(assignments).doesNotContainPattern("\\b(version|updated_at)\\s*=");
        });
        assertThat(sql).doesNotContainPattern("(?i)\\b(INSERT\\s+INTO|DELETE\\s+FROM|DROP\\s+TABLE|DROP\\s+DATABASE)\\b");
    }

    @Test
    @DisplayName("업무 테이블 34개는 InnoDB·utf8mb4·uca1400_ai_ci 를 명시하고, Spring Session 2개는 공식 옵션 그대로")
    void everyTableDeclaresItsOptions() throws IOException {
        String all = String.join("\n", migrations().values());
        assertThat(count(all, "CREATE TABLE ")).isEqualTo(36);
        assertThat(count(all, TABLE_OPTIONS)).isEqualTo(34);
        assertThat(count(all, ") ENGINE=InnoDB ROW_FORMAT=DYNAMIC;")).isEqualTo(2);
    }

    static Map<String, String> migrations() throws IOException {
        Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/*.sql");
        Arrays.sort(resources, Comparator.comparing(r -> versionOf(r.getFilename())));
        Map<String, String> files = new LinkedHashMap<>();
        for (Resource resource : resources) {
            files.put(resource.getFilename(), resource.getContentAsString(StandardCharsets.UTF_8));
        }
        return files;
    }

    private static int versionOf(String fileName) {
        return Integer.parseInt(fileName.substring(1, fileName.indexOf("__")));
    }

    private static String withoutComments(String sql) {
        return sql.replaceAll("(?m)--.*$", "");
    }

    private static int count(String text, String needle) {
        int n = 0;
        for (int i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    private static String sha256(String text) throws NoSuchAlgorithmException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
