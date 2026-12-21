package com.taskflow.workspace.application;

import com.taskflow.shared.domain.SortDirection;
import com.taskflow.workspace.domain.WorkspaceRole;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** workspace 의 공개 조회 결과·조건 (application 공개 API — 다른 모듈도 쓴다). */
public final class WorkspaceViews {

    private WorkspaceViews() {
    }

    /** 계약 {@code Workspace} — 요청한 사용자 기준의 {@code myRole} 과 구성원 수, 설정한 첨부 한도(null = 서버 값 — D-148)를 담는다. */
    public record WorkspaceView(UUID id, WorkspaceType type, String name, String description, WorkspaceRole myRole,
            int memberCount, Long attachmentMaxFileSizeBytes, Long attachmentQuotaBytes, long version, Instant createdAt,
            Instant updatedAt) {
    }

    /**
     * 워크스페이스에 설정한 첨부 한도(바이트, D-148) — null 이면 서버 값을 따른다. 유효 값은 {@code AttachmentCeilings} 가 정한다.
     * 다른 모듈(project)이 {@link WorkspaceAccessService#attachmentLimitSettings} 로 읽는다.
     */
    public record WorkspaceAttachmentSettings(Long maxFileSizeBytes, Long quotaBytes) {
    }

    /** 계약 {@code WorkspaceMember} — 이메일은 같은 워크스페이스 구성원에게만 보인다. */
    public record WorkspaceMemberView(UUID userId, String email, String displayName, WorkspaceRole role,
            Instant joinedAt, long version) {
    }

    /** 사용자의 워크스페이스 멤버십 — 접근 판정 결과({@link WorkspaceAccessService}). */
    public record WorkspaceMembership(UUID workspaceId, WorkspaceType workspaceType, UUID userId, WorkspaceRole role,
            long version) {
    }

    /** 구성원 목록 정렬 필드(계약 {@code WorkspaceMemberSort} 허용 목록). */
    public enum MemberSortField {
        DISPLAY_NAME,
        EMAIL,
        JOINED_AT
    }

    public record MemberSort(MemberSortField field, SortDirection direction) {

        public MemberSort {
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(direction, "direction");
        }
    }

    /**
     * 구성원 페이지 조회 조건. 정렬이 비면 {@code displayName,asc}. 마지막 키는 항상 사용자 {@code id} 이고 방향은 마지막 정렬 키를
     * 따른다(D-048 A-22).
     *
     * @param search 표시 이름·이메일 부분 일치(대소문자 무시) 또는 null
     */
    public record MemberPageQuery(String search, int page, int size, List<MemberSort> sort) {

        public static final List<MemberSort> DEFAULT_SORT =
                List.of(new MemberSort(MemberSortField.DISPLAY_NAME, SortDirection.ASC));

        public MemberPageQuery {
            sort = sort == null || sort.isEmpty() ? DEFAULT_SORT : List.copyOf(sort);
            if (page < 0 || size < 1) {
                throw new IllegalArgumentException("page ≥ 0, size ≥ 1: " + page + "/" + size);
            }
        }
    }
}
