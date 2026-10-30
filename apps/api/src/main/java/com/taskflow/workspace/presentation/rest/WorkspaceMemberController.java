package com.taskflow.workspace.presentation.rest;

import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.SortDirection;
import com.taskflow.shared.presentation.rest.PageResponse;
import com.taskflow.shared.presentation.rest.SortParameters;
import com.taskflow.shared.presentation.web.Actors;
import com.taskflow.shared.presentation.web.RequestOrigins;
import com.taskflow.workspace.application.WorkspaceMemberService;
import com.taskflow.workspace.application.WorkspaceViews.MemberPageQuery;
import com.taskflow.workspace.application.WorkspaceViews.MemberSort;
import com.taskflow.workspace.application.WorkspaceViews.MemberSortField;
import com.taskflow.workspace.presentation.rest.WorkspaceRequests.AddWorkspaceMemberRequest;
import com.taskflow.workspace.presentation.rest.WorkspaceRequests.UpdateWorkspaceMemberRequest;
import com.taskflow.workspace.presentation.rest.WorkspaceResponses.WorkspaceMemberResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 워크스페이스 구성원 (계약 {@code listWorkspaceMembers}·{@code addWorkspaceMember}·{@code updateWorkspaceMember}·
 * {@code removeWorkspaceMember}).
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/members")
public class WorkspaceMemberController {

    /** 계약 {@code WorkspaceMemberSort} 허용 필드와 항목 수 상한. */
    static final Set<String> SORT_FIELDS = Set.of("displayName", "email", "joinedAt");
    static final int MAX_SORT_KEYS = 3;

    private final WorkspaceMemberService memberService;

    public WorkspaceMemberController(WorkspaceMemberService memberService) {
        this.memberService = memberService;
    }

    /**
     * 구성원 페이지 — {@code q} 는 표시 이름·이메일 부분 일치(대소문자 무시). 정렬 기본 {@code displayName,asc}, 마지막 키는 항상 사용자
     * {@code id}(마지막 정렬 키와 같은 방향). 같은 필드를 다시 적으면 앞의 것이 이긴다.
     */
    @GetMapping
    PageResponse<WorkspaceMemberResponse> listWorkspaceMembers(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID workspaceId,
            @RequestParam(name = "q", required = false) @CodePointLength(min = 1, max = 100) String search,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            HttpServletRequest request) {
        // sort 는 @RequestParam 으로 받지 않는다 — 값 하나("email,desc")를 Spring 이 쉼표로 쪼갠다(SortParameters 참고).
        List<String> sort = SortParameters.read(request, "sort", SORT_FIELDS, MAX_SORT_KEYS);
        MemberPageQuery query = new MemberPageQuery(search, page, size, parseSort(sort));
        return PageResponse.of(memberService.list(Actors.require(actor).userId(), workspaceId, query),
                WorkspaceMemberResponse::from);
    }

    /** 가입된 사용자를 이메일로 추가 — OWNER·ADMIN, 역할 ADMIN·MEMBER. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    WorkspaceMemberResponse addWorkspaceMember(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID workspaceId, @Valid @RequestBody AddWorkspaceMemberRequest body,
            HttpServletRequest request) {
        return WorkspaceMemberResponse.from(memberService.add(Actors.require(actor).userId(), workspaceId, body.email(),
                body.role().toRole(), RequestOrigins.of(request)));
    }

    /** 역할 변경 — 구성원 행의 {@code version} 필수, 마지막 OWNER 보호(워크스페이스 행 잠금). */
    @PatchMapping("/{userId}")
    WorkspaceMemberResponse updateWorkspaceMember(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID workspaceId, @PathVariable UUID userId,
            @Valid @RequestBody UpdateWorkspaceMemberRequest body, HttpServletRequest request) {
        return WorkspaceMemberResponse.from(memberService.changeRole(Actors.require(actor).userId(), workspaceId, userId,
                body.role(), body.version(), RequestOrigins.of(request)));
    }

    /**
     * 구성원 제거(OWNER·ADMIN — OWNER 제거는 OWNER 만) 또는 본인 탈퇴. 그 워크스페이스의 모든 프로젝트·팀에서 함께 빠진다(한
     * 트랜잭션). 마지막 OWNER·PERSONAL·프로젝트 소유자는 422.
     */
    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeWorkspaceMember(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID workspaceId,
            @PathVariable UUID userId, HttpServletRequest request) {
        memberService.remove(Actors.require(actor).userId(), workspaceId, userId, RequestOrigins.of(request));
    }

    /** 검증을 통과한 {@code field[,asc|desc]} 목록 → 정렬 키(방향 기본 asc). */
    static List<MemberSort> parseSort(List<String> sort) {
        List<MemberSort> keys = new ArrayList<>();
        if (sort == null) {
            return keys;
        }
        Set<MemberSortField> seen = EnumSet.noneOf(MemberSortField.class);
        for (String item : sort) {
            String[] parts = item.split(",", 2);
            MemberSortField field = switch (parts[0]) {
                case "displayName" -> MemberSortField.DISPLAY_NAME;
                case "email" -> MemberSortField.EMAIL;
                case "joinedAt" -> MemberSortField.JOINED_AT;
                default -> throw new IllegalArgumentException("검증을 통과한 정렬 필드여야 한다: " + parts[0]);
            };
            SortDirection direction = parts.length > 1 && parts[1].equals("desc") ? SortDirection.DESC : SortDirection.ASC;
            if (seen.add(field)) {
                keys.add(new MemberSort(field, direction));
            }
        }
        return keys;
    }
}
