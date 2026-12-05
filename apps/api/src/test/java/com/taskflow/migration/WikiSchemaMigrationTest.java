package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * V10 위키 테이블의 DB 불변식 (erd-v1 §4 INV-44~INV-48, ADR-013 §3.2 — 카드 W3, AC-354). 같은 워크스페이스의 부모·휴지통 묶음 뿌리·파일의
 * 페이지(복합 FK — D-019), 휴지통 세 컬럼, 본문(JSON·1,048,576 바이트), 위키 파일의 V8 첨부 규칙, 그리고 영구 삭제가 잎부터 가능하다는 것.
 * V10 은 커밋하면 고칠 수 없으므로(NFR-231) 위키가 기대는 DB 규칙을 여기서 모두 고정한다.
 */
@Tag("AC-354")
class WikiSchemaMigrationTest extends ConstraintTestSupport {

    private static final String TS = Fixture.TS;
    /** 계약 createWikiPage 의 빈 문서(W4 가 만들 때 쓴다 — DB 기본값은 없다). */
    private static final String EMPTY_DOC = "{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}";
    private static final int MAX_CONTENT_BYTES = 1_048_576;
    /** 노드 깊이 상한(ADR-013 §3.5·FR-355 — doc = 1 … text) 과, 그 깊이의 저장되는 doc 이 가질 수 있는 JSON 중첩(요청을 감싼 객체 없이 66). */
    private static final int MAX_NODE_DEPTH = 32;
    private static final int MAX_STORED_JSON_NESTING = 66;
    /** strict 모드 — 기본값이 없는 NOT NULL 컬럼을 INSERT 에서 뺐다. */
    private static final int NO_DEFAULT_VALUE = 1364;

    private static final String INSERT_PAGE = "INSERT INTO wiki_pages (id, workspace_id, parent_id, position, title, content, created_by, updated_by, "
            + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String INSERT_FILE = "INSERT INTO wiki_files (id, workspace_id, page_id, uploaded_by, file_name, storage_key, content_type, "
            + "size_bytes, sha256, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String TRASH = "UPDATE wiki_pages SET deleted_at = ?, deleted_by = ?, trash_root_id = ? WHERE id = ?";

    @Test
    @DisplayName("INV-44: 위키 페이지의 부모는 같은 워크스페이스의 페이지, 자기 자신은 부모가 될 수 없다 (D-019·D-123)")
    void parentIsAPageOfTheSameWorkspace() throws Exception {
        Wiki w = wiki();
        UUID root = page(w.workspace(), null, 0, w.owner());
        UUID child = page(w.workspace(), root, 0, w.owner());

        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__wiki_pages__parent", INSERT_PAGE,
                Fixture.newId(), w.otherWorkspace(), root, 0, "남의 부모", EMPTY_DOC, w.outsider(), w.outsider(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__wiki_pages__parent", INSERT_PAGE,
                Fixture.newId(), w.workspace(), Fixture.newId(), 0, "없는 부모", EMPTY_DOC, w.owner(), w.owner(), TS, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__not_own_parent", "UPDATE wiki_pages SET parent_id = id WHERE id = ?", child);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__wiki_pages__parent",
                "UPDATE wiki_pages SET workspace_id = ? WHERE id = ?", w.otherWorkspace(), child);
        rejects(ROW_IS_REFERENCED, "fk_wiki_pages__wiki_pages__parent",
                "UPDATE wiki_pages SET workspace_id = ? WHERE id = ?", w.otherWorkspace(), root);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__workspaces", INSERT_PAGE,
                Fixture.newId(), Fixture.newId(), null, 0, "없는 워크스페이스", EMPTY_DOC, w.owner(), w.owner(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__users__created_by", INSERT_PAGE,
                Fixture.newId(), w.workspace(), null, 1, "없는 작성자", EMPTY_DOC, Fixture.newId(), w.owner(), TS, TS);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__users__updated_by",
                "UPDATE wiki_pages SET updated_by = ? WHERE id = ?", Fixture.newId(), child);

        ok("UPDATE wiki_pages SET parent_id = NULL, position = 1 WHERE id = ?", child);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = ? AND parent_id IS NULL", w.workspace())).isEqualTo(2);
    }

    @Test
    @DisplayName("INV-45: 휴지통 세 컬럼(deleted_at·deleted_by·trash_root_id)은 함께 NULL 이거나 함께 값, 묶음 뿌리는 같은 워크스페이스의 페이지 (D-123)")
    void trashColumnsMoveTogether() throws Exception {
        Wiki w = wiki();
        UUID root = page(w.workspace(), null, 0, w.owner());
        UUID child = page(w.workspace(), root, 0, w.member());
        UUID foreign = page(w.otherWorkspace(), null, 0, w.outsider());

        ok(TRASH, TS, w.owner(), root, root);
        ok(TRASH, TS, w.owner(), root, child);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = ? AND trash_root_id = ?", w.workspace(), root)).isEqualTo(2);
        ok(TRASH, null, null, null, child);

        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", TRASH, TS, null, null, child);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", TRASH, TS, w.owner(), null, child);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", TRASH, TS, null, root, child);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", TRASH, null, w.owner(), root, child);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", TRASH, null, null, root, child);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__deleted_triple", "UPDATE wiki_pages SET trash_root_id = NULL WHERE id = ?", root);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__wiki_pages__trash_root", TRASH, TS, w.owner(), foreign, child);
        rejects(NO_REFERENCED_ROW, "fk_wiki_pages__users__deleted_by", TRASH, TS, Fixture.newId(), root, child);

        ok(TRASH, null, null, null, root);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = ? AND deleted_at IS NULL", w.workspace())).isEqualTo(2);
    }

    @Test
    @DisplayName("INV-46: 본문은 유효한 JSON 이고 1,048,576 바이트 이하(문자 수가 아니라 바이트)이며 DB 기본값이 없다 · 노드 깊이 32(JSON 66단계) 문서는 상한 크기에서도 들어간다 · 제목 공백만 금지·200자 · position ≥ 0 · content_schema ≥ 1 (D-124)")
    void contentTitlePositionAndSchemaRules() throws Exception {
        Wiki w = wiki();
        UUID id = page(w.workspace(), null, 0, w.owner());
        assertThat(count("SELECT content_schema FROM wiki_pages WHERE id = ?", id)).as("content_schema 기본값").isEqualTo(1);
        assertThat(count("SELECT version FROM wiki_pages WHERE id = ?", id)).as("version 기본값").isZero();

        String set = "UPDATE wiki_pages SET content = ? WHERE id = ?";
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_json", set, "{\"type\":\"doc\",", id);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_json", set, "", id);
        rejects(COLUMN_CANNOT_BE_NULL, "content", set, null, id);
        rejects(NO_DEFAULT_VALUE, "content",
                "INSERT INTO wiki_pages (id, workspace_id, position, title, created_by, updated_by, created_at, updated_at) VALUES (?, ?, 1, '본문 없음', ?, ?, ?, ?)",
                Fixture.newId(), w.workspace(), w.owner(), w.owner(), TS, TS);

        String atLimit = jsonOfBytes(MAX_CONTENT_BYTES, 'a');
        assertThat(atLimit.getBytes(StandardCharsets.UTF_8)).hasSize(MAX_CONTENT_BYTES);
        ok(set, atLimit, id);
        assertThat(count("SELECT OCTET_LENGTH(content) FROM wiki_pages WHERE id = ?", id)).isEqualTo(MAX_CONTENT_BYTES);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_size", set, jsonOfBytes(MAX_CONTENT_BYTES + 1, 'a'), id);
        String korean = jsonOfBytes(MAX_CONTENT_BYTES + 2, '가');
        assertThat(korean.codePointCount(0, korean.length())).as("문자 수는 상한 아래").isLessThan(MAX_CONTENT_BYTES / 2);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_size", set, korean, id);

        // [실측 2026-11-24, MariaDB 12.3.3] JSON_VALID 의 CHECK 가 계약이 허용하는 가장 깊은 문서(노드 깊이 32 = JSON 66단계)를 받는다 — JSON 중첩
        // 상한이 32 였다면 노드 깊이 16 쯤부터 4025 로 거부됐을 것이다(리뷰 R1 의 우려). V10 은 커밋 뒤 고칠 수 없으므로(NFR-231) 서버 업그레이드가
        // 이것을 바꾸면 여기서 깨진다.
        String deepest = docOfNodeDepth(MAX_NODE_DEPTH, 0);
        assertThat(jsonNesting(deepest)).as("저장되는 doc 의 JSON 중첩").isEqualTo(MAX_STORED_JSON_NESTING);
        ok(set, deepest, id);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE id = ? AND content = ?", id, deepest)).isEqualTo(1);
        String deepestAtLimit = docOfNodeDepth(MAX_NODE_DEPTH, MAX_CONTENT_BYTES);
        assertThat(deepestAtLimit.getBytes(StandardCharsets.UTF_8)).hasSize(MAX_CONTENT_BYTES);
        assertThat(jsonNesting(deepestAtLimit)).isEqualTo(MAX_STORED_JSON_NESTING);
        ok(set, deepestAtLimit, id);
        assertThat(count("SELECT OCTET_LENGTH(content) FROM wiki_pages WHERE id = ?", id)).isEqualTo(MAX_CONTENT_BYTES);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_size", set, docOfNodeDepth(MAX_NODE_DEPTH, MAX_CONTENT_BYTES + 1), id);

        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__title_not_blank", "UPDATE wiki_pages SET title = '   ' WHERE id = ?", id);
        rejects(DATA_TOO_LONG, "title", "UPDATE wiki_pages SET title = ? WHERE id = ?", "가".repeat(201), id);
        ok("UPDATE wiki_pages SET title = ? WHERE id = ?", "가".repeat(200), id);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__position_not_negative", "UPDATE wiki_pages SET position = -1 WHERE id = ?", id);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_pages__content_schema_positive", "UPDATE wiki_pages SET content_schema = 0 WHERE id = ?", id);
        ok("UPDATE wiki_pages SET content_schema = 2 WHERE id = ?", id);
    }

    @Test
    @DisplayName("INV-47: 위키 파일의 페이지는 같은 워크스페이스, 저장 키 유일·형식, MIME 형식, 크기 1 이상, 삭제 짝 — V8 첨부와 같은 규칙 (D-125)")
    void wikiFilesFollowTheAttachmentRules() throws Exception {
        Wiki w = wiki();
        UUID page = page(w.workspace(), null, 0, w.owner());
        UUID file = Fixture.newId();
        byte[] sha = new byte[32];

        ok(INSERT_FILE, file, w.workspace(), page, w.member(), "회의록.png", "2026/11/" + file, "image/png", 10, sha, TS);
        rejects(NO_REFERENCED_ROW, "fk_wiki_files__wiki_pages", INSERT_FILE,
                Fixture.newId(), w.otherWorkspace(), page, w.outsider(), "남의 페이지.png", "2026/11/" + Fixture.newId(), "image/png", 10, sha, TS);
        rejects(NO_REFERENCED_ROW, "fk_wiki_files__wiki_pages", INSERT_FILE,
                Fixture.newId(), w.workspace(), Fixture.newId(), w.member(), "없는 페이지.png", "2026/11/" + Fixture.newId(), "image/png", 10, sha, TS);
        rejects(ROW_IS_REFERENCED, "fk_wiki_files__wiki_pages",
                "UPDATE wiki_pages SET workspace_id = ? WHERE id = ?", w.otherWorkspace(), page);
        rejects(DUPLICATE_KEY, "uq_wiki_files__storage_key", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "같은 키.png", "2026/11/" + file, "image/png", 10, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__storage_key_format", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "a.png", "2026/../etc", "image/png", 10, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__storage_key_format", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "a.png", "/abs/" + Fixture.newId(), "image/png", 10, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__content_type_format", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "a.png", "2026/11/" + Fixture.newId(), "Image/PNG", 10, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__size_positive", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "빈 파일", "2026/11/" + Fixture.newId(), "text/plain", 0, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__file_name_not_blank", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "   ", "2026/11/" + Fixture.newId(), "text/plain", 1, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__deleted_pair", "UPDATE wiki_files SET deleted_at = ? WHERE id = ?", TS, file);
        rejects(NO_REFERENCED_ROW, "fk_wiki_files__users__uploaded_by", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, Fixture.newId(), "a.png", "2026/11/" + Fixture.newId(), "image/png", 10, sha, TS);
        ok("UPDATE wiki_files SET deleted_at = ?, deleted_by = ? WHERE id = ?", TS, w.owner(), file);

        // 끝 공백을 붙인 저장 키는 형식 CHECK 가 거부한다(PAD SPACE 콜레이션이었다면 같은 키로 비교됐을 값 — D-041 P-08)
        String key = "2026/11/" + Fixture.newId();
        ok(INSERT_FILE, Fixture.newId(), w.workspace(), page, w.member(), "k.png", key, "image/png", 1, sha, TS);
        rejects(CHECK_CONSTRAINT_FAILED, "ck_wiki_files__storage_key_format", INSERT_FILE,
                Fixture.newId(), w.workspace(), page, w.member(), "k.png", key + " ", "image/png", 1, sha, TS);
    }

    @Test
    @DisplayName("INV-48: 자식·묶음 구성원·파일이 가리키는 페이지는 지울 수 없다(RESTRICT 1451) — 영구 삭제는 잎부터, 묶음 뿌리는 마지막에 휴지통 표시를 비운 뒤 지운다(자기 참조도 1451 — 실측) (ADR-013 §3.3)")
    void purgeGoesLeafFirst() throws Exception {
        Wiki w = wiki();
        UUID root = page(w.workspace(), null, 0, w.owner());
        UUID child = page(w.workspace(), root, 0, w.owner());
        UUID grandchild = page(w.workspace(), child, 0, w.owner());
        UUID separatelyTrashed = page(w.workspace(), child, 1, w.member());
        UUID file = Fixture.newId();
        ok(INSERT_FILE, file, w.workspace(), grandchild, w.owner(), "a.png", "2026/11/" + file, "image/png", 10, new byte[32], TS);
        // 먼저 따로 휴지통에 보낸 묶음(child 아래 — 뿌리 = 자기), 그다음 root 묶음(root·child·grandchild — 뿌리 = root)
        ok(TRASH, TS, w.member(), separatelyTrashed, separatelyTrashed);
        for (UUID id : new UUID[] {root, child, grandchild}) {
            ok(TRASH, TS, w.owner(), root, id);
        }
        String delete = "DELETE FROM wiki_pages WHERE id = ?";

        rejects(ROW_IS_REFERENCED, "fk_wiki_pages__wiki_pages__parent", delete, child);
        rejects(ROW_IS_REFERENCED, "fk_wiki_files__wiki_pages", delete, grandchild);
        ok("DELETE FROM wiki_files WHERE id = ?", file);
        assertThat(ok(delete, grandchild)).isEqualTo(1);

        // 부모가 영구 삭제되는 다른 휴지통 묶음(separatelyTrashed)만 남아 child 를 가리킨다 → 먼저 루트로(parent_id = NULL) 옮긴다
        rejects(ROW_IS_REFERENCED, "fk_wiki_pages__wiki_pages__parent", delete, child);
        ok("UPDATE wiki_pages SET parent_id = NULL WHERE id = ?", separatelyTrashed);

        // child 를 루트로 빼도 묶음 뿌리 FK 가 root 를 지킨다 — 묶음 구성원을 다 지운 뒤에야 뿌리를 지운다
        ok("UPDATE wiki_pages SET parent_id = NULL WHERE id = ?", child);
        rejects(ROW_IS_REFERENCED, "fk_wiki_pages__wiki_pages__trash_root", delete, root);
        assertThat(ok(delete, child)).isEqualTo(1);

        // [실측] InnoDB 는 자기 행을 가리키는 RESTRICT 자기 FK(뿌리의 trash_root_id = 자기 id)도 참조로 센다 — 뿌리만 남아도 DELETE 는 1451.
        // 영구 삭제의 마지막 단계: 같은 트랜잭션에서 뿌리의 휴지통 세 컬럼을 한 UPDATE 로 비운 뒤(CHECK 를 지킨다) DELETE 한다.
        rejects(ROW_IS_REFERENCED, "fk_wiki_pages__wiki_pages__trash_root", delete, root);
        ok(TRASH, null, null, null, root);
        assertThat(ok(delete, root)).as("휴지통 표시를 비운 뿌리").isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = ?", w.workspace())).isEqualTo(1);
    }

    private UUID page(UUID workspace, UUID parent, int position, UUID author) throws Exception {
        UUID id = Fixture.newId();
        ok(INSERT_PAGE, id, workspace, parent, position, "페이지 " + id, EMPTY_DOC, author, author, TS, TS);
        return id;
    }

    /**
     * 허용 목록(ADR-013 §3.5) 안의 노드 깊이 {@code depth} 문서(doc = 1 … text = {@code depth}) — 글머리 목록을 겹치고(짝수 깊이면 맨 위에
     * blockquote 하나로 홀짝을 맞춘다) 가장 깊은 text 에 attrs 가 있는 link 마크를 단다. {@code bytes} > 0 이면 그 text 를 늘려 정확히
     * {@code bytes} UTF-8 바이트로 맞춘다.
     */
    private static String docOfNodeDepth(int depth, int bytes) {
        boolean quote = depth % 2 == 0;
        int lists = (depth - (quote ? 4 : 3)) / 2;
        StringBuilder open = new StringBuilder("{\"type\":\"doc\",\"content\":[");
        StringBuilder close = new StringBuilder("]}");
        if (quote) {
            open.append("{\"type\":\"blockquote\",\"content\":[");
            close.insert(0, "]}");
        }
        for (int i = 0; i < lists; i++) {
            open.append("{\"type\":\"bulletList\",\"content\":[{\"type\":\"listItem\",\"content\":[");
            close.insert(0, "]}]}");
            if (i < lists - 1) {
                open.append("{\"type\":\"paragraph\"},");
            }
        }
        String head = open + "{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"marks\":[{\"type\":\"link\",\"attrs\":"
                + "{\"href\":\"https://example.com/a\",\"target\":\"_blank\",\"rel\":\"noopener noreferrer nofollow\",\"class\":null}}],\"text\":\"";
        String tail = "\"}]}" + close;
        int room = bytes - head.length() - tail.length();
        return head + "a".repeat(Math.max(room, 1)) + tail;
    }

    /** 문자열 밖의 {@code {}·[]} 로 센 JSON 중첩의 최댓값. */
    private static int jsonNesting(String json) {
        int depth = 0;
        int max = 0;
        boolean inString = false;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') {
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '{' || c == '[') {
                max = Math.max(max, ++depth);
            } else if (c == '}' || c == ']') {
                depth--;
            }
        }
        return max;
    }

    /** 정확히 {@code bytes} UTF-8 바이트인 JSON 객체 — 남는 1~2 바이트는 ASCII 로 채운다({@code filler} 는 1 또는 3 바이트 문자). */
    private static String jsonOfBytes(int bytes, char filler) {
        String head = "{\"type\":\"doc\",\"x\":\"";
        String tail = "\"}";
        int room = bytes - head.length() - tail.length();
        int fillerBytes = String.valueOf(filler).getBytes(StandardCharsets.UTF_8).length;
        StringBuilder text = new StringBuilder(head);
        text.append(String.valueOf(filler).repeat(room / fillerBytes));
        text.append("a".repeat(room % fillerBytes));
        return text.append(tail).toString();
    }

    /** TEAM 워크스페이스(owner=OWNER, member=MEMBER)와, outsider 가 소유한 다른 TEAM 워크스페이스. */
    private Wiki wiki() throws Exception {
        UUID owner = fx.user();
        UUID member = fx.user();
        UUID outsider = fx.user();
        UUID workspace = fx.teamWorkspace(owner);
        fx.addWorkspaceMember(workspace, member, "MEMBER");
        UUID otherWorkspace = fx.teamWorkspace(outsider);
        return new Wiki(owner, member, outsider, workspace, otherWorkspace);
    }

    private record Wiki(UUID owner, UUID member, UUID outsider, UUID workspace, UUID otherWorkspace) {
    }
}
