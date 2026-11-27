package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.purge;
import static com.taskflow.support.api.WikiApi.restore;
import static com.taskflow.support.api.WikiApi.trash;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 위키 휴지통의 원자성 (카드 W5, 테스트 전략 E-17·V-09 — {@link FailureTrigger}; W5 리뷰 R2 를 카드 W6 에서 고침). 보내기·복원·영구 삭제는 여러 행·여러
 * 문장을 바꾸는 한 트랜잭션이다. 테스트마다 <b>앞 문장이 실제로 무언가를 바꾼 뒤</b> 마지막 문장이 실패하게 해 여러 문장이 함께 롤백되는 것을 본다:
 * <ul>
 *   <li>보내기 — 묶음의 가장 깊은 페이지 표시가 실패: 앞서 표시한 뿌리·자식과 뒤 형제의 다시 매기기가 롤백.</li>
 *   <li>보내기 — 감사 행 INSERT 가 실패: 뒤에 살아 있는 형제가 있어 다시 매기기와 묶음 표시가 모두 실행된 뒤다 — 모두 롤백.</li>
 *   <li>복원 — 감사 행 INSERT 가 실패: 원래 부모에 그사이 다른 자식이 생겨 뿌리의 자리가 실제로 바뀌고(0 → 1) 묶음 전체의 휴지통 표시를 비운 뒤다
 *       — 모두 롤백.</li>
 *   <li>영구 삭제 — 뿌리 DELETE 가 실패: 다른 묶음 떼기·잎 삭제·뿌리 표시 비우기가 롤백.</li>
 * </ul>
 * 응답은 500 {@code INTERNAL_ERROR} + {@code traceId} 뿐(카나리·SQL 비노출)이다. 트리거를 지운 뒤 같은 요청은 성공하고 바뀌어야 할 것이 바뀐다.
 */
class WikiTrashAtomicityIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private RegisteredUser owner;
    private String w;

    @BeforeEach
    void setUp() {
        ProjectWorld world = ProjectWorld.create(new TestApi(mockMvc), "wikiatomic");
        owner = world.owner1();
        w = ProjectWorld.createWorkspace(owner, "위키 원자성");
    }

    @Test
    void aFailingLastPageRollsBackTheWholeTrash() {
        String first = createPage(owner, w, "첫째");
        String root = createPage(owner, w, "보낼 뿌리");
        String child = createPage(owner, w, "자식", root, null);
        String leaf = createPage(owner, w, "잎", child, null);
        String last = createPage(owner, w, "마지막 형제");
        Map<String, Object> before = snapshot();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE UPDATE", "wiki_pages",
                "NEW.id = '" + leaf + "' AND NEW.deleted_at IS NOT NULL")) {
            trigger.assertConcealedFailure(trash(owner, root, 0));
        }
        assertThat(snapshot()).as("휴지통 표시·형제 다시 매기기 모두 롤백").isEqualTo(before);
        assertThat(audits("WIKI_PAGE_TRASHED", root)).isZero();
        trash(owner, root, 0).expectStatus(200);
        assertThat(position(last)).isEqualTo(1);
        assertThat(first).isNotBlank();
    }

    @Test
    void aFailingAuditRowRollsBackTheTrash() {
        String root = createPage(owner, w, "감사 실패");
        createPage(owner, w, "감사 실패 자식", root, null);
        String after = createPage(owner, w, "뒤 형제");
        assertThat(position(after)).isEqualTo(1);
        Map<String, Object> before = snapshot();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.event_type = 'WIKI_PAGE_TRASHED' AND NEW.target_id = '" + root + "'")) {
            trigger.assertConcealedFailure(trash(owner, root, 0));
        }
        assertThat(snapshot()).as("감사 행이 실패하면 묶음 표시·형제 다시 매기기도 없다(같은 트랜잭션 — AuditLogService.record MANDATORY)")
                .isEqualTo(before);
        trash(owner, root, 0).expectStatus(200);
        assertThat(position(after)).as("성공한 보내기는 뒤 형제를 다시 매긴다 — 실패한 요청에서도 이 문장이 실행됐었다").isZero();
        assertThat(audits("WIKI_PAGE_TRASHED", root)).isEqualTo(1);
    }

    @Test
    void aFailingRestoreAuditRollsBackThePlacementAndTheBundle() {
        String parent = createPage(owner, w, "원래 부모");
        String root = createPage(owner, w, "복원 뿌리", parent, null);
        createPage(owner, w, "복원 잎", root, null);
        trash(owner, root, 0).expectStatus(200);
        String sibling = createPage(owner, w, "그사이 생긴 자식", parent, null);
        assertThat(position(sibling)).isZero();
        assertThat(position(root)).isZero();
        Map<String, Object> before = snapshot();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE INSERT", "audit_logs",
                "NEW.event_type = 'WIKI_PAGE_RESTORED' AND NEW.target_id = '" + root + "'")) {
            trigger.assertConcealedFailure(restore(owner, root));
        }
        assertThat(snapshot()).as("뿌리 자리(0 → 1)·묶음 전체의 휴지통 표시 비우기 모두 롤백").isEqualTo(before);
        assertThat(audits("WIKI_PAGE_RESTORED", root)).isZero();
        restore(owner, root).expectStatus(200);
        assertThat(position(root)).as("성공한 복원은 원래 부모의 맨 뒤 — 실패한 요청에서도 자리가 실제로 바뀌었었다").isEqualTo(1);
        assertThat(audits("WIKI_PAGE_RESTORED", root)).isEqualTo(1);
    }

    @Test
    void aFailingRootDeleteRollsBackTheWholePurge() {
        String root = createPage(owner, w, "영구 삭제 뿌리");
        String child = createPage(owner, w, "영구 삭제 자식", root, null);
        createPage(owner, w, "영구 삭제 손자", child, null);
        String other = createPage(owner, w, "다른 묶음", child, null);
        trash(owner, other, 0).expectStatus(200);
        trash(owner, root, 0).expectStatus(200);
        Map<String, Object> before = snapshot();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE DELETE", "wiki_pages", "OLD.id = '" + root + "'")) {
            trigger.assertConcealedFailure(purge(owner, root));
        }
        assertThat(snapshot()).as("잎 삭제·다른 묶음 떼기·뿌리 표시 비우기 모두 롤백").isEqualTo(before);
        assertThat(audits("WIKI_PAGE_PURGED", root)).isZero();
        purge(owner, root).expectStatus(204);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :w").param("w", UUID.fromString(w))
                .query(Integer.class).single()).as("다른 묶음만 남는다").isEqualTo(1);
    }

    /** 워크스페이스의 모든 페이지 행(구조·휴지통 컬럼·version) — 비교용. */
    private Map<String, Object> snapshot() {
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT CAST(id AS CHAR) AS id, CAST(parent_id AS CHAR) AS parent_id, position, version,
                       CAST(deleted_at AS CHAR) AS deleted_at, CAST(deleted_by AS CHAR) AS deleted_by,
                       CAST(trash_root_id AS CHAR) AS trash_root_id
                  FROM wiki_pages WHERE workspace_id = :w ORDER BY id
                """).param("w", UUID.fromString(w)).query().listOfRows();
        return Map.of("rows", rows);
    }

    private int position(String pageId) {
        return jdbc.sql("SELECT position FROM wiki_pages WHERE id = :id").param("id", UUID.fromString(pageId)).query(Integer.class)
                .single();
    }

    private int audits(String eventType, String targetId) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_logs WHERE event_type = :type AND target_id = :target")
                .param("type", eventType).param("target", UUID.fromString(targetId)).query(Integer.class).single();
    }
}
