package com.taskflow.wiki.infrastructure.persistence;

import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.WikiViews.WikiUserView;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import java.sql.ResultSet;
import java.sql.SQLException;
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
 * </ul>
 */
@Repository
public class JdbcWikiPageRepository implements WikiPageRepository {

    /** 다시 매기기 한 문장에 넣는 행 수 — 바인딩 자리 3 × 500 은 MariaDB 의 65,535 자리 한도보다 훨씬 작다. */
    static final int POSITION_CHUNK = 500;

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
