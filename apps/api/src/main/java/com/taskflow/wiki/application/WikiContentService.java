package com.taskflow.wiki.application;

import com.taskflow.attachment.application.WikiFileQueryService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.wiki.application.WikiViews.WikiPageSummaryView;
import com.taskflow.wiki.application.port.WikiDocumentCodec;
import com.taskflow.wiki.application.port.WikiDocumentCodec.ParsedContent;
import com.taskflow.wiki.application.port.WikiPageRepository;
import com.taskflow.wiki.domain.WikiPage;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 위키 본문 저장 (계약 {@code replaceWikiPageContent}, FR-357·FR-358, D-124, ADR-013 §3.6·§3.7 — 카드 W6). 권한: 구성원(MEMBER 이상 — FR-364).
 *
 * <p><b>판정 순서</b>(ADR-013 §3.6 — 415·413 은 표현 계층이 먼저, CSRF·인증은 필터가 그보다 먼저):
 * <ol>
 *   <li>요청 본문의 판독·허용 목록·링크 규칙·문서 한도({@link WikiDocumentCodec#parseRequest}) — 400, 정규형 초과 413. <b>트랜잭션 밖</b>에서 한다
 *       (1 MiB 판독 동안 DB 연결을 잡지 않는다), 그리고 페이지 접근보다 먼저다(README §2.2 — 요청 형식 400 이 리소스 404 보다 먼저).</li>
 *   <li>페이지 접근 — 없음·휴지통·비구성원 404(같은 본문 — D-010).</li>
 *   <li>저장된 {@code version} 과 다르면 409 {@code VERSION_CONFLICT} — 무효 참조(422)보다 <b>먼저</b>(낡은 판으로 판정한 참조 오류를 보이지 않는다).</li>
 *   <li>새로 넣은 파일 참조(저장된 본문에 없던 ID)가 같은 워크스페이스의 위키 파일(상태 무관)이 아니면 422 {@code WIKI_FILE_REFERENCE_INVALID}
 *       — attachment 의 읽기 전용 {@link WikiFileQueryService}. 이미 있던 참조는 판정하지 않는다(파일이 지워지거나 영구 삭제된 뒤에도 저장된다).</li>
 *   <li>{@code version} 조건 UPDATE — 그사이 다른 저장·휴지통이 끼어 0행이면 409(최신 판) 또는 404.</li>
 * </ol>
 * 저장은 늘 {@code version + 1}·바꾼 사람·시각을 남긴다(명시적 저장 — 같은 본문이어도). 본문은 로그에 남기지 않는다(ADR-013 §6).
 */
@Service
public class WikiContentService {

    private final WikiDocumentCodec codec;
    private final WikiPageRepository pages;
    private final WikiPageAccess access;
    private final WikiFileQueryService wikiFiles;
    private final TransactionTemplate transactions;
    private final Clock clock;

    WikiContentService(WikiDocumentCodec codec, WikiPageRepository pages, WikiPageAccess access,
            WikiFileQueryService wikiFiles, TransactionTemplate transactions, Clock clock) {
        this.codec = codec;
        this.pages = pages;
        this.access = access;
        this.wikiFiles = wikiFiles;
        this.transactions = transactions;
        this.clock = clock;
    }

    /**
     * @param body 요청 본문 전체(표현 계층이 1 MiB 까지만 읽은 바이트)
     * @return 저장된 페이지(본문 없음 — 새 {@code version})
     * @throws DomainException 400 · 413 · 404 · 409 {@code VERSION_CONFLICT} · 422 {@code WIKI_FILE_REFERENCE_INVALID}
     */
    public WikiPageSummaryView replace(UUID actorId, UUID pageId, byte[] body) {
        ParsedContent parsed = codec.parseRequest(body);
        return transactions.execute(status -> save(actorId, pageId, parsed));
    }

    private WikiPageSummaryView save(UUID actorId, UUID pageId, ParsedContent parsed) {
        WikiPage page = access.requireLivePage(actorId, pageId);
        if (page.version() != parsed.version()) {
            throw versionConflict(page.version());
        }
        requireIntroducedReferencesValid(page, parsed.fileIds());
        if (!pages.replaceContent(pageId, parsed.version(), parsed.canonicalDoc(), actorId, clock.instant())) {
            long latest = pages.findLiveVersion(pageId).orElseThrow(WikiPageAccess::notFound);
            throw versionConflict(latest);
        }
        return pages.findLiveSummary(pageId).orElseThrow(WikiPageAccess::notFound);
    }

    /** 저장된 본문에 없던 ID 만 — 같은 워크스페이스의 위키 파일 행(삭제 여부 무관)이어야 한다. */
    private void requireIntroducedReferencesValid(WikiPage page, Set<UUID> referenced) {
        if (referenced.isEmpty()) {
            return;
        }
        Set<UUID> introduced = new LinkedHashSet<>(referenced);
        introduced.removeAll(codec.referencedFileIds(pages.findLiveContent(page.id()).orElseThrow(WikiPageAccess::notFound)));
        if (introduced.isEmpty()) {
            return;
        }
        Map<UUID, UUID> owners = wikiFiles.workspaceOf(introduced);
        for (UUID fileId : introduced) {
            if (!page.workspaceId().equals(owners.get(fileId))) {
                throw new DomainException(ErrorCode.WIKI_FILE_REFERENCE_INVALID,
                        ErrorCode.WIKI_FILE_REFERENCE_INVALID.defaultDetail());
            }
        }
    }

    private static DomainException versionConflict(long currentVersion) {
        return DomainException.versionConflict("The wiki page was modified by another request.", currentVersion);
    }
}
