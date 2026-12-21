package com.taskflow.project.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.project.domain.ProjectStatus;
import com.taskflow.shared.presentation.rest.validation.AttachmentLimitBytes;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;

/**
 * project 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트 — JSON Schema {@code maxLength}). 알 수 없는 속성은 전역 설정이
 * 거부한다({@code additionalProperties: false} → 400 {@code UNKNOWN_FIELD}). "생략"과 "명시적 null"을 구분해야 하는 요청은 setter
 * 를 쓰고(Jackson 은 본문에 있는 속성의 setter 만 부른다), 접근자는 bean getter 이름을 쓰지 않는다(위조 속성 바인딩 차단).
 */
final class ProjectRequests {

    private ProjectRequests() {
    }

    /**
     * 계약 {@code CreateProjectRequest}. {@code status} 는 생략할 수 있지만(기본 {@code ACTIVE}) nullable 이 아니라 명시적 null 은
     * 400({@code REQUIRED}). 설명·팀·일정은 nullable.
     */
    static final class CreateProjectRequest {

        @NotNull
        private UUID workspaceId;

        @NotNull
        @NotBlankText
        @CodePointLength(max = 100)
        private String name;

        @CodePointLength(max = 5000)
        private String description;

        private UUID teamId;

        private ProjectStatus status;

        private LocalDate startDate;

        private LocalDate dueDate;

        public void setWorkspaceId(UUID workspaceId) {
            this.workspaceId = workspaceId;
        }

        public void setName(String name) {
            this.name = name;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public void setTeamId(UUID teamId) {
            this.teamId = teamId;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatus(ProjectStatus status) {
            this.status = status;
        }

        public void setStartDate(LocalDate startDate) {
            this.startDate = startDate;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
        }

        UUID workspaceId() {
            return workspaceId;
        }

        String name() {
            return name;
        }

        String description() {
            return description;
        }

        UUID teamId() {
            return teamId;
        }

        ProjectStatus status() {
            return status;
        }

        LocalDate startDate() {
            return startDate;
        }

        LocalDate dueDate() {
            return dueDate;
        }
    }

    /**
     * 계약 {@code UpdateProjectRequest} — {@code version} + 바꿀 항목 1개 이상({@code minProperties: 2}). nullable 항목(설명·팀·일정)의
     * null 은 값을 지우고, 생략은 그대로 둔다. {@code name}·{@code status}·{@code ownerId} 는 nullable 이 아니라 명시적 null 은 400.
     */
    static final class UpdateProjectRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = 100)
        private String name;
        private boolean nameSent;

        @CodePointLength(max = 5000)
        private String description;
        private boolean descriptionSent;

        private UUID teamId;
        private boolean teamIdSent;

        private ProjectStatus status;
        private boolean statusSent;

        private LocalDate startDate;
        private boolean startDateSent;

        private LocalDate dueDate;
        private boolean dueDateSent;

        private UUID ownerId;
        private boolean ownerIdSent;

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

        public void setTeamId(UUID teamId) {
            this.teamId = teamId;
            this.teamIdSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setStatus(ProjectStatus status) {
            this.status = status;
            this.statusSent = true;
        }

        public void setStartDate(LocalDate startDate) {
            this.startDate = startDate;
            this.startDateSent = true;
        }

        public void setDueDate(LocalDate dueDate) {
            this.dueDate = dueDate;
            this.dueDateSent = true;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setOwnerId(UUID ownerId) {
            this.ownerId = ownerId;
            this.ownerIdSent = true;
        }

        long version() {
            return version;
        }

        String name() {
            return name;
        }

        boolean descriptionSent() {
            return descriptionSent;
        }

        String description() {
            return description;
        }

        boolean teamIdSent() {
            return teamIdSent;
        }

        UUID teamId() {
            return teamId;
        }

        ProjectStatus status() {
            return status;
        }

        boolean startDateSent() {
            return startDateSent;
        }

        LocalDate startDate() {
            return startDate;
        }

        boolean dueDateSent() {
            return dueDateSent;
        }

        LocalDate dueDate() {
            return dueDate;
        }

        UUID ownerId() {
            return ownerId;
        }

        /** {@code version} 외에 바꿀 항목이 하나라도 있는가. */
        boolean hasChanges() {
            return nameSent || descriptionSent || teamIdSent || statusSent || startDateSent || dueDateSent
                    || ownerIdSent;
        }
    }

    /** 계약 {@code VersionRequest} — 보관·복원(D-009). */
    /**
     * 계약 {@code UpdateAdminProjectAttachmentLimitRequest}(D-148) — {@code version} 과 {@code maxFileSizeBytes} 모두 필수, 파일 상한은
     * {@code null} 가능(지움). 생략과 null 을 구분하려고 setter 를 쓴다(생략이면 컨트롤러가 400 {@code REQUIRED}).
     */
    static final class UpdateAdminProjectAttachmentLimitRequest {

        @NotNull
        @Min(0)
        private Long version;

        @AttachmentLimitBytes
        private Long maxFileSizeBytes;
        private boolean maxFileSizeBytesSent;

        public void setVersion(Long version) {
            this.version = version;
        }

        public void setMaxFileSizeBytes(Long maxFileSizeBytes) {
            this.maxFileSizeBytes = maxFileSizeBytes;
            this.maxFileSizeBytesSent = true;
        }

        long version() {
            return version;
        }

        Long maxFileSizeBytes() {
            return maxFileSizeBytes;
        }

        boolean maxFileSizeBytesSent() {
            return maxFileSizeBytesSent;
        }
    }

    record VersionRequest(@NotNull @Min(0) Long version) {
    }

    /** 계약 {@code AddProjectMemberRequest} — 대상은 같은 워크스페이스의 구성원. */
    record AddProjectMemberRequest(@NotNull UUID userId, @NotNull ProjectRole role) {
    }

    /** 계약 {@code UpdateProjectMemberRequest} — 구성원 행의 {@code version} 필수(D-041 C-01). */
    record UpdateProjectMemberRequest(@NotNull @Min(0) Long version, @NotNull ProjectRole role) {
    }

    /** 계약 {@code AddProjectMembersFromTeamRequest} — {@code role} 은 새로 추가되는 사람에게만. */
    record AddProjectMembersFromTeamRequest(@NotNull UUID teamId, @NotNull ProjectRole role) {
    }
}
