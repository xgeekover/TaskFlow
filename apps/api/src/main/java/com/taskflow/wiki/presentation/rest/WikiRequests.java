package com.taskflow.wiki.presentation.rest;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * wiki 요청 본문 — 계약 스키마와 같은 필드. 제목의 정규화·판정(앞뒤 공백 제거 뒤 1~200 코드 포인트, 제어 문자 거부)은 서비스가
 * {@code WikiTitles} 로 접근 판정보다 먼저 한다(README §2.2 — 요청 형식 400 이 리소스 접근 404 보다 먼저). 알 수 없는 속성은 전역 설정이 400 으로
 * 거부한다. 제목은 {@code toString()} 에 싣지 않는다.
 */
final class WikiRequests {

    private WikiRequests() {
    }

    /** 계약 {@code CreateWikiPageRequest} — 제목 필수, {@code parentId}·{@code afterPageId} 는 생략·null 가능(루트·맨 뒤). */
    record CreateWikiPageRequest(@NotNull String title, UUID parentId, UUID afterPageId) {

        @Override
        public String toString() {
            return "CreateWikiPageRequest[parentId=" + parentId + ", afterPageId=" + afterPageId + "]";
        }
    }

    /** 계약 {@code VersionRequest} — {@code trashWikiPage} 의 뿌리 페이지 {@code version}(필수, 낡으면 409). */
    record VersionRequest(@NotNull @Min(0) Long version) {
    }

    /** 계약 {@code UpdateWikiPageRequest} — {@code version}·제목 둘 다 필수. */
    record UpdateWikiPageRequest(@NotNull @Min(0) Long version, @NotNull String title) {

        @Override
        public String toString() {
            return "UpdateWikiPageRequest[version=" + version + "]";
        }
    }

    /**
     * 계약 {@code MoveWikiPageRequest} — {@code parentId}·{@code afterPageId} 둘 다 <b>필수이고 null 가능</b>({@code afterPageId} = null 은 맨 앞).
     * 생략과 null 을 가르려고 setter 를 쓴다(접근자는 bean getter 이름을 쓰지 않는다 — 위조 속성 바인딩 차단). 빠진 필드는 컨트롤러가 400
     * {@code REQUIRED}.
     */
    static final class MoveWikiPageRequest {

        private UUID parentId;
        private boolean parentIdSent;
        private UUID afterPageId;
        private boolean afterPageIdSent;

        public void setParentId(UUID parentId) {
            this.parentId = parentId;
            this.parentIdSent = true;
        }

        public void setAfterPageId(UUID afterPageId) {
            this.afterPageId = afterPageId;
            this.afterPageIdSent = true;
        }

        UUID parentId() {
            return parentId;
        }

        UUID afterPageId() {
            return afterPageId;
        }

        boolean parentIdSent() {
            return parentIdSent;
        }

        boolean afterPageIdSent() {
            return afterPageIdSent;
        }

        @Override
        public String toString() {
            return "MoveWikiPageRequest[parentId=" + parentId + ", afterPageId=" + afterPageId + "]";
        }
    }
}
