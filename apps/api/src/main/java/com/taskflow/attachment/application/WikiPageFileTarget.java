package com.taskflow.attachment.application;

import com.taskflow.shared.domain.DomainException;
import java.util.UUID;

/**
 * 위키 파일 업로드에서 <b>페이지 판정</b>을 맡는 쪽 — wiki 가 구현해 {@link WikiFileService#store} 에 넘긴다({@link CommentAttachmentTarget} 과
 * 같은 방식, ADR-013 §3.8 — D-125: wiki → attachment 단방향, attachment 는 위키 페이지를 모른다). attachment 는 파일 판정·저장·개수 상한(페이지당
 * 100)·워크스페이스 첨부 용량·올리기 한도·실패 정리를 맡고, 페이지의 존재·접근·살아 있는지는 이 메서드들이 알려 준다.
 *
 * <p>호출 시점(계약 {@code uploadWikiPageFile} — README §2.2):
 * <ol>
 *   <li>본문 판정(400·413·415 — attachment) 뒤, 트랜잭션 <b>밖에서</b> {@link #resolveWorkspaceId()} 한 번 — 잠그지 않는다(404, D-066).</li>
 *   <li>트랜잭션 안의 <b>첫 행 잠금</b>으로 {@link #lockForUpload()} 한 번 → 422 개수 상한(페이지 100) → 422 워크스페이스 첨부 용량 → 429 올리기
 *       한도 → INSERT(attachment).</li>
 * </ol>
 * 메서드가 던진 예외({@code DomainException} → problem)는 그대로 응답이 된다. 1 과 2 사이에 저장 위치로 옮긴 파일은 실패하면 attachment 가 지운다.
 */
public interface WikiPageFileTarget {

    /** 파일을 받을 페이지 — 경로의 {@code pageId}. 위키 파일 행의 {@code page_id} 가 된다. */
    UUID pageId();

    /**
     * 잠그지 않는 판정 — 페이지가 없거나 휴지통에 있거나 요청자가 그 워크스페이스의 구성원이 아니면 404 {@code RESOURCE_NOT_FOUND}(같은 본문,
     * {@link #notFound()}). 어떤 행도 잠그기 <b>전에</b> 판정된다(D-066 — 권한 없는 요청이 잠금을 잡지 않게).
     *
     * @return 그 페이지의 워크스페이스 — 위키 파일 행의 {@code workspace_id}. 같은 워크스페이스 보장은 DB 복합 FK {@code (workspace_id, page_id)}
     *         가 최후 방어선이다
     */
    UUID resolveWorkspaceId();

    /**
     * 업로드 트랜잭션의 <b>첫</b> 행 잠금 — 그 워크스페이스 행을 {@code FOR UPDATE} 로 잠그고(워크스페이스 첨부 용량과 페이지당 100 의 직렬화 —
     * Task 첨부 업로드와 같은 행, 같은 잠금) 다시 판정한 뒤(구성원) 페이지 행을 {@code FOR UPDATE} 로 잠그고 살아 있는지 다시 본다 — 아니면
     * 404({@link #notFound()}). 순서는 L3a(architecture-overview §7.3 — workspaces 행보다 먼저 wiki_pages 행을 잠그지 않는다)다.
     */
    void lockForUpload();

    /** 이 경로({@code /wiki/pages/{pageId}/files})의 404 — {@link #resolveWorkspaceId()} 가 던지는 것과 같은 본문. */
    DomainException notFound();
}
