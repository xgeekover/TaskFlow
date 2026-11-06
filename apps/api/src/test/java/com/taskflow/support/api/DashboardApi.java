package com.taskflow.support.api;

import com.taskflow.support.api.TestApi.RegisteredUser;
import java.util.List;
import java.util.Map;

/**
 * 대시보드 오퍼레이션을 <b>실제 API 로</b> 부르는 테스트 단계(P7-T01) — 응답은 {@link Client} 가 계약으로 검증한다. 성공을 기대하는
 * 단계만 상태를 단언하고, 오류를 보려는 테스트는 {@code browser()} 로 직접 부른다. 쿼리 문자열은 부르는 쪽이 만든다({@code "?a=b&c=d"} 또는
 * 빈 문자열).
 */
public final class DashboardApi {

    public static final String OVERVIEW = "/api/v1/dashboard/overview";
    public static final String MY_TASKS = "/api/v1/dashboard/my-tasks";
    public static final String OVERDUE = "/api/v1/dashboard/overdue";

    private DashboardApi() {
    }

    public static String projectDashboardPath(String projectId) {
        return "/api/v1/dashboard/projects/" + projectId;
    }

    /** 통합 대시보드 요약(200 단언). */
    public static ApiResponse overview(RegisteredUser viewer) {
        return viewer.browser().get(OVERVIEW).expectStatus(200);
    }

    /** {@code workspaceId} 로 좁힌 요약(200 단언). */
    public static ApiResponse overview(RegisteredUser viewer, String workspaceId) {
        return viewer.browser().get(OVERVIEW + "?workspaceId=" + workspaceId).expectStatus(200);
    }

    /** 내 업무 페이지(200 단언) — {@code query} 는 {@code ""} 또는 {@code "?…"}. */
    public static ApiResponse myTasks(RegisteredUser viewer, String query) {
        return viewer.browser().get(MY_TASKS + query).expectStatus(200);
    }

    /** 지연 업무 페이지(200 단언) — {@code query} 는 {@code ""} 또는 {@code "?…"}. */
    public static ApiResponse overdue(RegisteredUser viewer, String query) {
        return viewer.browser().get(OVERDUE + query).expectStatus(200);
    }

    /** 프로젝트 대시보드(200 단언). */
    public static ApiResponse projectDashboard(RegisteredUser viewer, String projectId) {
        return viewer.browser().get(projectDashboardPath(projectId)).expectStatus(200);
    }

    /** 페이지 응답의 항목 ID(응답 순서). */
    public static List<String> itemIds(ApiResponse page) {
        return page.json("$.items[*].id");
    }

    /** 페이지 응답의 항목(응답 순서). */
    public static List<Map<String, Object>> items(ApiResponse page) {
        return page.json("$.items");
    }

    /** {@code totalElements}. */
    public static long totalElements(ApiResponse page) {
        return ((Number) page.json("$.totalElements")).longValue();
    }
}
