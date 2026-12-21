package com.taskflow.identity.infrastructure.security;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.shared.application.AuthenticatedUser;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 시스템 관리 영역 {@value #ADMIN_AREA_PATTERN} 의 문지기 (D-147) — 로그인했지만 시스템 관리자가 아닌 사용자의 요청을 404
 * {@code RESOURCE_NOT_FOUND}(없는 리소스와 같은 problem)로 끝낸다. 없는 관리 경로·없는 메서드도 같다(영역의 존재를 숨긴다).
 *
 * <ul>
 *   <li><b>자리</b>: 보안 체인 안, {@code AuthorizationFilter} 바로 뒤({@link SecurityConfiguration#securityFilterChain}). 그래서 CSRF 403·
 *       인증 401(비로그인 — 인가 규칙 {@code /api/v1/**} authenticated)이 먼저이고, 핸들러가 경로·쿼리·본문을 해석하기 전이라 그 404·400·415
 *       보다 먼저다(계약 README §2.2 의 예외). 체인 뒤의 {@code MultipartGateFilter}(415)보다도 먼저다.</li>
 *   <li><b>빈이 아니다</b>: 체인 설정 안에서 {@code new} 로 만든다. {@code Filter} 빈이면 Spring Boot 가 서블릿 필터로도 따로 등록해 체인 밖에서
 *       (인증 전에) 한 번 더 돈다.</li>
 *   <li><b>REQUEST 디스패치만</b>: ERROR·ASYNC 는 {@link OncePerRequestFilter} 기본값으로, FORWARD·INCLUDE 는 {@link #shouldNotFilter} 로
 *       건너뛴다 — 오류 응답을 만드는 서버 안의 디스패치를 다시 막지 않는다.</li>
 *   <li><b>판정</b>: {@link SystemAdminPolicy#isSystemAdmin} — 요청마다 사용자 행 하나를 기본 키로 읽는다. 응답은 {@link ProblemSecurityHandler}
 *       와 같은 방식(MVC 예외 처리기)으로 쓴다.</li>
 * </ul>
 * 관리 영역의 application 서비스는 첫 문장에서 {@link SystemAdminPolicy#requireSystemAdmin} 을 다시 부른다(이 필터가 빠져도 열리지 않게).
 */
final class SystemAdminAreaFilter extends OncePerRequestFilter {

    static final String ADMIN_AREA_PATTERN = "/api/v1/admin/**";

    private final RequestMatcher adminArea = PathPatternRequestMatcher.withDefaults().matcher(ADMIN_AREA_PATTERN);
    private final SystemAdminPolicy policy;
    private final ProblemSecurityHandler problems;

    SystemAdminAreaFilter(SystemAdminPolicy policy, ProblemSecurityHandler problems) {
        this.policy = policy;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getDispatcherType() != DispatcherType.REQUEST || !adminArea.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (policy.isSystemAdmin(currentUserId())) {
            chain.doFilter(request, response);
            return;
        }
        problems.resolve(request, response,
                new DomainException(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND.defaultDetail()),
                HttpServletResponse.SC_NOT_FOUND);
    }

    /** 인증된 주체의 사용자 ID — 없거나 다른 형식이면 null(관리자 아님). */
    private static UUID currentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return user.userId();
        }
        return null;
    }
}
