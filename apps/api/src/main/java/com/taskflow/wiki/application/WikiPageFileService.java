package com.taskflow.wiki.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import com.taskflow.attachment.application.UploadedFile;
import com.taskflow.attachment.application.WikiFileService;
import com.taskflow.attachment.application.WikiFileViews.WikiFileLocation;
import com.taskflow.attachment.application.WikiFileViews.WikiFileView;
import com.taskflow.attachment.application.WikiPageFileTarget;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import com.taskflow.workspace.application.WorkspaceAccessService;
import com.taskflow.workspace.application.WorkspaceViews.WorkspaceMembership;
import com.taskflow.workspace.domain.WorkspaceRole;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 위키 파일 다섯 오퍼레이션 (계약 {@code uploadWikiPageFile}·{@code listWikiPageFiles}·{@code downloadWikiFile}·{@code previewWikiFile}·
 * {@code deleteWikiFile} — ADR-013 §3.8, D-125, 카드 W7). 권한은 여기서(FR-364 — 구성원이면 올리기·목록·열기, 지우기는 올린 사람 또는 ADMIN/OWNER),
 * 파일 규칙은 모두 attachment 의 {@link WikiFileService} 가 맡는다.
 *
 * <p><b>404 는 경로마다 한 본문</b>(D-010 — 무작위 ID 와 구별되지 않는다): 페이지 경로({@code /wiki/pages/{pageId}/files})는 "페이지 없음·휴지통·비구성원"
 * 이 {@link WikiPageAccess#notFound()}, 파일 경로({@code /wiki/files/{fileId}…})는 "파일 없음·지움·페이지가 휴지통·비구성원(다른 워크스페이스 포함)"이
 * {@link WikiFileService#notFound()}. 파일 경로의 판정은 요청마다 한다(결과를 캐시하지 않는다 — 권한 회수 즉시 반영).
 */
@Service
public class WikiPageFileService {

    private final WikiFileService files;
    private final WikiPageRepository pages;
    private final WikiPageAccess access;
    private final WorkspaceAccessService workspaceAccess;
    private final AuditLogService audit;

    WikiPageFileService(WikiFileService files, WikiPageRepository pages, WikiPageAccess access,
            WorkspaceAccessService workspaceAccess, AuditLogService audit) {
        this.files = files;
        this.pages = pages;
        this.access = access;
        this.workspaceAccess = workspaceAccess;
        this.audit = audit;
    }

    /** 페이지에 파일 하나 — 트랜잭션 밖에서(파일 I/O). 판정 순서는 {@link WikiFileService} 설명, 페이지 판정은 {@link PageTarget}. */
    public WikiFileView upload(UUID actorId, UUID pageId, UploadedFile file) {
        return files.store(actorId, file, new PageTarget(actorId, pageId));
    }

    /** 페이지의 살아 있는 위키 파일 — 최신순. 비구성원·휴지통·없는 페이지 404. */
    @Transactional(readOnly = true)
    public List<WikiFileView> list(UUID actorId, UUID pageId) {
        WikiPage page = access.requireLivePage(actorId, pageId);
        return files.listByPage(page.workspaceId(), pageId);
    }

    /** 모든 형식 — 권한(404)을 판정한 뒤 연다. */
    public AttachmentContent openDownload(UUID actorId, UUID fileId) {
        requireReadable(actorId, fileId);
        return files.openDownload(fileId);
    }

    /** 래스터 이미지만 — 권한(404)이 형식(422)보다 먼저다(읽을 수 없으면 PDF 미리보기도 404 — TS-10). */
    public AttachmentContent openPreview(UUID actorId, UUID fileId) {
        requireReadable(actorId, fileId);
        return files.openPreview(fileId);
    }

    /**
     * 소프트 삭제 + 커밋 뒤 파일 삭제(D-078) + 감사 {@code WIKI_FILE_DELETED}(FR-365 — 파일명 없이). 판정: 404(없음·지움·휴지통 페이지·비구성원) →
     * 403(올린 사람도 ADMIN/OWNER 도 아님 — 잠그기 전, D-066) → 워크스페이스 행 공유 잠금(휴지통 보내기·영구 삭제·구성원 변경의 배타 잠금과 직렬화
     * — L3a 의 첫 잠금) → 다시 404·403(그사이 휴지통으로 갔거나 빠졌거나 강등됐을 수 있다) → 소프트 삭제(그사이 다른 요청이 지웠으면 404).
     */
    @Transactional
    public void delete(UUID actorId, UUID fileId, RequestOrigin origin) {
        Readable before = requireReadable(actorId, fileId);
        requireMayDelete(actorId, before);
        workspaceAccess.lockForShare(before.file().workspaceId());
        Readable locked = requireReadable(actorId, fileId);
        requireMayDelete(actorId, locked);
        if (!files.softDelete(actorId, fileId)) {
            throw WikiFileService.notFound(); // 잠금을 기다리는 사이 다른 요청이 지웠다
        }
        audit.record(AuditEntry.of(AuditEventType.WIKI_FILE_DELETED, actorId)
                .inWorkspace(locked.file().workspaceId())
                .target(AuditTargetType.WIKI_FILE, fileId)
                .with("pageId", locked.file().pageId().toString()), origin);
    }

    /** 읽을 수 있는 파일과 행위자의 멤버십. */
    private record Readable(WikiFileLocation file, WorkspaceMembership membership) {
    }

    /** 파일이 살아 있고, 행위자가 그 워크스페이스의 구성원이고, 파일의 페이지가 살아 있다 — 아니면 모두 같은 404. */
    private Readable requireReadable(UUID actorId, UUID fileId) {
        WikiFileLocation file = files.locate(fileId).orElseThrow(WikiFileService::notFound);
        WorkspaceMembership membership = workspaceAccess.membership(actorId, file.workspaceId())
                .orElseThrow(WikiFileService::notFound);
        Optional<WikiPage> page = pages.findLive(file.pageId());
        if (page.isEmpty() || !page.get().workspaceId().equals(file.workspaceId())) {
            throw WikiFileService.notFound(); // 휴지통의 페이지 — 그 파일은 숨는다(FR-363)
        }
        return new Readable(file, membership);
    }

    private static void requireMayDelete(UUID actorId, Readable readable) {
        if (!readable.file().uploadedBy().equals(actorId) && !readable.membership().role().isAtLeast(WorkspaceRole.ADMIN)) {
            throw WikiPageAccess.accessDenied();
        }
    }

    /**
     * 업로드의 페이지 판정({@link WikiPageFileTarget}) — 요청 하나에 하나. 잠그기 전 판정의 워크스페이스를 기억해 잠금 뒤 판정에 쓴다(페이지는
     * 워크스페이스를 옮기지 않는다).
     */
    private final class PageTarget implements WikiPageFileTarget {

        private final UUID actorId;
        private final UUID pageId;
        private UUID workspaceId;

        private PageTarget(UUID actorId, UUID pageId) {
            this.actorId = Objects.requireNonNull(actorId, "actorId");
            this.pageId = Objects.requireNonNull(pageId, "pageId");
        }

        @Override
        public UUID pageId() {
            return pageId;
        }

        @Override
        public UUID resolveWorkspaceId() {
            workspaceId = access.requireLivePage(actorId, pageId).workspaceId(); // 잠그지 않는다 — 404(D-066)
            return workspaceId;
        }

        @Override
        public void lockForUpload() {
            if (workspaceId == null) {
                throw new IllegalStateException("resolveWorkspaceId 를 먼저 부른다");
            }
            workspaceAccess.lockForUpdate(workspaceId); // 첫 행 잠금 — 용량·개수의 직렬화, L3a
            access.requireMemberOf(actorId, workspaceId); // 잠근 뒤 다시 — 그사이 빠졌을 수 있다
            WikiPage page = pages.lockLive(pageId).orElseThrow(WikiPageAccess::notFound); // 그사이 휴지통으로 갔다
            if (!page.workspaceId().equals(workspaceId)) {
                throw WikiPageAccess.notFound();
            }
        }

        @Override
        public DomainException notFound() {
            return WikiPageAccess.notFound();
        }
    }
}
