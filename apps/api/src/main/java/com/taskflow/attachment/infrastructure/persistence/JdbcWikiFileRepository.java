package com.taskflow.attachment.infrastructure.persistence;

import com.taskflow.attachment.application.port.WikiFileRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@code wiki_files} JDBC 어댑터 — 카드 W6 의 최소 읽기 어댑터(ADR-013 §3.8). 카드 W7 이 업로드·목록·삭제·영구 삭제로 넓힌다.
 */
@Repository
public class JdbcWikiFileRepository implements WikiFileRepository {

    /** {@code IN} 목록 하나의 최대 ID 수 — 본문 하나가 노드 100,000 까지라 묶어서 묻는다. */
    static final int LOOKUP_CHUNK = 500;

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
}
