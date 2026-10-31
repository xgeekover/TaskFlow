package com.taskflow.security;

import static com.taskflow.support.api.CustomFieldApi.fieldPath;
import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.optionIds;
import static com.taskflow.support.api.WorkflowApi.statusPath;
import static com.taskflow.support.api.WorkflowApi.statusesPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.CustomFieldApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.WorkflowApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * P4-T05 반증 — 설정 쓰기(필드 정의·옵션·전환 규칙·기본 상태)가 <b>여러 행을 바꾸다 중간에 실패하면 아무것도 남지 않는가</b>(E-17,
 * NFR-024). 상태 보관의 이동 연쇄는 {@code workflow.WorkflowStatusArchiveIntegrationTest} 의 실패 주입 3종이 이미 덮는다 — 여기서는 덮이지
 * 않은 쓰기를 친다. 보안 측면: 형제 위치 다시 매기기·이전 기본 상태 해제·이전 전환 규칙 삭제 같은 "앞 단계"만 커밋되면 화면이 보는
 * 설정이 요청자 의도와 다른 상태로 굳고, 필드 보관이 <b>감사 기록 없이</b> 커밋되면 D-027 의 보안·관리 이벤트 기록이 빠진다.
 *
 * <p>실패는 테스트 전용 트리거({@link FailureTrigger} — 그 테스트가 만든 고유 ID·카나리에만 맞는 조건)로 마지막 단계에서 일으킨다. 응답은
 * 500 {@code INTERNAL_ERROR} + {@code traceId} 뿐이어야 한다(카나리·SQL·예외 없음 — V-09).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SettingsWriteAtomicitySecurityTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private SecurityWorld world;

    @BeforeAll
    void createWorld() {
        world = SecurityWorld.create(new TestApi(mockMvc), "p4atom");
    }

    /** 처음 옵션의 두 번째 INSERT 가 실패하면 — 맨 앞에 끼우려고 먼저 민 형제 필드 위치도, 필드 행도, 첫 옵션도 남지 않는다. */
    @Test
    @Tag("E-17")
    void creatingAFieldWithInitialOptionsIsAllOrNothing() {
        String project = world.freshProject(world.uniqueName("필드 생성 원자성"), false);
        CustomFieldApi.createField(world.manager, project, "first", "TEXT");
        CustomFieldApi.createField(world.manager, project, "second", "TEXT");
        Map<String, Object> before = fieldState(project);
        String canary = "E17-" + UUID.randomUUID().toString().substring(0, 8);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "custom_field_options",
                "NEW.label = '" + canary + "'")) {
            ApiResponse response = world.manager.browser().post(fieldsPath(project), Map.of("fieldKey", "atomic_new",
                    "name", "원자성", "fieldType", "SINGLE_SELECT", "position", 0, "options",
                    List.of(Map.of("label", "ok-1"), Map.of("label", canary), Map.of("label", "ok-3"))));
            trigger.assertConcealedFailure(response);
        }
        assertThat(fieldState(project)).as("형제 위치·필드·옵션 모두 그대로").isEqualTo(before);
    }

    /** 필드 보관의 감사 기록(D-027 — 필드 보관)이 실패하면 보관도, 남은 필드의 위치 다시 매기기도 되돌려진다 — 감사 없는 보관은 없다. */
    @Test
    @Tag("E-17")
    void archivingAFieldNeverCommitsWithoutItsAuditRecord() {
        String project = world.freshProject(world.uniqueName("보관 감사 원자성"), false);
        String first = CustomFieldApi.createField(world.manager, project, "first", "TEXT");
        CustomFieldApi.createField(world.manager, project, "second", "TEXT");
        CustomFieldApi.createField(world.manager, project, "third", "TEXT");
        Map<String, Object> before = fieldState(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.target_id = '" + first + "'")) {
            trigger.assertConcealedFailure(world.manager.browser().post(fieldPath(first) + "/archive",
                    Map.of("version", 0)));
        }
        assertThat(fieldState(project)).as("보관·위치 다시 매기기 모두 되돌려짐").isEqualTo(before);
        assertThat(auditRows(first)).as("감사 행도 없다").isZero();
        // 대조군 — 트리거가 없으면 보관되고 감사가 남는다
        world.manager.browser().post(fieldPath(first) + "/archive", Map.of("version", 0)).expectStatus(200);
        assertThat(auditRows(first)).isEqualTo(1);
    }

    /** 필드를 맨 앞으로 옮기는 수정 — 대상 행을 먼저 쓰고 형제를 다시 매긴다. 형제 하나에서 실패하면 대상도 그대로다. */
    @Test
    @Tag("E-17")
    void movingAFieldRollsBackWhenASiblingRenumberFails() {
        String project = world.freshProject(world.uniqueName("필드 이동 원자성"), false);
        CustomFieldApi.createField(world.manager, project, "first", "TEXT");
        String second = CustomFieldApi.createField(world.manager, project, "second", "TEXT");
        String third = CustomFieldApi.createField(world.manager, project, "third", "TEXT");
        Map<String, Object> before = fieldState(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "custom_field_definitions",
                "NEW.id = '" + second + "' AND NEW.position <> OLD.position")) {
            trigger.assertConcealedFailure(world.manager.browser().patch(fieldPath(third),
                    Map.of("version", 0, "position", 0, "name", "옮김")));
        }
        assertThat(fieldState(project)).as("대상·형제 모두 그대로").isEqualTo(before);
    }

    /** 옵션 보관 — 보관 UPDATE 뒤 남은 활성 옵션을 다시 매긴다. 그 단계에서 실패하면 옵션은 보관되지 않는다. */
    @Test
    @Tag("E-17")
    void archivingAnOptionRollsBackWhenRenumberingFails() {
        String project = world.freshProject(world.uniqueName("옵션 보관 원자성"), false);
        ApiResponse field = CustomFieldApi.createSelectField(world.manager, project, "stage", "SINGLE_SELECT",
                List.of("o1", "o2", "o3"));
        List<String> options = optionIds(field);
        Map<String, Object> before = fieldState(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "custom_field_options",
                "NEW.id = '" + options.get(2) + "' AND NEW.position <> OLD.position")) {
            trigger.assertConcealedFailure(world.manager.browser().post(
                    CustomFieldApi.optionPath(options.get(0)) + "/archive", Map.of("version", 0)));
        }
        assertThat(fieldState(project)).as("옵션 보관·위치 모두 그대로").isEqualTo(before);
    }

    /** 전환 규칙 전체 교체 — 사라질 규칙을 지우고 새 규칙을 넣다가 두 번째 INSERT 에서 실패하면 옛 규칙·강제 여부·설정 version 그대로. */
    @Test
    @Tag("E-17")
    void replacingTransitionsIsAllOrNothing() {
        String project = world.freshProject(world.uniqueName("전환 규칙 원자성"), false);
        String toDo = WorkflowApi.statusId(world.manager, project, "To Do");
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        String done = WorkflowApi.statusId(world.manager, project, "Done");
        WorkflowApi.replaceTransitions(world.manager, project, false,
                List.of(WorkflowApi.transition(toDo, inProgress))).expectStatus(200);
        Map<String, Object> before = transitionState(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "workflow_transitions",
                "NEW.from_status_id = '" + toDo + "' AND NEW.to_status_id = '" + done + "'")) {
            trigger.assertConcealedFailure(WorkflowApi.replaceTransitions(world.manager, project, true,
                    List.of(WorkflowApi.transition(inProgress, done), WorkflowApi.transition(toDo, done))));
        }
        assertThat(transitionState(project)).as("옛 규칙·강제 여부·version 그대로").isEqualTo(before);
    }

    /** 기본 상태 바꾸기 — 이전 기본 상태를 먼저 해제하고 새 상태를 지정한다. 지정 단계가 실패하면 이전 기본 상태가 그대로 기본이다. */
    @Test
    @Tag("E-17")
    void switchingTheDefaultStatusNeverLeavesTheProjectWithoutOne() {
        String project = world.freshProject(world.uniqueName("기본 상태 원자성"), false);
        String inProgress = WorkflowApi.statusId(world.manager, project, "In Progress");
        Map<String, Object> before = statusState(project);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "workflow_statuses",
                "NEW.id = '" + inProgress + "' AND NEW.is_default = 1")) {
            trigger.assertConcealedFailure(world.manager.browser().patch(statusPath(inProgress),
                    Map.of("version", 0, "isDefault", true)));
        }
        assertThat(statusState(project)).as("이전 기본 상태가 그대로").isEqualTo(before);
        assertThat(defaultCount(project)).isEqualTo(1);
    }

    /** 새 상태를 기본으로·맨 앞에 추가 — 이전 기본 해제·형제 위치 밀기 뒤 INSERT 가 실패하면 둘 다 되돌려진다. */
    @Test
    @Tag("E-17")
    void creatingADefaultStatusIsAllOrNothing() {
        String project = world.freshProject(world.uniqueName("기본 상태 생성 원자성"), false);
        Map<String, Object> before = statusState(project);
        String canary = "E17-" + UUID.randomUUID().toString().substring(0, 8);
        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "workflow_statuses",
                "NEW.name_ko = '" + canary + "'")) {
            trigger.assertConcealedFailure(world.manager.browser().post(statusesPath(project), Map.of("category",
                    "IN_PROGRESS", "nameKo", canary, "nameEn", canary, "isDefault", true, "position", 0)));
        }
        assertThat(statusState(project)).as("이전 기본·형제 위치 그대로, 새 상태 없음").isEqualTo(before);
        assertThat(defaultCount(project)).isEqualTo(1);
    }

    // ── 도우미 ─────────────────────────────────────────────────────────────────────

    private Map<String, Object> fieldState(String project) {
        UUID id = UUID.fromString(project);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("fields", jdbc.sql("""
                SELECT id, field_key, name, required, position, archived_at, version, updated_at
                  FROM custom_field_definitions WHERE project_id = :p ORDER BY id
                """).param("p", id).query().listOfRows());
        state.put("options", jdbc.sql("""
                SELECT o.id, o.label, o.position, o.archived_at, o.version, o.updated_at
                  FROM custom_field_options o JOIN custom_field_definitions d ON d.id = o.field_id
                 WHERE d.project_id = :p ORDER BY o.id
                """).param("p", id).query().listOfRows());
        return state;
    }

    private Map<String, Object> statusState(String project) {
        return Map.of("statuses", jdbc.sql("""
                SELECT id, name_ko, position, is_default, archived_at, version, updated_at
                  FROM workflow_statuses WHERE project_id = :p ORDER BY id
                """).param("p", UUID.fromString(project)).query().listOfRows());
    }

    private Map<String, Object> transitionState(String project) {
        UUID id = UUID.fromString(project);
        return Map.of(
                "transitions", jdbc.sql("""
                        SELECT from_status_id, to_status_id, created_at FROM workflow_transitions WHERE project_id = :p
                         ORDER BY from_status_id, to_status_id
                        """).param("p", id).query().listOfRows(),
                "settings", jdbc.sql("SELECT enforce_transitions, version, updated_at FROM project_settings WHERE project_id = :p")
                        .param("p", id).query().listOfRows());
    }

    private long defaultCount(String project) {
        return jdbc.sql("SELECT COUNT(*) FROM workflow_statuses WHERE project_id = :p AND is_default = 1")
                .param("p", UUID.fromString(project)).query(Long.class).single();
    }

    private long auditRows(String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE target_id = :t")
                .param("t", UUID.fromString(targetId)).query(Long.class).single();
    }
}
