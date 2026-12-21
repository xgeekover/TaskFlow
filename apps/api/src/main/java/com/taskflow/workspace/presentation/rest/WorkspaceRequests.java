package com.taskflow.workspace.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.AttachmentLimitBytes;
import com.taskflow.shared.presentation.rest.validation.EmailAddress;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import com.taskflow.workspace.domain.WorkspaceRole;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.CodePointLength;

/** workspace 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트). 알 수 없는 속성은 전역 설정이 400 으로 거부한다. */
final class WorkspaceRequests {

    private WorkspaceRequests() {
    }

    /** 계약 {@code CreateWorkspaceRequest} — 이름 필수(공백뿐 불가), 설명은 선택(null 가능). */
    record CreateWorkspaceRequest(
            @NotNull @NotBlankText @CodePointLength(max = 100) String name,
            @CodePointLength(max = 1000) String description) {
    }

    /** 추가할 때의 역할 — 계약 {@code AddWorkspaceMemberRequest.role}: {@code ADMIN}·{@code MEMBER} 만(목록 밖은 400 INVALID_VALUE). */
    enum AddableRole {
        ADMIN(WorkspaceRole.ADMIN),
        MEMBER(WorkspaceRole.MEMBER);

        private final WorkspaceRole role;

        AddableRole(WorkspaceRole role) {
            this.role = role;
        }

        WorkspaceRole toRole() {
            return role;
        }
    }

    /** 계약 {@code AddWorkspaceMemberRequest}. */
    record AddWorkspaceMemberRequest(
            @NotNull @NotBlankText @CodePointLength(max = 254) @EmailAddress String email,
            @NotNull AddableRole role) {

        @Override
        public String toString() {
            return "AddWorkspaceMemberRequest[role=" + role + "]";
        }
    }

    /** 계약 {@code UpdateWorkspaceMemberRequest} — 구성원 행의 {@code version} 필수(D-041 C-01). */
    record UpdateWorkspaceMemberRequest(@NotNull @Min(0) Long version, @NotNull WorkspaceRole role) {
    }

    /**
     * 계약 {@code UpdateWorkspaceRequest} — {@code version} + 바꿀 항목 1개 이상. {@code description: null} 은 설명을 지우고,
     * 생략은 그대로 둔다 — 둘을 구분하려고 setter 를 쓴다. {@code name} 은 nullable 이 아니라 명시적 null 은 400. 첨부 한도 둘(D-148)도
     * {@code description} 과 같다(null = 지움 = 서버 값) — 정적 범위는 {@link AttachmentLimitBytes}.
     */
    static final class UpdateWorkspaceRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = 100)
        private String name;
        private boolean nameSent;

        @CodePointLength(max = 1000)
        private String description;
        private boolean descriptionSent;

        @AttachmentLimitBytes
        private Long attachmentMaxFileSizeBytes;
        private boolean attachmentMaxFileSizeBytesSent;

        @AttachmentLimitBytes
        private Long attachmentQuotaBytes;
        private boolean attachmentQuotaBytesSent;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setName(String name) {
            this.name = name;
            this.nameSent = true;
        }

        public void setDescription(String description) {
            this.description = description;
            this.descriptionSent = true;
        }

        public void setAttachmentMaxFileSizeBytes(Long attachmentMaxFileSizeBytes) {
            this.attachmentMaxFileSizeBytes = attachmentMaxFileSizeBytes;
            this.attachmentMaxFileSizeBytesSent = true;
        }

        public void setAttachmentQuotaBytes(Long attachmentQuotaBytes) {
            this.attachmentQuotaBytes = attachmentQuotaBytes;
            this.attachmentQuotaBytesSent = true;
        }

        long version() {
            return version;
        }

        String name() {
            return name;
        }

        String description() {
            return description;
        }

        boolean descriptionChanged() {
            return descriptionSent;
        }

        Long attachmentMaxFileSizeBytes() {
            return attachmentMaxFileSizeBytes;
        }

        boolean attachmentMaxFileSizeChanged() {
            return attachmentMaxFileSizeBytesSent;
        }

        Long attachmentQuotaBytes() {
            return attachmentQuotaBytes;
        }

        boolean attachmentQuotaChanged() {
            return attachmentQuotaBytesSent;
        }

        boolean hasChanges() {
            return nameSent || descriptionSent || attachmentMaxFileSizeBytesSent || attachmentQuotaBytesSent;
        }
    }
}
