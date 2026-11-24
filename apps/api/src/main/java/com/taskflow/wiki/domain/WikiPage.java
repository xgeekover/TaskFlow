package com.taskflow.wiki.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * 위키 페이지 — 트리의 한 항목, 본문 제외 (D-123, ADR-013 §3.2·§3.3, 스키마 명세 §2.35 {@code wiki_pages}). 본문(검증한 정규형 JSON)은 크기가
 * 커서 따로 읽고 쓴다(W6).
 *
 * <p>불변식(생성자 = DB CHECK 와 같은 식 — 저장된 행은 언제나 읽힌다):
 * <ul>
 *   <li>제목은 null 이 아니고 {@value WikiTitles#MAX_CODE_POINTS} 코드 포인트 이하, ASCII 공백만은 아니다({@code ck_wiki_pages__title_not_blank}).
 *       유니코드 공백·제어 문자 규칙은 새 제목을 만드는 {@link #create}·{@link #rename} 이 본다({@link WikiTitles}).</li>
 *   <li>{@code position ≥ 0}({@code ck_wiki_pages__position_not_negative}) — 형제 안의 빽빽한 순서 0..n−1 은 구조 변경이 다시 매긴다.</li>
 *   <li>자기 자신을 부모로 두지 않는다({@code ck_wiki_pages__not_own_parent}). 순환·깊이는 {@link WikiTreeRules}.</li>
 *   <li>{@code deletedAt}·{@code deletedBy}·{@code trashRootId} 는 셋이 함께 있거나 함께 없다({@code ck_wiki_pages__deleted_triple}). 휴지통
 *       묶음의 뿌리는 {@code trashRootId = id} 다.</li>
 * </ul>
 * {@link #toString()} 은 제목을 싣지 않는다 — 감사 로그·예외 메시지로 제목이 새지 않게(ADR-013 §6).
 */
public record WikiPage(UUID id, UUID workspaceId, UUID parentId, int position, String title, UUID createdBy, Instant createdAt,
        UUID updatedBy, Instant updatedAt, long version, Instant deletedAt, UUID deletedBy, UUID trashRootId) {

    public WikiPage {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedBy, "updatedBy");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (title.codePointCount(0, title.length()) > WikiTitles.MAX_CODE_POINTS || title.replace(" ", "").isEmpty()) {
            throw new IllegalArgumentException("제목은 1~" + WikiTitles.MAX_CODE_POINTS + "자, 공백만은 아니다 (ck_wiki_pages__title_not_blank)");
        }
        if (position < 0) {
            throw new IllegalArgumentException("position ≥ 0 (ck_wiki_pages__position_not_negative): " + position);
        }
        if (id.equals(parentId)) {
            throw new IllegalArgumentException("페이지는 자기 자신의 하위 페이지가 될 수 없다 (ck_wiki_pages__not_own_parent)");
        }
        if ((deletedAt == null) != (deletedBy == null) || (deletedAt == null) != (trashRootId == null)) {
            throw new IllegalArgumentException("휴지통 시각·보낸 사람·묶음 뿌리는 함께 설정한다 (ck_wiki_pages__deleted_triple)");
        }
        if (version < 0) {
            throw new IllegalArgumentException("version ≥ 0: " + version);
        }
    }

    /**
     * 새 페이지 — {@code version 0}, 휴지통 아님, 만든 사람 = 마지막으로 바꾼 사람. 제목은 걷고 판정한 값({@link WikiTitles#requireValid}).
     *
     * @param parentId 부모(같은 워크스페이스의 살아 있는 페이지 — 호출자가 판정했다), 루트면 null
     * @param position 형제 안의 자리(호출자가 형제를 다시 매긴 값)
     */
    public static WikiPage create(UUID id, UUID workspaceId, UUID parentId, int position, String rawTitle, UUID actorId, Instant now) {
        String title = WikiTitles.requireValid(rawTitle, "title");
        return new WikiPage(id, workspaceId, parentId, position, title, actorId, now, actorId, now, 0, null, null, null);
    }

    /** 제목 바꾸기 — 걷고 판정한 새 제목, 바꾼 사람·시각. {@code version} 은 저장소의 조건부 UPDATE 가 올린다(D-009). */
    public WikiPage rename(String rawTitle, UUID actorId, Instant now) {
        String newTitle = WikiTitles.requireValid(rawTitle, "title");
        return new WikiPage(id, workspaceId, parentId, position, newTitle, createdBy, createdAt, actorId, now, version, deletedAt, deletedBy,
                trashRootId);
    }

    public boolean isRoot() {
        return parentId == null;
    }

    public boolean trashed() {
        return deletedAt != null;
    }

    /** 휴지통 묶음의 뿌리인가(휴지통 목록에 보이는 항목 — 복원·영구 삭제의 단위). */
    public boolean isTrashRoot() {
        return id.equals(trashRootId);
    }

    @Override
    public String toString() {
        return "WikiPage[id=" + id + ", workspaceId=" + workspaceId + ", parentId=" + parentId + ", position=" + position + ", title=<"
                + title.codePointCount(0, title.length()) + " code points>, version=" + version + ", trashed=" + trashed() + "]";
    }
}
