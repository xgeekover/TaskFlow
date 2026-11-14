package com.taskflow.attachment.application;

import com.taskflow.attachment.application.port.ActiveStorageKeys;
import com.taskflow.attachment.application.port.StorageInventory;
import com.taskflow.attachment.application.port.StorageInventory.Area;
import com.taskflow.attachment.application.port.StorageInventory.Entry;
import com.taskflow.attachment.application.port.StorageInventory.Removal;
import com.taskflow.attachment.domain.StorageKeys;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 고아 첨부 파일 정리 (P8-T22 — D-076·D-078·D-079의 남긴 위험). 트리거는 {@code attachment.infrastructure.scheduling}(설정으로 켤 때만 —
 * 기본 꺼짐). <b>파일을 지우는 작업</b>이라 아래 안전장치가 모두 기본으로 걸린다.
 *
 * <h2>무엇이 고아인가</h2>
 * <ul>
 *   <li><b>저장 파일</b> {@code <root>/<aa>/<bb>/<첨부 ID>}(정확히 {@link StorageKeys#forAttachment} 모양) 중 그 키의 <b>활성 행이 없는</b> 것 —
 *       행이 아예 없거나(파일 이동 ↔ 메타데이터 커밋 사이에 프로세스 종료 — D-076) 소프트 삭제된 행만 있는 것(커밋 뒤 지우기 실패·지우기 전
 *       종료 — D-079 는 소프트 삭제가 커밋된 뒤 파일을 지우므로 남은 파일은 남은 것이다). 첨부는 되살리지 않는다(D-048 A-17).</li>
 *   <li><b>임시 파일</b> {@code <root>/.staging/upload-<n>.part} — 업로드 중 종료로 남은 것.</li>
 * </ul>
 *
 * <h2>안전장치 (파일마다 이 순서)</h2>
 * <ol>
 *   <li><b>이름</b>: 저장소가 만들 수 있는 이름만 — 나머지·링크·일반 파일이 아닌 것은 건너뛴다(어댑터는 링크를 따라가지 않는다).</li>
 *   <li><b>유예 시간</b>: {@code 지금 − grace-period} 이후에 수정된 파일은 지우지 않는다 — 진행 중인 업로드(임시 파일 쓰기, 이동 뒤 커밋 전)와의
 *       경쟁. 이동은 임시 파일의 수정 시각을 그대로 두므로 이동 직후 파일도 "최근"이다.</li>
 *   <li><b>활성 행</b>: 남은 저장 파일의 키를 묶음({@link ActiveStorageKeys#MAX_BATCH})마다 쿼리 하나로 묻는다 — 활성 행이 있으면 남긴다.</li>
 *   <li><b>상한</b>: 실행 한 번에 손대는 파일은 {@code max-deletions-per-run} 개까지 — 나머지는 세기만 하고 다음 실행으로 미룬다.</li>
 *   <li><b>드라이런</b>(기본): 지울 것을 보고만 한다.</li>
 *   <li><b>빈 표 브레이크</b>(드라이런이 아닐 때, 첫 후보를 손대기 직전에 실행마다 한 번 — {@link ActiveStorageKeys#hasAnyRow}):
 *       {@code attachments} 표에 행이 하나도 없으면(소프트 삭제 포함 — 앱은 행을 지우지 않는다) 잘못된·빈 DB 를 가리키는 신호라 그 실행은
 *       아무것도 지우지 않고 드라이런처럼 보고만 한다(상한도 그대로). WARN 한 줄(키·이름·경로 없음) + 보고·요약의
 *       {@code deletionRefused=true}. 이 질의가 실패하면 실행이 실패한다(지우지 않는다).</li>
 *   <li><b>지우기 직전 재확인</b>(어댑터): 형식·루트 안·중간 링크 없음·일반 파일·아직 오래됨 — 아니면 지우지 않는다.</li>
 * </ol>
 * 지우기 실패는 그 키와 오류 종류만 WARN 으로 남기고 다음 파일로 간다.
 *
 * <h2>로그</h2>
 * 실행마다 INFO 요약 한 줄(훑은 수·활성 행으로 남김·유예로 남김·지움/지울 것·미룸·건너뜀·실패) + 지운(지울) 키마다 INFO 한 줄(상한이 줄 수를 묶는다).
 * 저장 키·임시 파일 이름·수만 남긴다 — 원래 파일명은 읽지도 않는다(D-046·D-076, ADR-008 §6). 건너뛴 항목의 이름도 남기지 않는다.
 *
 * <h2>가정</h2>
 * <b>단일 인스턴스</b>(Phase 8 은 API 하나): 같은 저장소를 두 인스턴스가 정리하면 서로 경쟁한다 — 지원하지 않는다. 한 인스턴스 안에서 cron
 * 작업은 자기 자신과 겹쳐 돌지 않는다(끝난 뒤에 다음 실행을 잡는다). 유예 시간보다 오래 커밋되지 않은 업로드는 없다고 본다(하한 1시간).
 */
@Service
public class OrphanFileCleanupService {

    private static final Logger log = LoggerFactory.getLogger(OrphanFileCleanupService.class);

    private final StorageInventory storage;
    private final ActiveStorageKeys activeKeys;
    private final OrphanCleanupSettings settings;
    private final Clock clock;

    public OrphanFileCleanupService(StorageInventory storage, ActiveStorageKeys activeKeys,
            OrphanCleanupSettings settings, Clock clock) {
        this.storage = storage;
        this.activeKeys = activeKeys;
        this.settings = settings;
        this.clock = clock;
    }

    /**
     * 한 번 정리한다. 저장소 <b>루트</b>를 읽지 못하면(없음·권한·디렉터리가 아님 — 마운트가 빠졌거나 지워졌다) 예외 없이 끝난다: 아무것도
     * 둘러보지도 지우지도 않고 WARN 한 줄({@code storage root unreadable} — 경로 없음)을 남긴 뒤 {@code storageRootUnreadable=true} 인 보고를
     * 돌려준다(요약 줄에도). 루트 아래 항목 하나를 읽지 못한 것은 {@code skipped} 로 센다. 그 밖의 실패는 실행을 예외로 끝낸다(호출자 — 트리거
     * — 가 다음 실행에 맡긴다): 둘러보기가 흡수하지 못한 입출력 오류(예: 임시 영역 목록을 읽지 못함)는 {@link UncheckedIOException}, 행 질의
     * (활성 행 묶음·빈 표 브레이크)의 DB 오류는 그 런타임 예외 — 그때까지 지운 파일은 그대로이고 브레이크 질의가 실패하면 아무것도 지우지
     * 않았다.
     */
    public OrphanCleanupReport run() {
        Instant started = clock.instant();
        Run run = new Run(started.minus(settings.gracePeriod()));
        try {
            storage.scan(run);
        } catch (IOException e) {
            throw new UncheckedIOException("첨부 저장소를 둘러보지 못했다", e);
        }
        run.flush();
        OrphanCleanupReport report = run.report();
        if (report.storageRootUnreadable()) {
            log.warn("orphan-cleanup: storage root unreadable (missing, not a directory or no permission) — nothing "
                    + "scanned or deleted; retried next run");
        }
        log.info("orphan-cleanup run: dryRun={}, deletionRefused={}, storageRootUnreadable={}, cutoff={}, scanned={}, "
                        + "keptActive={}, keptYoung={}, deleted={}, wouldDelete={}, deferred={}, skipped={}, failed={}, {} ms",
                report.dryRun(), report.deletionRefused(), report.storageRootUnreadable(), report.cutoff(),
                report.scanned(), report.keptActive(), report.keptYoung(), report.deleted(), report.wouldDelete(),
                report.deferred(), report.skipped(), report.failed(),
                Duration.between(started, clock.instant()).toMillis());
        return report;
    }

    /**
     * 정확히 {@link StorageKeys#forAttachment} 의 모양인가 — 마지막 조각이 정규형 UUID 이고 앞 두 조각이 그 끝 4글자. 형식 규칙
     * ({@link StorageKeys#isValid})보다 좁다: 서버가 만든 적 없는 이름(예: 소문자 {@code notes.txt})은 행이 없어도 지우지 않는다.
     */
    static boolean isAttachmentKey(String key) {
        int slash = key.lastIndexOf('/');
        if (slash < 0) {
            return false;
        }
        try {
            return StorageKeys.forAttachment(UUID.fromString(key.substring(slash + 1))).equals(key);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * 실행 결과(수). {@code deleted + wouldDelete + failed} 와 지우기 직전 재확인에서 남긴 것(GONE·CHANGED·REFUSED — {@code skipped} 에 든다)의
     * 합이 상한 이하이고, 상한을 넘은 고아는 {@code deferred}.
     *
     * @param deletionRefused 빈 표 브레이크가 걸렸다 — {@code attachments} 표에 행이 없어 지우지 않고 {@code wouldDelete} 로만 셌다
     *                        (드라이런이 아닌 실행에서만 {@code true})
     * @param storageRootUnreadable 저장소 루트를 읽지 못했다(없음·권한·디렉터리가 아님) — 아무것도 둘러보지도 지우지도 않았다
     * @param scanned    둘러보기가 알린 일반 파일 수(저장 + 임시)
     * @param keptActive 활성 행이 있어 남긴 저장 파일
     * @param keptYoung  유예 시간 안이라 남긴 파일
     * @param deleted    지운 파일(드라이런이면 0)
     * @param wouldDelete 드라이런(또는 빈 표 브레이크)에서 지웠을 파일
     * @param deferred   상한을 넘어 다음 실행으로 미룬 고아
     * @param skipped    정리 대상이 될 수 없는 항목(모르는 이름·링크·일반 파일 아님) + 지우기 직전 재확인에서 남긴 것
     * @param failed     지우기가 실패한 파일
     */
    public record OrphanCleanupReport(boolean dryRun, boolean deletionRefused, boolean storageRootUnreadable,
            Instant cutoff, int scanned, int keptActive, int keptYoung, int deleted, int wouldDelete, int deferred,
            int skipped, int failed) {
    }

    /** 실행 한 번의 상태 — 둘러보기 콜백. 저장 파일은 묶음으로 모아 행을 묻는다. */
    private final class Run implements StorageInventory.Visitor {

        private final Instant cutoff;
        private final List<Entry> pending = new ArrayList<>();
        private int scanned;
        private int keptActive;
        private int keptYoung;
        private int acted;
        private int deleted;
        private int wouldDelete;
        private int deferred;
        private int skipped;
        private int failed;
        /** 빈 표 브레이크의 답 — {@code null} 이면 아직 묻지 않았다(실행마다 한 번, 첫 후보에서). */
        private Boolean tableHasRows;
        private boolean rootUnreadable;

        Run(Instant cutoff) {
            this.cutoff = cutoff;
        }

        @Override
        public void file(Entry entry) {
            scanned++;
            if (entry.area() == Area.STORED && !isAttachmentKey(entry.name())) {
                skipped++;
                return;
            }
            if (!entry.lastModified().isBefore(cutoff)) {
                keptYoung++; // 유예 시간 안 — 진행 중인 업로드일 수 있다
                return;
            }
            if (entry.area() == Area.STAGING) {
                orphan(entry);
                return;
            }
            pending.add(entry);
            if (pending.size() >= ActiveStorageKeys.MAX_BATCH) {
                flush();
            }
        }

        @Override
        public void skipped() {
            skipped++;
        }

        @Override
        public void rootUnreadable() {
            rootUnreadable = true; // 어댑터는 이것만 알리고 멈춘다 — WARN 은 run() 이 한 번
        }

        /** 모은 저장 파일의 활성 행을 쿼리 하나로 묻고, 활성 행이 없는 것만 고아로 넘긴다. */
        void flush() {
            if (pending.isEmpty()) {
                return;
            }
            List<Entry> batch = List.copyOf(pending);
            pending.clear();
            Set<String> active = activeKeys.activeAmong(batch.stream().map(Entry::name).toList());
            for (Entry entry : batch) {
                if (active.contains(entry.name())) {
                    keptActive++; // 살아 있는 첨부의 파일
                } else {
                    orphan(entry);
                }
            }
        }

        private void orphan(Entry entry) {
            if (acted >= settings.maxDeletionsPerRun()) {
                deferred++;
                return;
            }
            acted++;
            if (settings.dryRun()) {
                wouldDelete++;
                log.info("orphan-cleanup: would delete {} {} (dry run)", label(entry), entry.name());
                return;
            }
            if (deletionRefused()) { // 아래 try 밖 — 질의가 실패하면 실행이 실패하고 아무것도 지우지 않는다
                wouldDelete++;
                log.info("orphan-cleanup: would delete {} {} (deletion refused)", label(entry), entry.name());
                return;
            }
            try {
                Removal removal = storage.removeIfOlder(entry, cutoff);
                switch (removal) {
                    case DELETED -> {
                        deleted++;
                        log.info("orphan-cleanup: deleted {} {}", label(entry), entry.name());
                    }
                    case REFUSED -> {
                        skipped++;
                        log.warn("orphan-cleanup: refused to delete {} {} — not a regular file inside the storage root",
                                label(entry), entry.name());
                    }
                    case GONE, CHANGED -> skipped++;
                }
            } catch (IOException | RuntimeException e) {
                failed++;
                log.warn("orphan-cleanup: failed to delete {} {} ({}) — retried next run", label(entry), entry.name(),
                        e.getClass().getName());
            }
        }

        /** 빈 표 브레이크 — 처음 부를 때만 묻고 답을 둔다. 행이 없으면 WARN 한 줄(키·이름·경로 없음). */
        private boolean deletionRefused() {
            if (tableHasRows == null) {
                tableHasRows = activeKeys.hasAnyRow();
                if (!tableHasRows) {
                    log.warn("orphan-cleanup: deletion refused — the attachments table has no row at all (wrong or empty "
                            + "database?); this run only reports what it would delete");
                }
            }
            return !tableHasRows;
        }

        private static String label(Entry entry) {
            return entry.area() == Area.STAGING ? "staging file" : "storage key";
        }

        OrphanCleanupReport report() {
            return new OrphanCleanupReport(settings.dryRun(), Boolean.FALSE.equals(tableHasRows), rootUnreadable, cutoff,
                    scanned, keptActive, keptYoung, deleted, wouldDelete, deferred, skipped, failed);
        }
    }
}
