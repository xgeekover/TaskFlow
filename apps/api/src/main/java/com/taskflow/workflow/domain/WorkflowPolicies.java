package com.taskflow.workflow.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 워크플로 상태 규칙 (D-015·D-015a·D-048 A-23, 계약 {@code createWorkflowStatus}·{@code updateWorkflowStatus}·
 * {@code archiveWorkflowStatus}) — 순수 Java(D-029). 집합 규칙(기본 상태 정확히 1개·활성 상태 최소 1개·활성 30개)은 호출자가 프로젝트 행을
 * 배타 잠금한 뒤 잠근 값으로 판정한다(ADR-011 §3.4).
 *
 * <h2>순서({@code position})</h2>
 * 활성 상태의 {@code position} 은 조밀한 0..n-1 이다(스키마 명세 §2.14). 요청의 위치는 활성 상태 사이의 <b>목표 위치</b>이고 범위를
 * 넘으면 맨 뒤다. 하나를 끼우거나 옮기거나 빼면 나머지를 다시 매기지만 그 상태들의 {@code version} 은 바뀌지 않는다(계약 README §5).
 */
public final class WorkflowPolicies {

    /** 프로젝트당 활성 상태 — 보관된 상태는 세지 않는다(D-048 A-23, 계약 README §4.1). 넘으면 422 {@code LIMIT_EXCEEDED}. */
    public static final int MAX_ACTIVE_STATUSES = 30;

    private WorkflowPolicies() {
    }

    /** @throws DomainException 422 {@code LIMIT_EXCEEDED} — 활성 상태가 이미 {@value #MAX_ACTIVE_STATUSES}개일 때 */
    public static void requireBelowActiveLimit(int activeCount) {
        if (activeCount >= MAX_ACTIVE_STATUSES) {
            throw new DomainException(ErrorCode.LIMIT_EXCEEDED,
                    "The project already has the maximum number of active statuses.");
        }
    }

    /**
     * 저장된(불변 — D-015a) 카테고리로 기본 상태가 될 수 있는가(수정의 {@code isDefault=true} — 원칙 ②). 생성 요청 안의
     * {@code isDefault=true} + DONE/CANCELLED 조합은 요청만으로 판정되는 400 이라 presentation 이 먼저 거른다(D-049).
     *
     * @throws DomainException 422 {@code INVALID_DEFAULT_STATUS}
     */
    public static void requireCanBeDefault(StatusCategory category) {
        if (!category.canBeDefault()) {
            throw new DomainException(ErrorCode.INVALID_DEFAULT_STATUS,
                    "Only NOT_STARTED or IN_PROGRESS statuses can be the default status.");
        }
    }

    /**
     * 보관할 수 있는가 — 검사 순서는 계약 그대로 마지막 활성 상태(422 {@code LAST_ACTIVE_STATUS}) → 기본 상태(422
     * {@code INVALID_DEFAULT_STATUS}). 마지막 활성 상태는 늘 기본 상태이기도 하므로 그 경우 응답은 {@code LAST_ACTIVE_STATUS} 다
     * (FR-150, AC-152). 그래서 활성 상태는 항상 1개 이상 남는다.
     *
     * @param status      보관할 활성 상태
     * @param activeCount 그 프로젝트의 활성 상태 수(이 상태 포함)
     */
    public static void requireArchivable(WorkflowStatus status, int activeCount) {
        if (activeCount <= 1) {
            throw new DomainException(ErrorCode.LAST_ACTIVE_STATUS, ErrorCode.LAST_ACTIVE_STATUS.defaultDetail());
        }
        if (status.isDefault()) {
            throw new DomainException(ErrorCode.INVALID_DEFAULT_STATUS,
                    "The default status cannot be archived — make another status the default first.");
        }
    }

    /** 새 상태를 끼울 위치 — 생략하거나 개수보다 크면 맨 뒤(계약 {@code CreateWorkflowStatusRequest.position}). */
    public static int insertionIndex(Integer requested, int activeCount) {
        return requested == null ? activeCount : Math.min(requested, activeCount);
    }

    /** 활성 상태를 옮길 위치 — 범위를 넘으면 맨 뒤(계약 {@code UpdateWorkflowStatusRequest.position}). */
    public static int moveIndex(int requested, int activeCount) {
        return Math.min(requested, activeCount - 1);
    }

    /**
     * 순서 목록에서 {@code id} 를 빼고(있으면) {@code index} 에 놓은 새 순서. {@code index} 가 남은 크기보다 크면 맨 뒤.
     *
     * @param order 활성 상태 ID — 지금 순서({@code position} → {@code id})
     */
    public static List<UUID> placed(List<UUID> order, UUID id, int index) {
        List<UUID> result = new ArrayList<>(order);
        result.remove(id);
        result.add(Math.min(Math.max(index, 0), result.size()), id);
        return List.copyOf(result);
    }
}
