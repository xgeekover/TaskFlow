package com.taskflow.wiki.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.WikiViews.WikiTrashEntryView;
import com.taskflow.wiki.application.WikiViews.WikiUserView;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code wiki_pages} JDBC 어댑터 (스키마 명세 §2.35, V10 — 이 테이블의 유일한 쓰기 경로). 만든 사람·바꾼 사람 이름은 {@code users} 를 읽기 전용으로
 * 조인한다(댓글 작성자와 같은 방식 — R1). 제목·본문은 바인딩 값으로만 보낸다 — SQL 문자열·예외 메시지에 넣지 않는다.
 *
 * <ul>
 *   <li>목록: 워크스페이스의 살아 있는 페이지 전부를 SQL 한 문장으로(2,000 페이지에서도 N+1 없음 — NFR-227). 정렬은 부모 → {@code position} →
 *       {@code id} — MariaDB 는 오름차순에서 NULL 을 먼저 두므로 루트가 먼저다.</li>
 *   <li>구조 잠금: 살아 있는 페이지 행을 {@code FOR UPDATE} 로 한 문장에 — 호출자가 워크스페이스 행을 먼저 잠근다(ADR-013 §3.3).</li>
 *   <li>다시 매기기: 바뀐 행만 {@code CASE} 한 문장으로(묶음 {@value #POSITION_CHUNK}행씩) — 형제 2,000 을 한 칸씩 밀어도 문장 수가 작다.</li>
 *   <li>휴지통(W5): 묶음 = 같은 {@code trash_root_id}. 보내기·되돌리기·층마다 지우기는 ID 목록 한 문장씩({@value #ID_CHUNK}개씩). 바뀐 행 수가
 *       잠근 행 수와 다르면 {@link IllegalStateException} — 트랜잭션이 롤백된다(잠금 아래에서는 일어나지 않아야 한다).</li>
 * </ul>
 */
@Repository
public class JdbcWikiPageRepository implements WikiPageRepository {

    /** 다시 매기기 한 문장에 넣는 행 수 — 바인딩 자리 3 × 500 은 MariaDB 의 65,535 자리 한도보다 훨씬 작다. */
    static final int POSITION_CHUNK = 500;

    /** ID 목록 한 문장에 넣는 ID 수(휴지통 보내기·층 삭제·다른 묶음 떼기). 2,000 페이지면 많아야 두 문장. */
    static final int ID_CHUNK = 1_000;

    private static final String TRASH_ENTRY_SELECT = """
            SELECT r.id, r.workspace_id, r.title, r.deleted_at, r.deleted_by, du.display_name AS deleted_by_name,
                   (SELECT COUNT(*) FROM wiki_pages m WHERE m.workspace_id = r.workspace_id AND m.trash_root_id = r.id) AS page_count
              FROM wiki_pages r
              JOIN users du ON du.id = r.deleted_by
            """;

    private static final String PAGE_COLUMNS = """
            p.id, p.workspace_id, p.parent_id, p.position, p.title, p.created_by, p.created_at, p.updated_by, p.updated_at,
            p.version, p.deleted_at, p.deleted_by, p.trash_root_id""";

    private static final String SUMMARY_SELECT = """
            SELECT p.id, p.workspace_id, p.parent_id, p.position, p.title, p.created_by, cu.display_name AS created_by_name,
                   p.created_at, p.updated_by, uu.display_name AS updated_by_name, p.updated_at, p.version
              FROM wiki_pages p
              JOIN users cu ON cu.id = p.created_by
              JOIN users uu ON uu.id = p.updated_by
            """;

    private static final String DETAIL_SELECT = """
            SELECT p.id, p.workspace_id, p.parent_id, p.position, p.title, p.created_by, cu.display_name AS created_by_name,
                   p.created_at, p.updated_by, uu.display_name AS updated_by_name, p.updated_at, p.version, p.content
              FROM wiki_pages p
              JOIN users cu ON cu.id = p.created_by
              JOIN users uu ON uu.id = p.updated_by
            """;

    private final JdbcClient jdbc;

    public JdbcWikiPageRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<WikiPage> findLive(UUID pageId) {
        return jdbc.sql("SELECT " + PAGE_COLUMNS + " FROM wiki_pages p WHERE p.id = :id AND p.deleted_at IS NULL")
                .param("id", pageId)
                .query((rs, rowNum) -> mapPage(rs))
                .optional();
    }

    @Override
    public Optional<WikiPage> lockLive(UUID pageId) {
        return jdbc.sql("SELECT " + PAGE_COLUMNS + " FROM wiki_pages p WHERE p.id = :id AND p.deleted_at IS NULL FOR UPDATE")
                .param("id", pageId)
                .query((rs, rowNum) -> mapPage(rs))
                .optional();
    }

    @Override
    public Optional<WikiPageSummaryView> findLiveSummary(UUID pageId) {
        return jdbc.sql(SUMMARY_SELECT + " WHERE p.id = :id AND p.deleted_at IS NULL")
                .param("id", pageId)
                .query((rs, rowNum) -> mapSummary(rs))
                .optional();
    }

    @Override
    public Optional<WikiPageDetailView> findLiveDetail(UUID pageId) {
        return jdbc.sql(DETAIL_SELECT + " WHERE p.id = :id AND p.deleted_at IS NULL")
                .param("id", pageId)
                .query((rs, rowNum) -> new WikiPageDetailView(mapSummary(rs), rs.getString("content")))
                .optional();
    }

    @Override
    public OptionalLong findLiveVersion(UUID pageId) {
        return jdbc.sql("SELECT version FROM wiki_pages WHERE id = :id AND deleted_at IS NULL")
                .param("id", pageId)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public List<WikiPageSummaryView> listLive(UUID workspaceId) {
        return jdbc.sql(SUMMARY_SELECT + """
                 WHERE p.workspace_id = :workspaceId AND p.deleted_at IS NULL
                 ORDER BY p.parent_id, p.position, p.id
                """)
                .param("workspaceId", workspaceId)
                .query((rs, rowNum) -> mapSummary(rs))
                .list();
    }

    @Override
    public List<TreeNode> lockLiveTree(UUID workspaceId) {
        return jdbc.sql("""
                SELECT id, parent_id, position, version
                  FROM wiki_pages
                 WHERE workspace_id = :workspaceId AND deleted_at IS NULL
                 ORDER BY parent_id, position, id
                   FOR UPDATE
                """)
                .param("workspaceId", workspaceId)
                .query((rs, rowNum) -> new TreeNode(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_id"),
                        rs.getInt("position"), rs.getLong("version")))
                .list();
    }

    @Override
    public int countAll(UUID workspaceId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :workspaceId")
                .param("workspaceId", workspaceId)
                .query(Integer.class)
                .single();
    }

    @Override
    public void insert(WikiPage page, String content) {
        jdbc.sql("""
                INSERT INTO wiki_pages (id, workspace_id, parent_id, position, title, content, content_schema, created_by,
                                        updated_by, deleted_at, deleted_by, trash_root_id, version, created_at, updated_at)
                VALUES (:id, :workspaceId, :parentId, :position, :title, :content, 1, :createdBy, :updatedBy, NULL, NULL, NULL,
                        :version, :createdAt, :updatedAt)
                """)
                .param("id", page.id())
                .param("workspaceId", page.workspaceId())
                .param("parentId", page.parentId())
                .param("position", page.position())
                .param("title", page.title())
                .param("content", content)
                .param("createdBy", page.createdBy())
                .param("updatedBy", page.updatedBy())
                .param("version", page.version())
                .param("createdAt", JdbcValues.utc(page.createdAt()))
                .param("updatedAt", JdbcValues.utc(page.updatedAt()))
                .update();
    }

    @Override
    public void updatePositions(UUID workspaceId, Map<UUID, Integer> positions) {
        List<Map.Entry<UUID, Integer>> entries = new ArrayList<>(positions.entrySet());
        for (int from = 0; from < entries.size(); from += POSITION_CHUNK) {
            List<Map.Entry<UUID, Integer>> chunk = entries.subList(from, Math.min(from + POSITION_CHUNK, entries.size()));
            StringBuilder sql = new StringBuilder("UPDATE wiki_pages SET position = CASE id");
            for (int i = 0; i < chunk.size(); i++) {
                sql.append(" WHEN :id").append(i).append(" THEN :position").append(i);
            }
            sql.append(" END WHERE workspace_id = :workspaceId AND id IN (:ids)");
            JdbcClient.StatementSpec statement = jdbc.sql(sql.toString()).param("workspaceId", workspaceId);
            List<UUID> ids = new ArrayList<>(chunk.size());
            for (int i = 0; i < chunk.size(); i++) {
                statement = statement.param("id" + i, chunk.get(i).getKey()).param("position" + i, chunk.get(i).getValue());
                ids.add(chunk.get(i).getKey());
            }
            int updated = statement.param("ids", ids).update();
            if (updated != chunk.size()) {
                throw new IllegalStateException("다시 매긴 행 수가 다르다: " + updated + " ≠ " + chunk.size());
            }
        }
    }

    @Override
    public void updateParentAndPosition(UUID pageId, UUID parentId, int position) {
        int updated = jdbc.sql("""
                UPDATE wiki_pages SET parent_id = :parentId, position = :position
                 WHERE id = :id AND deleted_at IS NULL
                """)
                .param("parentId", parentId)
                .param("position", position)
                .param("id", pageId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("잠근 페이지를 옮기지 못했다: " + pageId);
        }
    }

    @Override
    public boolean rename(WikiPage renamed, long expectedVersion) {
        return jdbc.sql("""
                UPDATE wiki_pages
                   SET title = :title, updated_by = :updatedBy, updated_at = :updatedAt, version = version + 1
                 WHERE id = :id AND version = :version AND deleted_at IS NULL
                """)
                .param("title", renamed.title())
                .param("updatedBy", renamed.updatedBy())
                .param("updatedAt", JdbcValues.utc(renamed.updatedAt()))
                .param("id", renamed.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public Optional<String> findLiveContent(UUID pageId) {
        return jdbc.sql("SELECT content FROM wiki_pages WHERE id = :id AND deleted_at IS NULL")
                .param("id", pageId)
                .query(String.class)
                .optional();
    }

    @Override
    public boolean replaceContent(UUID pageId, long expectedVersion, String canonicalDoc, UUID updatedBy, Instant updatedAt) {
        return jdbc.sql("""
                UPDATE wiki_pages
                   SET content = :content, updated_by = :updatedBy, updated_at = :updatedAt, version = version + 1
                 WHERE id = :id AND version = :version AND deleted_at IS NULL
                """)
                .param("content", canonicalDoc)
                .param("updatedBy", updatedBy)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", pageId)
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public Optional<WikiPage> findTrashRoot(UUID pageId) {
        return jdbc.sql("SELECT " + PAGE_COLUMNS + " FROM wiki_pages p WHERE p.id = :id AND p.trash_root_id = p.id")
                .param("id", pageId)
                .query((rs, rowNum) -> mapPage(rs))
                .optional();
    }

    @Override
    public Optional<WikiTrashEntryView> findTrashEntry(UUID rootId) {
        return jdbc.sql(TRASH_ENTRY_SELECT + " WHERE r.id = :id AND r.trash_root_id = r.id")
                .param("id", rootId)
                .query((rs, rowNum) -> mapTrashEntry(rs))
                .optional();
    }

    @Override
    public List<WikiTrashEntryView> listTrash(UUID workspaceId) {
        return jdbc.sql(TRASH_ENTRY_SELECT + """
                 WHERE r.workspace_id = :workspaceId AND r.trash_root_id = r.id
                 ORDER BY r.deleted_at DESC, r.id DESC
                """)
                .param("workspaceId", workspaceId)
                .query((rs, rowNum) -> mapTrashEntry(rs))
                .list();
    }

    @Override
    public List<BundleMember> lockBundle(UUID workspaceId, UUID rootId) {
        return jdbc.sql("""
                SELECT id, parent_id
                  FROM wiki_pages
                 WHERE workspace_id = :workspaceId AND trash_root_id = :rootId
                 ORDER BY id
                   FOR UPDATE
                """)
                .param("workspaceId", workspaceId)
                .param("rootId", rootId)
                .query((rs, rowNum) -> new BundleMember(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "parent_id")))
                .list();
    }

    @Override
    public void trash(UUID workspaceId, UUID rootId, List<UUID> pageIds, UUID actorId, Instant deletedAt) {
        for (List<UUID> chunk : chunks(pageIds)) {
            int updated = jdbc.sql("""
                    UPDATE wiki_pages SET deleted_at = :deletedAt, deleted_by = :deletedBy, trash_root_id = :rootId
                     WHERE workspace_id = :workspaceId AND deleted_at IS NULL AND id IN (:ids)
                    """)
                    .param("deletedAt", JdbcValues.utc(deletedAt))
                    .param("deletedBy", actorId)
                    .param("rootId", rootId)
                    .param("workspaceId", workspaceId)
                    .param("ids", chunk)
                    .update();
            requireCount("휴지통으로 보낸", updated, chunk.size());
        }
    }

    @Override
    public void restore(UUID workspaceId, UUID rootId, UUID parentId, int position, int pageCount) {
        int placed = jdbc.sql("""
                UPDATE wiki_pages SET parent_id = :parentId, position = :position
                 WHERE id = :rootId AND workspace_id = :workspaceId AND trash_root_id = :rootId
                """)
                .param("parentId", parentId)
                .param("position", position)
                .param("rootId", rootId)
                .param("workspaceId", workspaceId)
                .update();
        requireCount("복원 자리에 둔 뿌리", placed, 1);
        int restored = jdbc.sql("""
                UPDATE wiki_pages SET deleted_at = NULL, deleted_by = NULL, trash_root_id = NULL
                 WHERE workspace_id = :workspaceId AND trash_root_id = :rootId
                """)
                .param("workspaceId", workspaceId)
                .param("rootId", rootId)
                .update();
        requireCount("되돌린", restored, pageCount);
    }

    @Override
    public int detachOtherBundles(UUID workspaceId, UUID rootId, List<UUID> purgedPageIds) {
        int detached = 0;
        for (List<UUID> chunk : chunks(purgedPageIds)) {
            detached += jdbc.sql("""
                    UPDATE wiki_pages SET parent_id = NULL
                     WHERE workspace_id = :workspaceId AND parent_id IN (:ids) AND trash_root_id = id AND id <> :rootId
                    """)
                    .param("workspaceId", workspaceId)
                    .param("ids", chunk)
                    .param("rootId", rootId)
                    .update();
        }
        return detached;
    }

    @Override
    public void deleteBundlePages(UUID workspaceId, UUID rootId, List<UUID> pageIds) {
        for (List<UUID> chunk : chunks(pageIds)) {
            int deleted = jdbc.sql("""
                    DELETE FROM wiki_pages
                     WHERE workspace_id = :workspaceId AND trash_root_id = :rootId AND id <> :rootId AND id IN (:ids)
                    """)
                    .param("workspaceId", workspaceId)
                    .param("rootId", rootId)
                    .param("ids", chunk)
                    .update();
            requireCount("영구 삭제한", deleted, chunk.size());
        }
    }

    @Override
    public void deleteTrashRoot(UUID workspaceId, UUID rootId) {
        int cleared = jdbc.sql("""
                UPDATE wiki_pages SET deleted_at = NULL, deleted_by = NULL, trash_root_id = NULL
                 WHERE id = :rootId AND workspace_id = :workspaceId AND trash_root_id = :rootId
                """)
                .param("rootId", rootId)
                .param("workspaceId", workspaceId)
                .update();
        requireCount("휴지통 표시를 비운 뿌리", cleared, 1);
        int deleted = jdbc.sql("DELETE FROM wiki_pages WHERE id = :rootId AND workspace_id = :workspaceId")
                .param("rootId", rootId)
                .param("workspaceId", workspaceId)
                .update();
        requireCount("영구 삭제한 뿌리", deleted, 1);
    }

    private static List<List<UUID>> chunks(List<UUID> ids) {
        List<List<UUID>> chunks = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += ID_CHUNK) {
            chunks.add(ids.subList(from, Math.min(from + ID_CHUNK, ids.size())));
        }
        return chunks;
    }

    private static void requireCount(String what, int actual, int expected) {
        if (actual != expected) {
            throw new IllegalStateException(what + " 행 수가 다르다: " + actual + " ≠ " + expected);
        }
    }

    private static WikiTrashEntryView mapTrashEntry(ResultSet rs) throws SQLException {
        return new WikiTrashEntryView(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"), rs.getString("title"),
                JdbcValues.getInstant(rs, "deleted_at"),
                new WikiUserView(JdbcValues.getUuid(rs, "deleted_by"), rs.getString("deleted_by_name")),
                rs.getInt("page_count"));
    }

    private static WikiPage mapPage(ResultSet rs) throws SQLException {
        return new WikiPage(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                JdbcValues.getUuid(rs, "parent_id"), rs.getInt("position"), rs.getString("title"),
                JdbcValues.getUuid(rs, "created_by"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getUuid(rs, "updated_by"), JdbcValues.getInstant(rs, "updated_at"), rs.getLong("version"),
                JdbcValues.getInstant(rs, "deleted_at"), JdbcValues.getUuid(rs, "deleted_by"),
                JdbcValues.getUuid(rs, "trash_root_id"));
    }

    private static WikiPageSummaryView mapSummary(ResultSet rs) throws SQLException {
        return new WikiPageSummaryView(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                JdbcValues.getUuid(rs, "parent_id"), rs.getInt("position"), rs.getString("title"),
                new WikiUserView(JdbcValues.getUuid(rs, "created_by"), rs.getString("created_by_name")),
                JdbcValues.getInstant(rs, "created_at"),
                new WikiUserView(JdbcValues.getUuid(rs, "updated_by"), rs.getString("updated_by_name")),
                JdbcValues.getInstant(rs, "updated_at"), rs.getLong("version"));
    }
}
