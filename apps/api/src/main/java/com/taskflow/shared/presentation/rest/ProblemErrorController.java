package com.taskflow.shared.presentation.rest;

import com.taskflow.shared.domain.ErrorCode;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 서블릿 컨테이너의 ERROR 디스패치(필터에서 난 예외, {@code sendError} — 예: 방화벽이 거부한 URL)도 problem+json 으로
 * 응답한다 (D-010). Boot 기본 {@code BasicErrorController} 를 대체한다. 직접 요청은 보안 체인이 거부하고,
 * ERROR 디스패치만 허용된다.
 */
@RestController
public class ProblemErrorController implements ErrorController {

    private static final Logger log = LoggerFactory.getLogger(ProblemErrorController.class);

    @RequestMapping("${spring.web.error.path:/error}")
    public ResponseEntity<Object> error(HttpServletRequest request) {
        int status = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) instanceof Integer value ? value : 500;
        ErrorCode code = Problems.codeForStatus(status);
        if (code == ErrorCode.INTERNAL_ERROR
                && request.getAttribute(RequestDispatcher.ERROR_EXCEPTION) instanceof Throwable failure) {
            log.error("Unhandled exception reached the error dispatch", failure);
        }
        return Problems.response(code, request);
    }
}
