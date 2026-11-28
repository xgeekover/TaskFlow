package com.taskflow.attachment.infrastructure.persistence;

import com.taskflow.attachment.application.port.WikiFileRepository;
import com.taskflow.attachment.domain.WikiFile;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code wiki_files} JDBC 어댑터 (ADR-013 §3.8). W6 의 최소 읽기 어댑터를 W7 이 업로드·목록·삭제·영구 삭제로 넓혔다. 페이지별 조회는
 * {@code ix_wiki_files__workspace_id_page_id_created_at} 를 탄다.
 */
@Repository
public class JdbcWikiFileRepository implements WikiFileRepository {

    /** {@code IN} 목록 하나의 최대 ID 수 — 본문 하나가 노드 100,000 까지라 묶어서 묻는다. 영구 삭제의 페이지 묶음(최대 2,000)도 같다. */
    static final int LOOKUP_CHUNK = 500;

    private static final String COLUMNS = "id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type, "
            + "size_bytes, sha256, deleted_at, deleted_by, created_at";

    private final JdbcClient jdbc;

    public JdbcWikiFileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<UUID, UUID> workspaceOf(Collection<UUID> fileIds) {
        List<UUID> ids = new ArrayList<>(fileIds);
        Map<UUID, UUID> owners = new HashMap<>();
        for (int from = 0; from < ids.size(); from += LOOKUP_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(ids.size(), from + LOOKUP_CHUNK));
            jdbc.sql("SELECT id, workspace_id FROM wiki_files WHERE id IN (:ids)")
                    .param("ids", chunk)
                    .query((rs, rowNum) -> Map.entry(rs.getObject("id", UUID.class), rs.getObject("workspace_id", UUID.class)))
                    .list()
                    .forEach(owner -> owners.put(owner.getKey(), owner.getValue()));
        }
        return owners;
    }

    @Override
    public void insert(WikiFile file) {
        jdbc.sql("""
                INSERT INTO wiki_files (id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type,
                                        size_bytes, sha256, deleted_at, deleted_by, created_at)
                VALUES (:id, :workspaceId, :pageId, :uploadedBy, :fileName, :storageKey, :contentType, :sizeBytes, :sha256,
                        :deletedAt, :deletedBy, :createdAt)
                """)
                .param("id", file.id())
                .param("workspaceId", file.workspaceId())
                .param("pageId", file.pageId())
                .param("uploadedBy", file.uploadedBy())
                .param("fileName", file.fileName())
                .param("storageKey", file.storageKey())
                .param("contentType", file.contentType())
                .param("sizeBytes", file.sizeBytes())
                .param("sha256", file.sha256())
                .param("deletedAt", JdbcValues.utc(file.deletedAt()))
                .param("deletedBy", file.deletedBy())
                .param("createdAt", JdbcValues.utc(file.createdAt()))
                .update();
    }

    @Override
    public Optional<WikiFile> findActive(UUID fileId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM wiki_files WHERE id = :id AND deleted_at IS NULL")
                .param("id", fileId)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    @Override
    public List<WikiFile> listActiveByPage(UUID workspaceId, UUID pageId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM wiki_files"
                        + " WHERE workspace_id = :workspaceId AND page_id = :pageId AND deleted_at IS NULL"
                        + " ORDER BY created_at DESC, id DESC")
                .param("workspaceId", workspaceId)
                .param("pageId", pageId)
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    @Override
    public int countActiveByPage(UUID workspaceId, UUID pageId) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files"
                        + " WHERE workspace_id = :workspaceId AND page_id = :pageId AND deleted_at IS NULL")
                .param("workspaceId", workspaceId)
                .param("pageId", pageId)
                .query(Integer.class)
                .single();
    }

    @Override
    public boolean softDelete(UUID fileId, UUID deletedBy, Instant deletedAt) {
        return jdbc.sql("UPDATE wiki_files SET deleted_at = :deletedAt, deleted_by = :deletedBy"
                        + " WHERE id = :id AND deleted_at IS NULL")
                .param("deletedAt", JdbcValues.utc(deletedAt))
                .param("deletedBy", deletedBy)
                .param("id", fileId)
                .update() == 1;
    }

    @Override
    public List<WikiFile> deleteByPages(UUID workspaceId, Collection<UUID> pageIds) {
        List<UUID> pages = List.copyOf(pageIds);
        List<WikiFile> removed = new ArrayList<>();
        for (int from = 0; from < pages.size(); from += LOOKUP_CHUNK) {
            List<UUID> chunk = pages.subList(from, Math.min(pages.size(), from + LOOKUP_CHUNK));
            List<WikiFile> locked = jdbc.sql("SELECT " + COLUMNS + " FROM wiki_files"
                            + " WHERE workspace_id = :workspaceId AND page_id IN (:pageIds) ORDER BY id FOR UPDATE")
                    .param("workspaceId", workspaceId)
                    .param("pageIds", chunk)
                    .query((rs, rowNum) -> map(rs))
                    .list();
            if (locked.isEmpty()) {
                continue;
            }
            int deleted = jdbc.sql("DELETE FROM wiki_files WHERE workspace_id = :workspaceId AND page_id IN (:pageIds)")
                    .param("workspaceId", workspaceId)
                    .param("pageIds", chunk)
                    .update();
            if (deleted != locked.size()) {
                throw new IllegalStateException("잠근 위키 파일의 삭제 수가 다르다: " + deleted + " / " + locked.size());
            }
            removed.addAll(locked);
        }
        return removed;
    }

    private static WikiFile map(ResultSet rs) throws SQLException {
        return new WikiFile(JdbcValues.getUuid(rs, "id"), JdbcValues.getUuid(rs, "workspace_id"),
                JdbcValues.getUuid(rs, "page_id"), JdbcValues.getUuid(rs, "uploaded_by"), rs.getString("file_name"),
                rs.getString("storage_key"), rs.getString("content_type"), rs.getLong("size_bytes"),
                rs.getBytes("sha256"), JdbcValues.getInstant(rs, "deleted_at"), JdbcValues.getUuid(rs, "deleted_by"),
                JdbcValues.getInstant(rs, "created_at"));
    }
}
