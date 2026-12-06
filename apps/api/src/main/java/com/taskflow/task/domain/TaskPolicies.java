package com.taskflow.task.domain;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workflow.domain.StatusCategory;
import java.time.Instant;
import java.time.LocalDate;
import java.util.OptionalLong;

/**
 * Task 규칙 — 상한(D-047·D-049·D-128 트리 깊이·자손), 일정(D-022), 의존성과 일정의 어긋남(D-022), 보드·타임라인 응답 상한(D-011·D-069), 완료 시각(D-015),
 * 지연·마감 임박(D-026a), 칸반 열 안 순서(스키마 명세 §4). 순수 Java(D-029).
 */
public final class TaskPolicies {

    /** 부모 Task 당 하위 Task — <b>보관된 하위 Task 포함</b>(계약 README §4.1, D-049). 넘으면 422 {@code LIMIT_EXCEEDED}. */
    public static final int MAX_SUBTASKS_PER_PARENT = 200;

    /**
     * Task 트리의 최대 단계 수 — 깊이 0..4(최상위 = 깊이 0 = 1단계, D-128·FR-367). 옮기거나 만드는 Task 의 하위 트리 가장 깊은 곳이 이
     * 안에 들어야 한다(새 부모 깊이 + 1 + 하위 트리 높이 ≤ {@code MAX_DEPTH - 1}). 넘으면 422 {@code INVALID_PARENT_TASK}(트리 모양 규칙 —
     * {@code LIMIT_EXCEEDED} 아님). 판정은 {@link TaskHierarchy}.
     */
    public static final int MAX_DEPTH = 5;

    /**
     * Task 당 <b>보관되지 않은</b> 자손 — 뿌리를 포함한 하위 트리 ≤ 2,000 = {@link #MAX_VIEW_TASKS}(D-128): 한 하위 트리가 늘 보드·타임라인·
     * 트리 한 응답에 들고 보관 연쇄 크기가 묶인다. 생성·이동해 들어올 때 새 사슬의 <b>뿌리</b> 기준으로 본다(뿌리가 지키면 사슬의 모든 Task 가
     * 지킨다) — 같은 뿌리 안의 이동·최상위로 옮기기·복원은 보지 않는다. 넘으면 422 {@code LIMIT_EXCEEDED}.
     */
    public static final int MAX_ACTIVE_DESCENDANTS = 1_999;

    /** Task 참여자 — 요청 목록 길이(본문만으로 판정 → 400 {@code TOO_LONG}, D-047). */
    public static final int MAX_PARTICIPANTS = 50;

    /** 새 {@code position} 의 간격 — 열 끝 = 그 열의 최댓값 + 65,536(빈 열이면 65,536, 스키마 명세 §4). */
    public static final long POSITION_STEP = 65_536L;

    /**
     * Task 당 의존성(선행 + 후행, <b>상대가 보관된 것 포함</b> — 계약 README §4.1, D-049). 추가할 때 경로 Task·선행 Task 양쪽을 본다
     * (새 의존성은 두 목록에 모두 나타난다). 넘으면 422 {@code LIMIT_EXCEEDED}. 완전 삭제가 없어 찬 상한은 풀리지 않는다(수용).
     */
    public static final int MAX_DEPENDENCIES_PER_TASK = 100;

    /**
     * 보드·타임라인 한 응답에 담는 Task 수 — <b>응답 상한</b>이지 데이터 상한이 아니다(D-011·D-048 A-04): 넘으면 정렬 순서로 앞에서부터
     * 이만큼만 담고 {@code truncated = true}. 프로젝트의 활성 Task 수는 제한하지 않는다(생성·복원은 이 수 때문에 거부되지 않는다).
     */
    public static final int MAX_VIEW_TASKS = 2_000;

    /**
     * 타임라인 한 응답에 담는 의존성 간선 수 — {@link #MAX_VIEW_TASKS} 와 같은 <b>응답 상한</b>(D-069 P5-S-04 — D-048 A-04 원칙): 응답에
     * 담긴 Task 사이의 간선을 의존성 {@code id} 순(생성 순)으로 앞에서부터 이만큼만 담고 넘으면 {@code truncated = true}, 일정 경고
     * ({@code warnings})는 담긴 간선에서만 계산한다. Task 2,000 × Task 당 의존성 100 이 허용하는 그래프에서는 간선·경고가 각 10만 건 가까이
     * (응답 약 40 MB) 되었다. 프로젝트의 의존성 수는 제한하지 않는다 — 보관된 Task 의 간선은 지울 수 없어(409 {@code TASK_ARCHIVED})
     * 데이터 상한은 오래된 프로젝트를 영구히 막을 수 있다.
     */
    public static final int MAX_TIMELINE_DEPENDENCIES = 5_000;

    private TaskPolicies() {
    }

    /**
     * 의존성과 일정이 어긋나는가 (D-022, ADR-009 §3.3, 계약 {@code TaskDependency.scheduleConflict}·{@code TimelineWarning}) — 후행의
     * 시작일이 선행의 마감일보다 <b>이르면</b> 참. 둘 중 하나라도 없으면 거짓, 같은 날도 거짓(날짜 단위 FS 는 같은 날 이어서 시작을 허용).
     * 막지 않고 경고만 한다 — 자동 일정 조정은 없다.
     */
    public static boolean isScheduleConflict(LocalDate predecessorDueDate, LocalDate successorStartDate) {
        return predecessorDueDate != null && successorStartDate != null
                && successorStartDate.isBefore(predecessorDueDate);
    }

    /**
     * 일정 (D-022, 계약 {@code INVALID_SCHEDULE}): 둘 다 있으면 시작일 ≤ 마감일(같은 날 허용). 두 날짜를 모두 요청에 보낸 경우도 422 다
     * (승인된 예외 E-3 — D-049). 수정은 변경 후 값(보내지 않은 쪽은 저장된 값)으로 판정한다.
     *
     * @throws DomainException 422 {@code INVALID_SCHEDULE}
     */
    public static void requireValidSchedule(LocalDate startDate, LocalDate dueDate) {
        if (!isValidSchedule(startDate, dueDate)) {
            throw new DomainException(ErrorCode.INVALID_SCHEDULE, ErrorCode.INVALID_SCHEDULE.defaultDetail());
        }
    }

    public static boolean isValidSchedule(LocalDate startDate, LocalDate dueDate) {
        return startDate == null || dueDate == null || !startDate.isAfter(dueDate);
    }

    /**
     * 상태가 바뀐 뒤의 {@code completed_at} (D-015, {@code ck_tasks__completed_at_matches_category}): DONE 카테고리로
     * <b>들어가면</b> {@code now}, DONE 에서 다른 DONE 상태로 옮기면 처음 완료 시각 그대로, DONE 이 아니면 null.
     */
    public static Instant completedAt(StatusCategory previousCategory, Instant previousCompletedAt,
            StatusCategory nextCategory, Instant now) {
        if (nextCategory != StatusCategory.DONE) {
            return null;
        }
        return previousCategory == StatusCategory.DONE && previousCompletedAt != null ? previousCompletedAt : now;
    }

    /** 아직 끝나지 않은 카테고리인가 — 지연·마감 임박 판정 대상(DONE·CANCELLED 제외, D-015). */
    public static boolean isOpen(StatusCategory category) {
        return category == StatusCategory.NOT_STARTED || category == StatusCategory.IN_PROGRESS;
    }

    /** 지연 — {@code dueDate < today} 이고 끝나지 않음(계약 {@code TaskSummary.overdue}). */
    public static boolean isOverdue(LocalDate dueDate, StatusCategory category, LocalDate today) {
        return dueDate != null && isOpen(category) && dueDate.isBefore(today);
    }

    /**
     * 마감 임박 — {@code today ≤ dueDate ≤ today + dueSoonDays}(경계 포함) 이고 끝나지 않음(D-026a, 계약 {@code TaskSummary.dueSoon}).
     * {@link #isOverdue} 와 동시에 참이 되지 않는다.
     */
    public static boolean isDueSoon(LocalDate dueDate, StatusCategory category, LocalDate today, int dueSoonDays) {
        return dueDate != null && isOpen(category) && !dueDate.isBefore(today)
                && !dueDate.isAfter(today.plusDays(dueSoonDays));
    }

    /**
     * 날짜 구간 — 시작·마감(둘 다 null 이면 "날짜 없음"). 요약 Task 집계(D-129)의 입력과 결과.
     */
    public record DateRange(LocalDate start, LocalDate due) {

        /** 날짜 없음 — 날짜 있는 자식이 없는 요약의 결과(둘 다 null). */
        public static final DateRange NONE = new DateRange(null, null);
    }

    /**
     * 요약 Task 의 날짜(D-129 — 순수 정의): 시작 = 보관되지 않은 자식들 구간의 최솟값, 마감 = 최댓값. 자식 하나의 구간은 날짜 하나뿐이면
     * 그날 하루({@code [start, start]}·{@code [due, due]}), 날짜가 없는 자식은 무시한다. 날짜 있는 자식이 없으면(자식이 없거나 모두 날짜
     * 없음) {@link DateRange#NONE}. 저장된 자식은 {@code start ≤ due}({@code ck_tasks__schedule})라 결과도 시작 ≤ 마감이다.
     */
    public static DateRange summaryRange(Iterable<DateRange> children) {
        LocalDate minStart = null;
        LocalDate maxStart = null;
        LocalDate minDue = null;
        LocalDate maxDue = null;
        for (DateRange child : children) {
            minStart = earlier(minStart, child.start());
            maxStart = later(maxStart, child.start());
            minDue = earlier(minDue, child.due());
            maxDue = later(maxDue, child.due());
        }
        return summaryRange(minStart, maxStart, minDue, maxDue);
    }

    /**
     * {@link #summaryRange(Iterable)} 의 집계 형태 — 자식들의 {@code MIN/MAX(start_date)}·{@code MIN/MAX(due_date)}(SQL 집계 한 문장이
     * 돌려주는 네 값, NULL 은 무시됨)에서 요약 구간을 만든다: 시작 = {@code min(minStart, minDue)}, 마감 = {@code max(maxDue, maxStart)}.
     * 자식마다 {@code start ≤ due} 이므로 이것은 자식마다 {@code [COALESCE(start, due), COALESCE(due, start)]} 를 만든 뒤의 최소·최대와 같다
     * — 두 날짜가 다 있는 자식의 마감은 그 자식의 시작보다 이르지 않아 최솟값을 끌어내리지 못하고(최대도 대칭), 날짜 하나뿐인 자식은 그날이
     * 그대로 들어간다(하루 구간). 넷 다 null 이면 {@link DateRange#NONE}.
     */
    public static DateRange summaryRange(LocalDate minStart, LocalDate maxStart, LocalDate minDue, LocalDate maxDue) {
        return new DateRange(earlier(minStart, minDue), later(maxDue, maxStart));
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isBefore(a) ? a : b;
    }

    private static LocalDate later(LocalDate a, LocalDate b) {
        return a == null ? b : b == null || !b.isAfter(a) ? a : b;
    }

    /** 열 끝에 놓을 {@code position} — 그 열(같은 상태)의 현재 최댓값(없으면 null) 다음. */
    public static long nextPosition(Long currentMax) {
        return currentMax == null ? POSITION_STEP : Math.addExact(currentMax, POSITION_STEP);
    }

    /** 형제 순서의 간격 — 맨 뒤 = 형제(보관 포함)의 최댓값 + 65,536, 형제가 없으면 65,536(D-130). */
    public static final long WBS_POSITION_STEP = 65_536L;

    /**
     * 형제 묶음 맨 뒤에 놓을 {@code wbs_position} — 같은 부모(최상위는 부모 없음)의 형제를 <b>보관된 것까지</b> 센 최댓값(없으면 null)
     * 다음(D-130 — 생성과 {@code updateTask} 의 부모 변경).
     *
     * <p>범위({@link #MAX_WBS_POSITION})는 보지 않는다 — 앱이 쓰는 값은 65,536 의 배수이거나({@code nextWbsPosition}·다시 매기기)
     * {@link #wbsPositionBetween} 이 범위 안에서 고른 값이라, 한 묶음의 최댓값이 상한의 65,536 안으로 오려면 맨 뒤 놓기가 약 2^37 번
     * 필요하다(실제로 닿지 않는다 — WBS-05 리뷰 R6). 그래도 넘으면 DB CHECK {@code ck_tasks__wbs_position_range} 가 막는다(조용히 저장되지
     * 않는다).
     */
    public static long nextWbsPosition(Long siblingMax) {
        return siblingMax == null ? WBS_POSITION_STEP : Math.addExact(siblingMax, WBS_POSITION_STEP);
    }

    /** {@code wbs_position} 범위 — DB CHECK {@code ck_tasks__wbs_position_range}(±2^53−1, JSON 정밀도 — D-130)와 같다. */
    public static final long MAX_WBS_POSITION = (1L << 53) - 1;

    /**
     * {@code moveTask} 가 놓을 {@code wbs_position} — 형제 묶음(보관 포함, 옮기는 Task 빼고 — D-130)에서 (wbs_position, id) 순으로 바로
     * 앞 형제({@code previous})와 바로 뒤 형제({@code next}) 사이. 둘 다 없으면(빈 묶음) 65,536, 앞이 없으면(맨 앞) 첫 형제 − 65,536, 뒤가
     * 없으면(맨 뒤) 마지막 형제 + 65,536, 둘 다 있으면 가운데 값(내림). 둘 사이에 정수가 없거나(간격 0·1 — 같은 값 포함) 범위를 벗어나면
     * 비어 있다 — 호출자가 그 형제 묶음 전체를 65,536 × 순위로 다시 매기고 새 이웃 값으로 다시 부른다(그때는 늘 자리가 있다).
     */
    public static OptionalLong wbsPositionBetween(Long previous, Long next) {
        if (previous == null && next == null) {
            return OptionalLong.of(WBS_POSITION_STEP);
        }
        if (previous == null) {
            return next - WBS_POSITION_STEP >= -MAX_WBS_POSITION ? OptionalLong.of(next - WBS_POSITION_STEP)
                    : OptionalLong.empty();
        }
        if (next == null) {
            return previous + WBS_POSITION_STEP <= MAX_WBS_POSITION ? OptionalLong.of(previous + WBS_POSITION_STEP)
                    : OptionalLong.empty();
        }
        if (next < previous) {
            throw new IllegalArgumentException("형제 순서가 거꾸로다: " + previous + " > " + next);
        }
        return next - previous >= 2 ? OptionalLong.of(previous + (next - previous) / 2) : OptionalLong.empty();
    }
}
