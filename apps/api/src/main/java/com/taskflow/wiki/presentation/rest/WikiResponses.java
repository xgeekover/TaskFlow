package com.taskflow.wiki.presentation.rest;

import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.taskflow.attachment.application.WikiFileViews.WikiFileView;
import com.taskflow.wiki.application.WikiViews.WikiPageDetailView;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.WikiViews.WikiTrashEntryView;
import com.taskflow.wiki.application.WikiViews.WikiUserView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * wiki 응답 본문 — 계약 {@code WikiPageSummary}·{@code WikiPage}·{@code WikiPageList}·{@code WikiTrashEntry}·{@code WikiTrashList}·{@code WikiFile}·
 * {@code WikiFileList} 와 필드명·nullable 이 같다(필드는 항상 존재 — D-028).
 * 제목·본문은 {@code toString()} 에 싣지 않는다(로그로 새지 않게 — ADR-013 §6).
 */
final class WikiResponses {

    private WikiResponses() {
    }

    /** 계약 {@code UserSummary}. */
    @JsonPropertyOrder({"id", "displayName"})
    record UserSummaryResponse(UUID id, String displayName) {

        static UserSummaryResponse from(WikiUserView view) {
            return new UserSummaryResponse(view.id(), view.displayName());
        }

        @Override
        public String toString() {
            return "UserSummaryResponse[id=" + id + "]";
        }
    }

    /** 계약 {@code WikiPageSummary} — 본문 없음. {@code createdBy} 는 화면이 MEMBER 의 "휴지통으로" 표시를 정할 때 쓴다(Queen 결정 R7). */
    @JsonPropertyOrder({"id", "parentId", "position", "title", "createdBy", "updatedAt", "updatedBy", "version"})
    record WikiPageSummaryResponse(UUID id, UUID parentId, int position, String title, UserSummaryResponse createdBy,
            Instant updatedAt, UserSummaryResponse updatedBy, long version) {

        static WikiPageSummaryResponse from(WikiPageSummaryView view) {
            return new WikiPageSummaryResponse(view.id(), view.parentId(), view.position(), view.title(),
                    UserSummaryResponse.from(view.createdBy()), view.updatedAt(), UserSummaryResponse.from(view.updatedBy()),
                    view.version());
        }

        @Override
        public String toString() {
            return "WikiPageSummaryResponse[id=" + id + ", parentId=" + parentId + ", position=" + position + ", version="
                    + version + "]";
        }
    }

    /** 계약 {@code WikiPage} — {@code doc} 은 저장된 정규형 JSON 을 그대로 싣는다(다시 해석하지 않는다 — 저장 CHECK {@code JSON_VALID}). */
    @JsonPropertyOrder({"id", "workspaceId", "parentId", "position", "title", "doc", "createdAt", "createdBy", "updatedAt",
            "updatedBy", "version"})
    record WikiPageResponse(UUID id, UUID workspaceId, UUID parentId, int position, String title, @JsonRawValue String doc,
            Instant createdAt, UserSummaryResponse createdBy, Instant updatedAt, UserSummaryResponse updatedBy, long version) {

        static WikiPageResponse from(WikiPageDetailView detail) {
            WikiPageSummaryView page = detail.page();
            return new WikiPageResponse(page.id(), page.workspaceId(), page.parentId(), page.position(), page.title(),
                    detail.doc(), page.createdAt(), UserSummaryResponse.from(page.createdBy()), page.updatedAt(),
                    UserSummaryResponse.from(page.updatedBy()), page.version());
        }

        @Override
        public String toString() {
            return "WikiPageResponse[id=" + id + ", workspaceId=" + workspaceId + ", parentId=" + parentId + ", position="
                    + position + ", doc=<" + doc.length() + " chars>, version=" + version + "]";
        }
    }

    /** 계약 {@code WikiTrashEntry} — 휴지통 묶음의 뿌리. {@code id} 가 복원·영구 삭제 경로의 {@code pageId} 다. */
    @JsonPropertyOrder({"id", "title", "deletedAt", "deletedBy", "pageCount"})
    record WikiTrashEntryResponse(UUID id, String title, Instant deletedAt, UserSummaryResponse deletedBy, int pageCount) {

        static WikiTrashEntryResponse from(WikiTrashEntryView view) {
            return new WikiTrashEntryResponse(view.id(), view.title(), view.deletedAt(), UserSummaryResponse.from(view.deletedBy()),
                    view.pageCount());
        }

        @Override
        public String toString() {
            return "WikiTrashEntryResponse[id=" + id + ", deletedAt=" + deletedAt + ", pageCount=" + pageCount + "]";
        }
    }

    /** 계약 {@code WikiTrashList}. */
    record WikiTrashListResponse(List<WikiTrashEntryResponse> items) {

        @Override
        public String toString() {
            return "WikiTrashListResponse[items=" + items.size() + "]";
        }
    }

    /** 계약 {@code WikiPageList}. */
    record WikiPageListResponse(List<WikiPageSummaryResponse> items) {

        @Override
        public String toString() {
            return "WikiPageListResponse[items=" + items.size() + "]";
        }
    }

    /** 계약 {@code WikiFile} — 파일명은 {@code toString()} 에 싣지 않는다(ADR-008 §6). */
    @JsonPropertyOrder({"id", "pageId", "fileName", "contentType", "sizeBytes", "previewable", "uploadedBy", "createdAt"})
    record WikiFileResponse(UUID id, UUID pageId, String fileName, String contentType, long sizeBytes, boolean previewable,
            UserSummaryResponse uploadedBy, Instant createdAt) {

        static WikiFileResponse from(WikiFileView view) {
            return new WikiFileResponse(view.id(), view.pageId(), view.fileName(), view.contentType(), view.sizeBytes(),
                    view.previewable(), new UserSummaryResponse(view.uploadedBy().id(), view.uploadedBy().displayName()),
                    view.createdAt());
        }

        @Override
        public String toString() {
            return "WikiFileResponse[id=" + id + ", pageId=" + pageId + ", sizeBytes=" + sizeBytes + "]";
        }
    }

    /** 계약 {@code WikiFileList}. */
    record WikiFileListResponse(List<WikiFileResponse> items) {

        @Override
        public String toString() {
            return "WikiFileListResponse[items=" + items.size() + "]";
        }
    }
}
