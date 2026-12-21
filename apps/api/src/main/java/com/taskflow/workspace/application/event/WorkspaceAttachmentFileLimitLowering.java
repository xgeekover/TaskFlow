package com.taskflow.workspace.application.event;

import java.util.Objects;
import java.util.UUID;

/**
 * 워크스페이스의 첨부 파일 상한이 null 이 아닌 새 값으로 곧 바뀐다(D-148) — {@code updateWorkspace} 가 워크스페이스 행을 {@code FOR UPDATE} 로
 * 잠그고 version·서버 값 판정을 통과한 뒤, {@code workspaces} UPDATE <b>직전에</b> 같은 트랜잭션에서 발행한다(제거형 사실과 같은 "쓰기 전에"
 * 거부권 — {@link WorkspaceMemberRemoving} 선례). 값을 지우는 것(null — 서버 값)은 발행하지 않는다.
 *
 * <p>구독:
 * <ul>
 *   <li>{@code project} — 그 워크스페이스의 프로젝트(보관된 프로젝트 포함)에 시스템 관리자가 둔 파일 상한 중 가장 큰 값이 {@code newLimitBytes}
 *       보다 크면 422 {@code LIMIT_EXCEEDED}(fieldErrors {@code attachmentMaxFileSizeBytes}·{@code OUT_OF_RANGE})로 거부한다 — 원 요청
 *       전체가 롤백된다. 프로젝트 값을 쓰는 쪽은 워크스페이스 행 공유 잠금을 먼저 잡으므로 이 판정과 직렬화된다.</li>
 * </ul>
 * 리스너는 {@code @EventListener} + {@code @Transactional(propagation = MANDATORY)} 로 합류한다(AR-11).
 *
 * @param newLimitBytes 새 워크스페이스 파일 상한(바이트, 1 MiB 의 배수)
 */
public record WorkspaceAttachmentFileLimitLowering(UUID workspaceId, long newLimitBytes) {

    public WorkspaceAttachmentFileLimitLowering {
        Objects.requireNonNull(workspaceId, "workspaceId");
    }
}
