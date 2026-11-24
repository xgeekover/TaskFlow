package com.taskflow.wiki.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * wiki 의 조회 결과 (application 공개 API). 제목·본문은 {@code toString()} 에 싣지 않는다 — 로그·예외 메시지로 새지 않게(ADR-013 §6).
 */
public final class WikiViews {

    private WikiViews() {
    }

    /** 계약 {@code UserSummary} — 만든 사람·마지막으로 바꾼 사람. */
    public record WikiUserView(UUID id, String displayName) {

        @Override
        public String toString() {
            return "WikiUserView[id=" + id + "]";
        }
    }

    /**
     * 계약 {@code WikiPageSummary}(본문 없음) + 응답 {@code WikiPage} 가 더 쓰는 {@code workspaceId}·{@code createdAt}.
     *
     * @param position 형제 안의 빽빽한 순서 0..n−1
     */
    public record WikiPageSummaryView(UUID id, UUID workspaceId, UUID parentId, int position, String title,
            WikiUserView createdBy, Instant createdAt, WikiUserView updatedBy, Instant updatedAt, long version) {

        @Override
        public String toString() {
            return "WikiPageSummaryView[id=" + id + ", workspaceId=" + workspaceId + ", parentId=" + parentId + ", position="
                    + position + ", version=" + version + "]";
        }
    }

    /**
     * 계약 {@code WikiTrashEntry} — 휴지통 묶음의 뿌리(FR-354).
     *
     * @param pageCount 묶음의 페이지 수(뿌리 포함)
     */
    public record WikiTrashEntryView(UUID id, UUID workspaceId, String title, Instant deletedAt, WikiUserView deletedBy,
            int pageCount) {

        @Override
        public String toString() {
            return "WikiTrashEntryView[id=" + id + ", workspaceId=" + workspaceId + ", deletedAt=" + deletedAt + ", pageCount="
                    + pageCount + "]";
        }
    }

    /**
     * 계약 {@code WikiPage} — 페이지와 저장된 정규형 본문 JSON(그대로 — 다시 해석하지 않는다).
     *
     * @param doc 저장된 정규형 {@code WikiDocument} JSON 문자열({@code wiki_pages.content} — CHECK {@code JSON_VALID})
     */
    public record WikiPageDetailView(WikiPageSummaryView page, String doc) {

        public WikiPageDetailView {
            Objects.requireNonNull(page, "page");
            Objects.requireNonNull(doc, "doc");
        }

        @Override
        public String toString() {
            return "WikiPageDetailView[" + page + ", doc=<" + doc.length() + " chars>]";
        }
    }
}
