package com.taskflow.security;

import static com.taskflow.support.api.ProjectWorld.addProjectMember;
import static com.taskflow.support.api.ProjectWorld.addTeamMember;
import static com.taskflow.support.api.ProjectWorld.addWorkspaceMember;
import static com.taskflow.support.api.ProjectWorld.createProject;
import static com.taskflow.support.api.ProjectWorld.createTeam;
import static com.taskflow.support.api.ProjectWorld.createWorkspace;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.Client;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.support.contract.ContractValidator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.springframework.http.HttpMethod;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * P3-T05 보안 매트릭스(테스트 전략 §6)의 공용 기준 데이터 — <b>실제 API 로</b> 만든다(롤백 없음, 실행마다 고유 데이터 — DI-1).
 *
 * <ul>
 *   <li>{@code W1}(TEAM): {@code owner}=OWNER, {@code admin}=ADMIN, {@code manager}·{@code member}·{@code viewer}·
 *       {@code nonMember}·{@code spare}=MEMBER. 팀 {@code team}(구성원 {@code spare}).</li>
 *   <li>{@code W2}(TEAM): {@code outsider}=OWNER — W1 의 아무것에도 속하지 않는다. W2 의 팀·프로젝트·Task·상태는 "남의 엔터티"
 *       참조(가설 6)에 쓴다.</li>
 *   <li>공유 프로젝트 {@code project}(W1): {@code manager} 가 만들었다(소유자 + 명시적 MANAGER), {@code member}=MEMBER,
 *       {@code viewer}=VIEWER. {@code owner}·{@code admin} 은 구성원 행이 없는 암묵적 MANAGER(D-013), {@code nonMember} 는
 *       같은 워크스페이스의 비구성원(§6.1 NONMEM).</li>
 * </ul>
 * 매트릭스 셀은 이 데이터를 <b>읽기만</b> 하거나 셀마다 새 프로젝트·Task·팀을 만들어 쓴다 — 공유 행위자의 역할·멤버십은 바꾸지 않는다
 * (셀 순서와 무관하게 같은 결과).
 */
final class SecurityWorld {

    /** 테스트 전략 §6.1 의 행위자(+ 각주 ¹ 의 참여자 VIEWER). */
    enum Actor {
        ANON,
        OTHER,
        NONMEM,
        VIEWER,
        /** 대상 Task 의 참여자로 등록된 VIEWER — 참여는 권한을 주지 않는다(D-020, §6.2 각주 ¹). */
        PARTICIPANT_VIEWER,
        MEMBER,
        MANAGER,
        /** 워크스페이스 ADMIN, 프로젝트 구성원 행 없음 — 암묵적 MANAGER(D-013). */
        WS_ADMIN,
        /** 워크스페이스 OWNER, 프로젝트 구성원 행 없음 — 암묵적 MANAGER(D-013). */
        WS_OWNER
    }

    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final Pattern INTERNALS = Pattern.compile(
            "(?i)exception|sqlstate|jdbc|deadlock|stack ?trace|\\bat (com|org|java)\\.|com\\.taskflow|org\\.springframework"
                    + "|org\\.mariadb|select .* from|insert into|update .* set");

    final TestApi api;
    final String tag;
    final RegisteredUser owner;
    final RegisteredUser admin;
    final RegisteredUser manager;
    final RegisteredUser member;
    final RegisteredUser viewer;
    final RegisteredUser nonMember;
    final RegisteredUser spare;
    final RegisteredUser outsider;
    final String w1;
    final String w2;
    final String team;
    final String project;
    final String projectName;
    final String outsiderTeam;
    final String outsiderProject;
    final String outsiderTask;

    private SecurityWorld(TestApi api, String tag) {
        this.api = api;
        this.tag = tag;
        owner = api.register(tag + "-owner", "ko", tag + " 소유자");
        admin = api.register(tag + "-admin", "ko", tag + " 관리자");
        manager = api.register(tag + "-manager", "ko", tag + " 매니저");
        member = api.register(tag + "-member", "ko", tag + " 멤버");
        viewer = api.register(tag + "-viewer", "ko", tag + " 뷰어");
        nonMember = api.register(tag + "-nonmember", "ko", tag + " 비구성원");
        spare = api.register(tag + "-spare", "ko", tag + " 예비");
        outsider = api.register(tag + "-outsider", "ko", tag + " 외부인");
        w1 = createWorkspace(owner, tag + " W1");
        addWorkspaceMember(owner, w1, admin, "ADMIN");
        for (RegisteredUser user : List.of(manager, member, viewer, nonMember, spare)) {
            addWorkspaceMember(owner, w1, user, "MEMBER");
        }
        team = createTeam(owner, w1, tag + " 팀");
        addTeamMember(owner, team, spare);
        projectName = uniqueName("공유");
        project = freshProject(projectName, false);

        w2 = createWorkspace(outsider, tag + " W2");
        outsiderTeam = createTeam(outsider, w2, tag + " 외부 팀");
        outsiderProject = createProject(outsider, w2, uniqueName("외부"));
        outsiderTask = TaskApi.createTask(outsider, outsiderProject, "외부 Task");
    }

    static SecurityWorld create(TestApi api, String tag) {
        return new SecurityWorld(api, tag);
    }

    /** 실행마다 고유한 이름(목록의 {@code q} 로 정확히 한 건을 집는다 — 100자 이하). */
    String uniqueName(String label) {
        return tag + " " + label + " " + SEQUENCE.incrementAndGet() + "-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** W1 의 새 프로젝트 — {@code manager} 소유, member=MEMBER·viewer=VIEWER(+ 선택: spare=MEMBER). */
    String freshProject(String name, boolean withSpare) {
        String id = createProject(manager, w1, name);
        addProjectMember(manager, id, member, "MEMBER");
        addProjectMember(manager, id, viewer, "VIEWER");
        if (withSpare) {
            addProjectMember(manager, id, spare, "MEMBER");
        }
        return id;
    }

    /** 행위자의 사용자(ANON 은 null). */
    RegisteredUser user(Actor actor) {
        return switch (actor) {
            case ANON -> null;
            case OTHER -> outsider;
            case NONMEM -> nonMember;
            case VIEWER, PARTICIPANT_VIEWER -> viewer;
            case MEMBER -> member;
            case MANAGER -> manager;
            case WS_ADMIN -> admin;
            case WS_OWNER -> owner;
        };
    }

    /** 행위자의 브라우저 — ANON 은 매번 새 익명 브라우저(유효한 CSRF 토큰은 가진다 — §6.1). */
    Client client(Actor actor) {
        RegisteredUser user = user(actor);
        return user == null ? api.anonymous() : user.browser();
    }

    /** 행위자의 사용자 ID — ANON 은 경로에 넣을 아무 실재 사용자(spare). */
    UUID idOf(Actor actor) {
        RegisteredUser user = user(actor);
        return user == null ? spare.id() : user.id();
    }

    /** 프로젝트 구성원 행의 version(없으면 0 — 구성원이 아닌 행위자의 요청에 넣는 값). */
    long memberVersion(String projectId, UUID userId, org.springframework.jdbc.core.simple.JdbcClient jdbc) {
        return jdbc.sql("SELECT version FROM project_members WHERE project_id = :p AND user_id = :u")
                .param("p", UUID.fromString(projectId)).param("u", userId)
                .query(Long.class).optional().orElse(0L);
    }

    // ── 응답 공통 점검 ──────────────────────────────────────────────────────────────

    /** problem 응답에 내부 정보(예외·SQL·스택·패키지 이름)가 없다(D-010, 가설 12). */
    static void assertNoInternals(String label, ApiResponse response) {
        if (response.code() != null) {
            assertThat(INTERNALS.matcher(response.body()).find())
                    .as("%s — problem 응답에 내부 정보 없음: %s", label, response.body()).isFalse();
        }
    }

    /**
     * problem 의 {@code fieldErrors[*].field} — problem 이 아니면(우회가 성공해 2xx 가 온 경우 등) 빈 목록. 단언이 JsonPath 예외가 아니라
     * "기대 위치 ↔ 실제 없음" 으로 실패하게 한다(P4-T05).
     */
    static List<String> fieldErrorPaths(ApiResponse response) {
        return response.code() == null ? List.of() : response.json("$.fieldErrors[*].field");
    }

    /** problem 의 {@code fieldErrors[*].code} — problem 이 아니면 빈 목록({@link #fieldErrorPaths} 와 같은 이유). */
    static List<String> fieldErrorCodes(ApiResponse response) {
        return response.code() == null ? List.of() : response.json("$.fieldErrors[*].code");
    }

    /** 이메일이 계약상 허용되지 않는 응답(UserSummary 만 쓰는 표현)에 이메일이 없다(계약 UserSummary — 가설 12). */
    static void assertNoEmails(String label, ApiResponse response) {
        assertThat(response.body()).as("%s — 이 표현에는 이메일이 없어야 한다", label).doesNotContain("@example.com");
    }

    // ── 계약 대조 ─────────────────────────────────────────────────────────────────

    /** 요청(메서드·경로)이 계약의 어느 오퍼레이션에 닿는가 — 행 이름과 실제 경로가 어긋나는 오타를 잡는다. */
    static String operationIdOf(HttpMethod method, String path) {
        return ContractValidator.shared().operation(method.name(), path)
                .map(ContractValidator.Operation::operationId)
                .orElseThrow(() -> new AssertionError("계약에 없는 요청: " + method + " " + path));
    }

    /**
     * 계약에서 {@code x-taskflow-status: implemented} 이고 {@code x-taskflow-phase} 가 {@code phase} 인 오퍼레이션 중
     * 태그가 {@code tags} 에 있는 것의 operationId — 매트릭스가 그 단계의 오퍼레이션을 빠짐없이 덮는지 보는 가드.
     */
    static Set<String> implementedOperations(int phase, Set<String> tags) {
        Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml"))
                .toAbsolutePath().normalize();
        JsonNode root;
        try {
            root = YAMLMapper.builder().build().readTree(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> ids = new TreeSet<>();
        for (Iterator<Map.Entry<String, JsonNode>> paths = root.path("paths").properties().iterator(); paths.hasNext();) {
            JsonNode item = paths.next().getValue();
            for (Iterator<Map.Entry<String, JsonNode>> ops = item.properties().iterator(); ops.hasNext();) {
                JsonNode operation = ops.next().getValue();
                if (!operation.has("operationId")) {
                    continue;
                }
                boolean implemented = "implemented".equals(operation.path("x-taskflow-status").asString(""));
                boolean inPhase = operation.path("x-taskflow-phase").asInt(-1) == phase;
                boolean tagged = false;
                for (JsonNode tagNode : operation.path("tags")) {
                    tagged |= tags.contains(tagNode.asString(""));
                }
                if (implemented && inPhase && tagged) {
                    ids.add(operation.path("operationId").asString());
                }
            }
        }
        return ids;
    }
}
