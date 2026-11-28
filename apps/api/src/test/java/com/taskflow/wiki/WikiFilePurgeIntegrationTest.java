package com.taskflow.wiki;

import static com.taskflow.support.api.WikiApi.createPage;
import static com.taskflow.support.api.WikiApi.purge;
import static com.taskflow.support.api.WikiApi.trash;
import static com.taskflow.support.api.WikiFileApi.delete;
import static com.taskflow.support.api.WikiFileApi.download;
import static com.taskflow.support.api.WikiFileApi.uploadToPage;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.attachment.StorageFiles;
import com.taskflow.support.FailureTrigger;
import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 파일이 있는 휴지통 묶음의 영구 삭제 (AC-367 · AC-W16, 카드 W7, ADR-013 §3.3 ①·⑤, D-078). {@code purgeWikiPage} 는 같은 트랜잭션에서 묶음 페이지의
 * {@code wiki_files} 행을 <b>모두</b>(소프트 삭제된 것 포함) 지운 뒤 페이지를 지우고, 저장 파일은 <b>커밋 뒤</b> 지운다. 마지막 문장(뿌리 페이지
 * DELETE)을 {@link FailureTrigger} 로 실패시키면 앞서 지운 파일 행도 롤백되고 저장 파일도 그대로다 — 파일을 트랜잭션 안에서 지웠다면 롤백 뒤에
 * 살아 있는 행이 파일 없이 남는다(가드). 묶음 밖 페이지의 파일은 어느 쪽이든 그대로다.
 */
class WikiFilePurgeIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private RegisteredUser owner;
    private String w;

    @BeforeEach
    void setUp() {
        owner = ProjectWorld.create(new TestApi(mockMvc), "wikifile-purge").owner1();
        w = ProjectWorld.createWorkspace(owner, "위키 파일 영구 삭제");
    }

    @Test
    @Tag("AC-367")
    void purgingABundleDeletesItsFileRowsAndThenItsStoredFiles() throws IOException {
        Bundle bundle = bundle();
        trash(owner, bundle.root(), 0).expectStatus(200);
        assertThat(rowsOf(bundle.root(), bundle.child())).as("휴지통으로 보내도 파일 행은 그대로").isEqualTo(3);

        purge(owner, bundle.root()).expectStatus(204);

        assertThat(rowsOf(bundle.root(), bundle.child())).as("묶음의 파일 행 — 소프트 삭제된 것까지 모두").isZero();
        assertThat(bundle.keys()).as("커밋 뒤 저장 파일 삭제 — 지우기 실패로 남았던 소프트 삭제 파일도").allSatisfy(
                key -> assertThat(StorageFiles.of(key)).doesNotExist());
        assertThat(rowsOf(bundle.outside())).as("묶음 밖 페이지의 파일 행").isEqualTo(1);
        assertThat(StorageFiles.of(bundle.outsideKey())).exists();
        assertThat(download(owner.browser(), bundle.outsideFile()).expectOk().body()).isEqualTo(Samples.png());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = :w").param("w", UUID.fromString(w))
                .query(Integer.class).single()).as("묶음 밖 페이지만 남는다").isEqualTo(1);
    }

    @Test
    @Tag("AC-367")
    void aFailingPurgeKeepsBothTheFileRowsAndTheStoredFiles() throws IOException {
        Bundle bundle = bundle();
        trash(owner, bundle.root(), 0).expectStatus(200);
        List<String> before = rowSnapshot();

        try (FailureTrigger trigger = FailureTrigger.arm(jdbc, "BEFORE DELETE", "wiki_pages",
                "OLD.id = '" + bundle.root() + "'")) {
            trigger.assertConcealedFailure(purge(owner, bundle.root()));
        }

        assertThat(rowSnapshot()).as("앞서 지운 파일 행도 롤백").isEqualTo(before);
        assertThat(bundle.keys()).as("롤백이면 저장 파일을 지우지 않는다(D-078)").allSatisfy(
                key -> assertThat(StorageFiles.of(key)).exists());

        purge(owner, bundle.root()).expectStatus(204); // 트리거를 지운 뒤 같은 요청은 성공한다
        assertThat(rowsOf(bundle.root(), bundle.child())).isZero();
        assertThat(bundle.keys()).allSatisfy(key -> assertThat(StorageFiles.of(key)).doesNotExist());
        assertThat(StorageFiles.of(bundle.outsideKey())).exists();
    }

    // ── 준비 ──────────────────────────────────────────────────────────────────────

    /**
     * 뿌리(파일 하나)·자식(살아 있는 파일 하나 + 소프트 삭제된 파일 하나 — 지우기가 실패해 저장 파일이 남은 경우를 흉내 내 다시 놓는다)·묶음 밖
     * 페이지(파일 하나).
     */
    private Bundle bundle() throws IOException {
        String root = createPage(owner, w, "파일 뿌리");
        String child = createPage(owner, w, "파일 자식", root, null);
        String outside = createPage(owner, w, "묶음 밖");
        String rootFile = uploadToPage(owner, root, "뿌리.png", Samples.png());
        String childFile = uploadToPage(owner, child, "자식.pdf", Samples.pdf());
        String gone = uploadToPage(owner, child, "지운.txt", Samples.text("지운 것"));
        String outsideFile = uploadToPage(owner, outside, "밖.png", Samples.png());
        String goneKey = storageKey(gone);
        delete(owner.browser(), gone).expectStatus(204);
        Path leftover = StorageFiles.of(goneKey);
        assertThat(leftover).as("소프트 삭제는 커밋 뒤 파일을 지운다").doesNotExist();
        Files.createDirectories(leftover.getParent());
        Files.write(leftover, new byte[] {1, 2, 3});
        return new Bundle(root, child, outside, List.of(storageKey(rootFile), storageKey(childFile), goneKey), outsideFile,
                storageKey(outsideFile));
    }

    private record Bundle(String root, String child, String outside, List<String> keys, String outsideFile, String outsideKey) {
    }

    private String storageKey(String fileId) {
        return jdbc.sql("SELECT storage_key FROM wiki_files WHERE id = :id").param("id", UUID.fromString(fileId))
                .query(String.class).single();
    }

    private int rowsOf(String... pageIds) {
        return jdbc.sql("SELECT COUNT(*) FROM wiki_files WHERE page_id IN (:pages)")
                .param("pages", List.of(pageIds).stream().map(UUID::fromString).toList()).query(Integer.class).single();
    }

    /** 이 워크스페이스의 파일 행 전부(삭제 표시 포함) — 비교용. */
    private List<String> rowSnapshot() {
        return jdbc.sql("""
                SELECT CONCAT_WS('|', CAST(id AS CHAR), CAST(page_id AS CHAR), storage_key, CAST(deleted_at AS CHAR))
                  FROM wiki_files WHERE workspace_id = :w ORDER BY id
                """).param("w", UUID.fromString(w)).query(String.class).list();
    }
}
