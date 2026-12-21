package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentFiles.Prepared;
import com.taskflow.attachment.application.AttachmentFiles.StoredFileRef;
import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import com.taskflow.attachment.application.AttachmentViews.UploaderView;
import com.taskflow.attachment.application.WikiFileViews.WikiFileLocation;
import com.taskflow.attachment.application.WikiFileViews.WikiFileView;
import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.application.port.FileStorage.StagedFile;
import com.taskflow.attachment.application.port.FileStorage.StoredFile;
import com.taskflow.attachment.application.port.WikiFileRepository;
import com.taskflow.attachment.domain.AttachmentPolicies;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.attachment.domain.WikiFile;
import com.taskflow.project.application.ProjectAttachmentSettings;
import com.taskflow.project.application.ProjectAttachmentSettings.AttachmentLimitSettings;
import com.taskflow.shared.domain.AttachmentCeilings;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.task.application.TaskAttachments;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 위키 파일 — 저장·페이지별 목록·열기(내려받기·미리보기)·소프트 삭제·페이지 묶음 영구 삭제 (ADR-013 §3.8, D-125 — 카드 W7). wiki 가 부르는
 * 공개 API 다: 권한(구성원·역할·살아 있는 페이지)은 wiki 가 먼저 판정하고(업로드는 {@link WikiPageFileTarget} 콜백), 파일 규칙은 모두 여기 —
 * Task·댓글 첨부와 <b>같은 코드</b>({@link AttachmentFiles} — 바이트 판별·형식 이중 검사·파일명 정규화·서버 파일 상한·실패 정리·커밋 뒤 삭제).
 * attachment 는 위키 페이지가 무엇인지 모른다.
 *
 * <h2>업로드 판정 순서 (계약 {@code uploadWikiPageFile} — README §2.2·ADR-008 §3.3)</h2>
 * (presentation: 파일 파트 400) → 올리기 한도가 이미 찼으면 429(세지 않는 이른 판정) → 크기 413(서버 값) → 빈 파일 400 → 정규화 후 빈 파일명
 * 400 → 형식 이중 검사 415 → 페이지 404(잠그지 않음 — {@link WikiPageFileTarget#resolveWorkspaceId}) → (트랜잭션) 워크스페이스 행
 * {@code FOR UPDATE} → 구성원 재판정 404 → 페이지 행 {@code FOR UPDATE} + 살아 있음 재판정 404 ({@link WikiPageFileTarget#lockForUpload}) → 413
 * 유효 파일 상한(아래) → 422 페이지당 100 → 422 유효 워크스페이스 첨부 용량(D-092 — Task·댓글 첨부와 <b>한 용량</b>, Queen 결정 W7) → 429 올리기
 * 한도 {@code attachment-upload:user}(Task·댓글 첨부와 한 한도 — 마지막, D-093) → INSERT. 트랜잭션이 실패하면 옮긴 파일을 지운다.
 *
 * <h2>유효 한도 (D-148)</h2>
 * 위키 파일의 파일 상한은 {@code min(S, W_f ?? S)} — 서버 값을 워크스페이스 설정값으로만 낮춘다. 시스템 관리자가 프로젝트에 둔 파일 상한은 Task·댓글
 * 첨부의 값이라 위키 파일에는 쓰지 않는다. 용량은 Task·댓글 첨부와 같은 {@code min(Q, W_q ?? Q)}. 설정값은 워크스페이스 행을 잠근 뒤 project 의
 * 공개 API({@link ProjectAttachmentSettings#forWorkspace})로 읽는다(캐시하지 않는다 — {@link AttachmentService} 의 "유효 한도"와 같은 이유로
 * 잠근 시점의 값이 커밋 시점에도 맞다). 유효 파일 상한의 413 은 페이지 404 뒤·올리기 한도 앞이다.
 *
 * <h2>직렬화</h2>
 * 워크스페이스 행 배타 잠금이 같은 워크스페이스의 모든 업로드(Task·댓글·위키 — 용량 합)와 그 페이지의 휴지통 보내기·영구 삭제(L3a — 워크스페이스 행
 * 배타 잠금)를 직렬화한다. 그래서 잠금 뒤의 개수(READ COMMITTED — 먼저 커밋된 업로드를 본다)와 용량 합이 커밋 시점에도 맞고, 휴지통으로 간 페이지에
 * 파일이 새로 붙지 않는다. 페이지 행 잠금은 그 뒤다(L3a).
 */
@Service
public class WikiFileService {

    private final WikiFileRepository files;
    private final AttachmentRepository attachments;
    private final FileStorage storage;
    private final AttachmentFiles fileSteps;
    private final TaskAttachments tasks;
    private final TransactionTemplate transactions;
    private final IdGenerator idGenerator;
    private final Clock clock;
    private final ProjectAttachmentSettings limitSettings;
    private final AttachmentCeilings ceilings;

    WikiFileService(WikiFileRepository files, AttachmentRepository attachments, FileStorage storage, TaskAttachments tasks,
            TransactionTemplate transactions, IdGenerator idGenerator, Clock clock, AttachmentSettings settings,
            ProjectAttachmentSettings limitSettings, AttachmentCeilings ceilings) {
        this.files = files;
        this.attachments = attachments;
        this.storage = storage;
        this.fileSteps = new AttachmentFiles(storage, settings);
        this.tasks = tasks;
        this.transactions = transactions;
        this.idGenerator = idGenerator;
        this.clock = clock;
        this.limitSettings = Objects.requireNonNull(limitSettings, "limitSettings");
        this.ceilings = Objects.requireNonNull(ceilings, "ceilings");
    }

    /** 파일 경로({@code /wiki/files/{fileId}…})의 404 — 없음·삭제됨·읽을 수 없음이 같은 본문. wiki 의 권한 판정도 이 본문을 쓴다. */
    public static DomainException notFound() {
        return AttachmentErrors.wikiFileNotFound();
    }

    // ── 업로드 ────────────────────────────────────────────────────────────────────

    /**
     * 위키 페이지에 파일 하나 — <b>트랜잭션 밖에서</b> 부른다(파일 I/O — D-073, 트랜잭션 안이면 {@link IllegalStateException}). 판정 순서는
     * 클래스 설명.
     *
     * @return 계약 {@code WikiFile} — 201 본문
     */
    public WikiFileView store(UUID actorId, UploadedFile file, WikiPageFileTarget target) {
        AttachmentFiles.requireNoTransaction();
        Objects.requireNonNull(target, "target");
        UUID pageId = Objects.requireNonNull(target.pageId(), "target.pageId");
        tasks.checkUploadLimit(actorId); // 한도가 이미 찼으면 파일을 임시 저장·해시·판별하기 전에 429(세지 않는다)
        try (Prepared prepared = fileSteps.prepare(file)) {
            UUID workspaceId = Objects.requireNonNull(target.resolveWorkspaceId(), "target.resolveWorkspaceId");
            UUID fileId = idGenerator.newId();
            String storageKey = StorageKeys.forAttachment(fileId); // 같은 저장소·같은 키 모양 — 고아 정리는 두 표를 함께 본다
            fileSteps.commit(prepared, storageKey);
            try {
                WikiFileView view = transactions.execute(status -> {
                    target.lockForUpload(); // 이 트랜잭션의 첫 행 잠금 — 워크스페이스 → 페이지(L3a)
                    return insert(actorId, workspaceId, pageId, fileId, storageKey, prepared);
                });
                return Objects.requireNonNull(view, "업로드 결과");
            } catch (RuntimeException | Error failure) {
                fileSteps.discard(storageKey, fileId);
                throw failure;
            }
        }
    }

    private WikiFileView insert(UUID actorId, UUID workspaceId, UUID pageId, UUID fileId, String storageKey,
            Prepared prepared) {
        // 유효 한도(D-148) — 워크스페이스 행을 잠근 뒤에 읽는다. 위키 파일은 프로젝트 파일 상한을 쓰지 않는다
        AttachmentLimitSettings limits = limitSettings.forWorkspace(workspaceId);
        StagedFile staged = prepared.staged();
        if (staged.size() > ceilings.workspaceFileLimit(limits.workspaceMaxFileSizeBytes())) {
            throw AttachmentErrors.tooLarge(); // 개수·용량 422 와 올리기 한도보다 먼저 — 정확히 상한은 허용
        }
        if (files.countActiveByPage(workspaceId, pageId) >= AttachmentPolicies.MAX_PER_WIKI_PAGE) {
            throw AttachmentErrors.wikiPageLimitExceeded();
        }
        // 워크스페이스 첨부 용량(D-092, 유효 용량 — D-148) — Task·댓글·위키 파일의 한 합(JdbcAttachmentRepository#sumActiveSizeByWorkspace).
        // 뺄셈으로 비교한다.
        long used = attachments.sumActiveSizeByWorkspace(workspaceId);
        if (staged.size() > ceilings.effectiveQuota(limits.workspaceQuotaBytes()) - used) {
            throw AttachmentErrors.workspaceQuotaExceeded();
        }
        tasks.acquireUploadPermit(actorId); // 판정 순서의 마지막(D-093) — 커밋되지 않으면 되돌린다
        WikiFile file = new WikiFile(fileId, workspaceId, pageId, actorId, prepared.fileName(), storageKey,
                prepared.contentType(), staged.size(), staged.sha256(), null, null, clock.instant());
        files.insert(file);
        return views(List.of(file)).getFirst();
    }

    // ── 목록·자리 ──────────────────────────────────────────────────────────────────

    /**
     * 페이지의 살아 있는 위키 파일 — {@code createdAt} 내림차순 → {@code id} 내림차순, 최대 100(업로드가 강제). 권한 판정은 하지 않는다 — 호출자
     * (wiki)가 그 페이지에 접근할 수 있음을 이미 판정했다.
     */
    @Transactional(readOnly = true)
    public List<WikiFileView> listByPage(UUID workspaceId, UUID pageId) {
        return views(files.listActiveByPage(workspaceId, pageId));
    }

    /** 살아 있는 위키 파일의 자리(워크스페이스·페이지·올린 사람) — 없거나 삭제됐으면 empty. 권한 판정은 호출자(wiki)가 한다. */
    @Transactional(readOnly = true)
    public Optional<WikiFileLocation> locate(UUID fileId) {
        return files.findActive(fileId)
                .map(file -> new WikiFileLocation(file.id(), file.workspaceId(), file.pageId(), file.uploadedBy()));
    }

    // ── 열기 ─────────────────────────────────────────────────────────────────────

    /**
     * 모든 형식 — 호출자(wiki)가 요청마다 권한을 판정한 <b>뒤</b> 부른다. 판정 뒤에 그 파일이 지워졌으면 404, 살아 있는데 저장 파일이 없으면 500
     * ({@link AttachmentContentService} 와 같다). 스트림은 presentation 이 응답을 다 쓰고 닫는다.
     */
    public AttachmentContent openDownload(UUID fileId) {
        return open(files.findActive(fileId).orElseThrow(AttachmentErrors::wikiFileNotFound));
    }

    /** 래스터 이미지(PNG·JPEG·GIF·WebP)만 — 그 외 422 {@code PREVIEW_NOT_SUPPORTED}. 호출자가 권한(404)을 먼저 판정했다(TS-10). */
    public AttachmentContent openPreview(UUID fileId) {
        WikiFile file = files.findActive(fileId).orElseThrow(AttachmentErrors::wikiFileNotFound);
        if (!file.previewable()) {
            throw AttachmentErrors.previewNotSupported();
        }
        return open(file);
    }

    private AttachmentContent open(WikiFile file) {
        StoredFile stored;
        try {
            stored = storage.open(file.storageKey());
        } catch (NoSuchFileException e) {
            if (files.findActive(file.id()).isEmpty()) {
                throw AttachmentErrors.wikiFileNotFound(); // 판정 뒤 삭제가 커밋되고 파일이 지워졌다
            }
            throw new UncheckedIOException("위키 파일 " + file.id() + " 의 저장 파일이 없다", e);
        } catch (IOException e) {
            throw new UncheckedIOException("위키 파일 " + file.id() + " 의 저장 파일을 열지 못했다", e);
        }
        if (stored.size() != file.sizeBytes()) {
            try {
                stored.content().close();
            } catch (IOException ignored) {
                // 이미 실패를 알리는 중이다
            }
            throw new IllegalStateException("위키 파일 " + file.id() + " 의 저장된 크기가 메타데이터와 다르다");
        }
        return new AttachmentContent(file.id(), file.fileName(), file.contentType(), file.sizeBytes(), stored.content());
    }

    // ── 삭제 ─────────────────────────────────────────────────────────────────────

    /**
     * 소프트 삭제 — 호출자(wiki)의 트랜잭션 안에서만({@code MANDATORY}). 권한(올린 사람 또는 ADMIN/OWNER)·감사({@code WIKI_FILE_DELETED})는 호출자의
     * 몫이다. 저장 파일은 그 트랜잭션이 <b>커밋된 뒤</b> 지운다(D-078 — 롤백이면 남긴다).
     *
     * @return 이번에 지웠으면 true — 이미 삭제됐거나 없으면 false(호출자가 404)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean softDelete(UUID actorId, UUID fileId) {
        Optional<WikiFile> file = files.findActive(fileId);
        if (file.isEmpty() || !files.softDelete(fileId, actorId, clock.instant())) {
            return false;
        }
        fileSteps.deleteAfterCommit(List.of(new StoredFileRef(fileId, file.get().storageKey())));
        return true;
    }

    /**
     * 영구 삭제되는 페이지 묶음의 위키 파일 행을 <b>모두</b>(소프트 삭제된 것 포함) 지운다 — 호출자(wiki 의 {@code purgeWikiPage})의 트랜잭션 안에서만
     * ({@code MANDATORY}), 페이지를 지우기 <b>전에</b>(FK {@code fk_wiki_files__wiki_pages} 가 RESTRICT — ADR-013 §3.3 ①). 저장 파일은 그 트랜잭션이
     * 커밋된 뒤 지운다(⑤ — D-078, 롤백이면 행·파일 모두 남는다). 소프트 삭제된 행의 파일은 이미 지워졌을 것이다 — 다시 지우는 것은 무해하고(없으면
     * 그냥 지나간다) 지우기 실패로 남은 파일도 함께 치운다.
     *
     * @return 지운 행 수
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int purgeByPages(UUID workspaceId, List<UUID> pageIds) {
        Objects.requireNonNull(workspaceId, "workspaceId");
        if (pageIds.isEmpty()) {
            return 0;
        }
        List<WikiFile> removed = files.deleteByPages(workspaceId, pageIds);
        fileSteps.deleteAfterCommit(removed.stream().map(file -> new StoredFileRef(file.id(), file.storageKey())).toList());
        return removed.size();
    }

    // ── 표현 ─────────────────────────────────────────────────────────────────────

    /** 올린 사람의 표시 이름은 한 문장으로 묶어 읽는다(N+1 없음). 순서는 받은 그대로. */
    private List<WikiFileView> views(List<WikiFile> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Set<UUID> uploaders = new LinkedHashSet<>();
        list.forEach(file -> uploaders.add(file.uploadedBy()));
        Map<UUID, String> names = tasks.displayNames(uploaders);
        return list.stream().map(file -> {
            String displayName = names.get(file.uploadedBy());
            if (displayName == null) {
                throw new IllegalStateException("위키 파일을 올린 사용자가 없다: " + file.id()); // 사용자는 물리 삭제되지 않는다
            }
            return new WikiFileView(file.id(), file.pageId(), file.fileName(), file.contentType(), file.sizeBytes(),
                    file.previewable(), new UploaderView(file.uploadedBy(), displayName), file.createdAt());
        }).toList();
    }
}
