package com.taskflow.customfield;

import static com.taskflow.support.api.CustomFieldApi.createField;
import static com.taskflow.support.api.CustomFieldApi.createSelectField;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.CustomFieldApi.value;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.SqlStatementCounter;
import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 사용자 정의 필드 값이 붙은 목록의 SQL 수가 결과 행 수에 비례하지 않는다 (NFR-124 "N+1 없음", 테스트 전략 E-19 — P4-T02). 방법은
 * {@code shared.infrastructure.persistence.ListSqlStatementCountIntegrationTest} 와 같다: 같은 요청을 결과 20행·100행으로 보내고
 * 요청 하나의 SQL 문장 수(세션 저장소 문장 제외 — 응답 크기에 따라 한 번 더 실행된다)가 같은지 본다.
 *
 * <p>픽스처(클래스당 한 번, 공개 API — DI-4): 8개 유형 필드를 가진 프로젝트의 Task 110개, 모든 Task 에 8개 값(USER 는 구성원 둘을
 * 번갈아, MULTI_SELECT 는 옵션 둘) + 보관된 필드 하나의 값(응답에서 숨는다). {@code listCustomFields} 는 옵션을 가진 필드 5개·50개인
 * 두 프로젝트로 잰다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("NFR-124")
class CustomFieldListSqlStatementCountIntegrationTest extends IntegrationTest {

    private static final int FEW = 20;
    private static final int MANY = 100;
    private static final int TASKS = 110;

    @Autowired
    MockMvc mockMvc;

    private ProjectWorld world;
    private String fewFieldsProject;

    @BeforeAll
    void createTasksWithValues() {
        TestApi api = new TestApi(mockMvc);
        world = ProjectWorld.create(api, "cfcount");
        RegisteredUser manager = world.manager1();
        String p1 = world.p1();
        String text = createField(manager, p1, "c_text", "TEXT");
        String number = createField(manager, p1, "c_number", "NUMBER");
        String date = createField(manager, p1, "c_date", "DATE");
        String dateTime = createField(manager, p1, "c_datetime", "DATETIME");
        String bool = createField(manager, p1, "c_bool", "BOOLEAN");
        ApiResponse single = createSelectField(manager, p1, "c_single", "SINGLE_SELECT", List.of("a", "b"));
        ApiResponse multi = createSelectField(manager, p1, "c_multi", "MULTI_SELECT", List.of("a", "b", "c"));
        String user = createField(manager, p1, "c_user", "USER");
        String hidden = createField(manager, p1, "c_hidden", "TEXT");
        List<String> members = List.of(world.pmember1().id().toString(), world.viewer1().id().toString());
        for (int i = 0; i < TASKS; i++) {
            TaskApi.createTask(world.pmember1(), p1, "값 Task %03d".formatted(i), Map.of("customFieldValues", List.of(
                    value(text, "TEXT", "메모 " + i),
                    value(number, "NUMBER", new BigDecimal("1.5").add(BigDecimal.valueOf(i))),
                    value(date, "DATE", "2026-11-%02d".formatted(1 + i % 28)),
                    value(dateTime, "DATETIME", "2026-11-01T09:00:00.%06dZ".formatted(i)),
                    value(bool, "BOOLEAN", i % 2 == 0),
                    value(single.json("$.id"), "SINGLE_SELECT", optionIds(single).get(i % 2)),
                    value(multi.json("$.id"), "MULTI_SELECT", List.of(optionIds(multi).get(i % 3),
                            optionIds(multi).get((i + 1) % 3))),
                    value(user, "USER", members.get(i % 2)),
                    value(hidden, "TEXT", "숨김 " + i))));
        }
        CustomFieldApi.archiveField(manager, p1, hidden).expectStatus(200);

        fewFieldsProject = ProjectWorld.createProject(manager, world.w1(), "필드 5개");
        ProjectWorld.addProjectMember(manager, fewFieldsProject, world.viewer1(), "VIEWER");
        for (int i = 0; i < 5; i++) {
            createSelectField(manager, fewFieldsProject, "few_" + i, "SINGLE_SELECT", List.of("x", "y", "z"));
        }
        for (int i = 0; i < 41; i++) {
            createSelectField(manager, p1, "more_" + i, "MULTI_SELECT", List.of("x", "y", "z"));
        }
    }

    @Test
    void listTasksWithCustomFieldValues() throws Exception {
        String path = "/api/v1/projects/" + world.p1() + "/tasks?size=";
        ApiResponse many = assertConstant("listTasks (값 8종 + USER 이름)", path + FEW, path + MANY);
        List<List<Map<String, Object>>> values = many.json("$.items[*].customFieldValues");
        assertThat(values).hasSize(MANY).allSatisfy(item -> assertThat(item)
                .extracting(value -> value.get("fieldKey"))
                .as("활성 필드 8개만 — 보관된 필드의 값은 숨는다")
                .containsExactly("c_text", "c_number", "c_date", "c_datetime", "c_bool", "c_single", "c_multi",
                        "c_user"));
    }

    /** 필드 5개(옵션 15) 프로젝트와 필드 50개(활성 49 + 보관 1, 옵션 128) 프로젝트 — 필드·옵션을 각각 한 문장으로 읽는다. */
    @Test
    void listCustomFieldsWithOptions() throws Exception {
        assertThat(CustomFieldApi.listAll(world.viewer1(), world.p1())).hasSize(50);
        assertConstant("listCustomFields (옵션 포함)", "/api/v1/projects/" + fewFieldsProject + "/custom-fields",
                "/api/v1/projects/" + world.p1() + "/custom-fields?includeArchived=true");
    }

    /** 두 요청이 같은 수의 SQL(세션 저장소 문장 제외)을 실행한다 — 다르면 문장별 실행 횟수를 보여 준다. */
    private ApiResponse assertConstant(String operation, String fewPath, String manyPath) throws Exception {
        RegisteredUser viewer = world.viewer1();
        viewer.browser().get(fewPath).expectStatus(200);
        viewer.browser().get(manyPath).expectStatus(200);
        Measured<ApiResponse> few = SqlStatementCounter.measure(() -> viewer.browser().get(fewPath));
        Measured<ApiResponse> many = SqlStatementCounter.measure(() -> viewer.browser().get(manyPath));
        few.result().expectStatus(200);
        many.result().expectStatus(200);
        List<String> fewQueries = withoutSessionStore(few.statements());
        List<String> manyQueries = withoutSessionStore(many.statements());
        System.out.printf("E-19 %-36s 적은 쪽 %d문장 · 많은 쪽 %d문장%n", operation, fewQueries.size(), manyQueries.size());
        assertThat(manyQueries).as("%s — SQL 수가 결과 행 수에 비례한다(N+1)%n적은 쪽: %s%n많은 쪽: %s", operation,
                few.histogram(), many.histogram()).hasSameSizeAs(fewQueries);
        return many.result();
    }

    private static List<String> withoutSessionStore(List<String> statements) {
        return statements.stream().filter(sql -> !sql.toUpperCase(Locale.ROOT).contains("SPRING_SESSION")).toList();
    }
}
