package com.taskflow.performance;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.taskflow.wiki.application.WikiPageService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 위키 트리 구조 변경 잠금의 비용 (W4 리뷰 R1 — ADR-013 §3.3, architecture-overview §7.3 L3a). 생성·이동·휴지통은 워크스페이스 행 배타 잠금 →
 * 살아 있는 페이지 행 전부 {@code FOR UPDATE} 를 쥐므로, 한도(2,000 페이지) 가까운 워크스페이스에서 그 시간과 그동안 같은 워크스페이스의 이름
 * 바꾸기(페이지 행 하나 UPDATE)가 얼마나 기다리는지를 기록한다. 게이트 아님({@code @Tag("performance")} — {@code ./gradlew perfTest}).
 *
 * <ul>
 *   <li>시드(SQL): 루트 20 · 1단 180(루트마다 9) · 2단 잎 1,750(1단마다 9~10) = 1,950. 생성 50회(워밍업 5 + 측정 45)로 2,000 이 된다 — 이동·
 *       이름 바꾸기는 2,000 에서, 휴지통 50회는 잎을 하나씩 보내 살아 있는 페이지 2,000 → 1,950(행은 2,000 그대로 — 한도는 휴지통을 센다).</li>
 *   <li>이동: 잎 하나를 두 1단 부모 사이에서 왕복(맨 앞 — 원래·대상 형제를 다시 매긴다). 이름 바꾸기 기준: 다른 잎 하나를 혼자.</li>
 *   <li>동시 이름 바꾸기: 이동을 보내고 {@code 0..}{@value #MAX_OFFSET_MS} ms 뒤(1 ms 간격, 간격마다 {@value #ROUNDS_PER_OFFSET}회) 다른
 *       사용자가 같은 워크스페이스의 다른 잎 이름을 바꾼다. 회차마다 서버의 {@code Innodb_row_lock_waits}·{@code Innodb_row_lock_time}(ms 단위
 *       정수) 증가분을 남긴다 — 행 잠금을 실제로 기다렸는지. ({@code information_schema.INNODB_TRX} 는 PROCESS 권한이 필요하고 0.1 s 마다만
 *       새로 고쳐져 몇 ms 짜리 트랜잭션을 볼 수 없다.) 기다림 ≈ 동시 이름 바꾸기 시간 − 혼자 이름 바꾸기 p50.</li>
 * </ul>
 */
class WikiTreeLockContentionPerformanceTest extends PerformanceTestBase {

    private static final int ROOTS = 20;
    private static final int LEVEL_ONE = 180;
    private static final int SEEDED = 1_950;
    private static final int WARMUP = 5;
    private static final int RUNS = 45;
    private static final int MAX_OFFSET_MS = 10;
    private static final int ROUNDS_PER_OFFSET = 4;
    private static final String FIXTURE_TIME = "2026-11-24 00:00:00.000000"; // 픽스처 시각(UTC 문자열 — 시간대 변환 없음)

    private RegisteredUser owner;
    private RegisteredUser editor;
    private String workspaceId;
    private final List<UUID> levelOne = new ArrayList<>();
    private final List<UUID> leaves = new ArrayList<>();
    private int moves;

    @BeforeAll
    void seedWorkspace() {
        report = new PerformanceReport(getClass().getSimpleName(),
                "위키 트리 구조 변경 잠금 — 2,000 페이지 워크스페이스의 생성·이동·휴지통과 동시 이름 바꾸기 대기 (W4 리뷰 R1, ADR-013 §3.3)");
        report.environment(PerformanceEnvironment.describe(jdbcTemplate));
        TestApi api = new TestApi(mockMvc);
        owner = api.register("perf-wikilock-owner");
        editor = api.register("perf-wikilock-editor");
        workspaceId = ProjectWorld.createWorkspace(owner, "perf 위키 잠금");
        ProjectWorld.addWorkspaceMember(owner, workspaceId, editor, "MEMBER");
        long started = System.nanoTime();
        insertTree();
        jdbcTemplate.execute("ANALYZE TABLE wiki_pages");
        report.seed(String.format(Locale.ROOT, "워크스페이스 1개: 루트 %d · 1단 %d · 2단 잎 %,d = %,d 페이지(SQL, %.1f s) — 생성 측정 뒤 2,000",
                ROOTS, LEVEL_ONE, leaves.size(), SEEDED, (System.nanoTime() - started) / 1e9));
    }

    @AfterAll
    void writeReport() {
        if (report != null) {
            report.write();
        }
    }

    @Test
    void structuralChangesAndAConcurrentRenameAtTwoThousandPages() throws Exception {
        HttpBrowser structure = login(owner);
        HttpBrowser renamer = login(editor);
        standardTable("구조 변경과 이름 바꾸기 — 순차, 실제 HTTP");

        Sample create = measure("createWikiPage", WARMUP, RUNS, 201, i -> structure.postJson(
                "/api/v1/workspaces/" + workspaceId + "/wiki/pages",
                "{\"title\":\"perf 생성 " + i + "\",\"parentId\":\"" + levelOne.get(i % LEVEL_ONE) + "\"}"));
        assertThat(livePages()).as("생성 뒤 살아 있는 페이지").isEqualTo(SEEDED + WARMUP + RUNS);
        record("생성 — 살아 있는 1,950→2,000, 1단 아래 맨 뒤", create, "기록", "201 · 살아 있는 " + livePages());

        UUID mover = leaves.get(0);
        Sample move = measure("moveWikiPage", WARMUP, RUNS, 200, i -> structure.postJson(
                "/api/v1/wiki/pages/" + mover + "/move", nextMoveBody()));
        record("이동 — 살아 있는 2,000, 잎 하나를 두 1단 부모 사이 왕복(맨 앞)", move, "기록", "200 · 살아 있는 " + livePages());

        UUID renamed = leaves.get(1);
        long[] version = {0};
        Sample renameAlone = measure("updateWikiPage", WARMUP, RUNS, 200, i -> rename(renamer, renamed, version, "혼자 " + i));
        record("이름 바꾸기 — 혼자(기준), 살아 있는 2,000", renameAlone, "기록", "200 · version " + version[0]);

        List<Round> rounds = renameWhileMoving(structure, renamer, renamed, version);

        Sample trash = measure("trashWikiPage", WARMUP, RUNS, 200, i -> structure.postJson(
                "/api/v1/wiki/pages/" + leaves.get(10 + i) + "/trash", "{\"version\":0}"));
        record("휴지통 — 잎 하나씩, 살아 있는 2,000→1,950", trash, "기록", "200 · 살아 있는 " + livePages());
        assertThat(livePages()).as("휴지통 뒤 살아 있는 페이지 — 2,000 − 50").isEqualTo(SEEDED);

        reportContention(rounds, renameAlone.latency());
    }

    /** 이동을 보내고 {@code offset} ms 뒤 이름 바꾸기 — 간격 0..{@link #MAX_OFFSET_MS} ms, 간격마다 {@link #ROUNDS_PER_OFFSET}회. */
    private List<Round> renameWhileMoving(HttpBrowser structure, HttpBrowser renamer, UUID renamed, long[] version)
            throws Exception {
        LoadAverage.awaitQuiet();
        System.gc();
        List<Round> rounds = new ArrayList<>();
        UUID mover = leaves.get(0);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            for (int offset = 0; offset <= MAX_OFFSET_MS; offset++) {
                for (int round = 0; round < ROUNDS_PER_OFFSET; round++) {
                    String body = nextMoveBody();
                    Map<String, Long> before = rowLockStatus();
                    long moveSent = System.nanoTime();
                    Future<HttpBrowser.Response> moving = pool.submit(
                            () -> structure.postJson("/api/v1/wiki/pages/" + mover + "/move", body));
                    long renameAt = moveSent + TimeUnit.MILLISECONDS.toNanos(offset);
                    while (System.nanoTime() < renameAt) {
                        Thread.onSpinWait();
                    }
                    long renameSent = System.nanoTime();
                    HttpBrowser.Response rename = rename(renamer, renamed, version, "동시 " + offset + "-" + round).expect(200);
                    HttpBrowser.Response moved = moving.get(60, TimeUnit.SECONDS).expect(200);
                    Map<String, Long> after = rowLockStatus();
                    rounds.add(new Round(offset, rename.nanos(), moved.nanos(),
                            after.get("Innodb_row_lock_waits") - before.get("Innodb_row_lock_waits"),
                            after.get("Innodb_row_lock_time") - before.get("Innodb_row_lock_time"),
                            renameSent + rename.nanos() >= moveSent + moved.nanos()));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return rounds;
    }

    private void reportContention(List<Round> rounds, Latency alone) {
        report.table("동시 이름 바꾸기 — 이동을 보내고 offset ms 뒤 다른 사용자가 같은 워크스페이스의 다른 잎 이름을 바꾼다 (offset 마다 "
                        + ROUNDS_PER_OFFSET + "회, 워밍업 없음)",
                "offset ms", "이름 바꾸기 p50 ms", "이름 바꾸기 최대 ms", "이동 p50 ms", "이동 최대 ms", "행 잠금 대기 회차",
                "Innodb_row_lock_time 합 ms", "이동보다 늦게 끝난 이름 바꾸기");
        for (int offset = 0; offset <= MAX_OFFSET_MS; offset++) {
            int at = offset;
            List<Round> group = rounds.stream().filter(round -> round.offsetMs() == at).toList();
            Latency renames = Latency.of(group.stream().mapToLong(Round::renameNanos).toArray());
            Latency moved = Latency.of(group.stream().mapToLong(Round::moveNanos).toArray());
            report.row(offset, PerformanceReport.ms(renames.p50()), PerformanceReport.ms(renames.max()),
                    PerformanceReport.ms(moved.p50()), PerformanceReport.ms(moved.max()),
                    group.stream().filter(round -> round.lockWaits() > 0).count() + "/" + group.size(),
                    group.stream().mapToLong(Round::lockTimeMs).sum(),
                    group.stream().filter(Round::renameFinishedLast).count() + "/" + group.size());
        }
        Latency all = Latency.of(rounds.stream().mapToLong(Round::renameNanos).toArray());
        List<Round> waited = rounds.stream().filter(round -> round.lockWaits() > 0).toList();
        report.note(String.format(Locale.ROOT, "이름 바꾸기 혼자 p50 %.1f ms · 이동 중(전체 %d회) p50 %.1f · p95 %.1f · 최대 %.1f ms → 기다림 추정"
                        + "(이동 중 − 혼자 p50) p50 %.1f · p95 %.1f · 최대 %.1f ms", alone.p50(), rounds.size(), all.p50(), all.p95(),
                all.max(), all.p50() - alone.p50(), all.p95() - alone.p50(), all.max() - alone.p50()));
        report.note(String.format(Locale.ROOT, "행 잠금 대기가 일어난 회차 %d/%d · Innodb_row_lock_time 합 %d ms · 회차 최대 %d ms (ms 정수 — 1 ms "
                        + "미만 대기는 0 으로 보인다; 대기한 쪽이 이름 바꾸기인지 이동인지는 구별하지 않는다)", waited.size(), rounds.size(),
                rounds.stream().mapToLong(Round::lockTimeMs).sum(), rounds.stream().mapToLong(Round::lockTimeMs).max().orElse(0)));
        report.note("구조 변경은 워크스페이스 행 배타 잠금 → 살아 있는 페이지 행 전부 FOR UPDATE(ADR-013 §3.3). 이름 바꾸기는 워크스페이스 행을 "
                + "잠그지 않지만 페이지 행 UPDATE 가 그 잠금과 부딪힌다 — 기다림은 구조 변경 트랜잭션의 남은 시간이다.");
    }

    /** 서버 전체 행 잠금 대기 누계({@code Innodb_row_lock_waits} 횟수, {@code Innodb_row_lock_time} ms) — PROCESS 권한이 필요 없다. */
    private Map<String, Long> rowLockStatus() {
        Map<String, Long> status = new HashMap<>();
        jdbcTemplate.query("SHOW GLOBAL STATUS WHERE Variable_name IN ('Innodb_row_lock_waits', 'Innodb_row_lock_time')",
                rs -> {
                    status.put(rs.getString(1), rs.getLong(2));
                });
        assertThat(status).containsOnlyKeys("Innodb_row_lock_waits", "Innodb_row_lock_time");
        return status;
    }

    private HttpBrowser.Response rename(HttpBrowser renamer, UUID pageId, long[] version, String title) {
        HttpBrowser.Response response = renamer.patchJson("/api/v1/wiki/pages/" + pageId,
                "{\"version\":" + version[0] + ",\"title\":\"perf 이름 " + title + "\"}");
        if (response.status() == 200) {
            version[0] = ((Number) response.json().read("$.version")).longValue();
        }
        return response;
    }

    /** 잎 {@code leaves[0]} 을 1단 {@code levelOne[1]}·{@code levelOne[2]} 사이에서 번갈아(처음 부모는 {@code levelOne[0]}) — 매번 실제 이동. */
    private String nextMoveBody() {
        UUID parent = levelOne.get(1 + moves++ % 2);
        return "{\"parentId\":\"" + parent + "\",\"afterPageId\":null}";
    }

    private int livePages() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wiki_pages WHERE workspace_id = ? AND deleted_at IS NULL", Integer.class, workspaceId);
        return count == null ? 0 : count;
    }

    /** 루트 {@link #ROOTS} · 1단 {@link #LEVEL_ONE} · 나머지는 1단 아래 잎(돌아가며) — 형제마다 position 0..n−1. */
    private void insertTree() {
        UUID rootKey = new UUID(0, 0);
        Map<UUID, Integer> nextPosition = new HashMap<>();
        List<UUID> roots = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < SEEDED; i++) {
            UUID id = ids.newId();
            UUID parent;
            if (i < ROOTS) {
                parent = null;
                roots.add(id);
            } else if (i < ROOTS + LEVEL_ONE) {
                parent = roots.get((i - ROOTS) % ROOTS);
                levelOne.add(id);
            } else {
                parent = levelOne.get((i - ROOTS - LEVEL_ONE) % LEVEL_ONE);
                leaves.add(id);
            }
            int position = nextPosition.merge(parent == null ? rootKey : parent, 1, Integer::sum) - 1;
            rows.add(new Object[] {id.toString(), workspaceId, parent == null ? null : parent.toString(), position, "perf " + i,
                    WikiPageService.EMPTY_DOCUMENT, owner.id().toString(), owner.id().toString(), FIXTURE_TIME, FIXTURE_TIME});
        }
        jdbcTemplate.batchUpdate("""
                INSERT INTO wiki_pages (id, workspace_id, parent_id, position, title, content, content_schema, created_by, updated_by,
                                        deleted_at, deleted_by, trash_root_id, version, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, NULL, NULL, NULL, 0, ?, ?)
                """, rows);
    }

    /** 동시 이름 바꾸기 한 회차 — 시간은 각 요청의 HTTP 시간, 잠금 대기는 서버 누계의 증가분. */
    private record Round(int offsetMs, long renameNanos, long moveNanos, long lockWaits, long lockTimeMs,
            boolean renameFinishedLast) {
    }
}
