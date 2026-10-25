package com.taskflow.shared.presentation.web;

import java.util.UUID;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.InitBinder;

/**
 * 모든 컨트롤러의 경로·쿼리·폼 바인딩에서 UUID 를 계약 형식으로만 받는다 — {@link UuidFormatConfiguration} 참고.
 * 사용자 정의 편집기는 변환 서비스·기본 편집기보다 먼저 쓰이므로 느슨한 기본 변환으로 되돌아가지 않는다.
 */
@ControllerAdvice
public class UuidBindingAdvice {

    @InitBinder
    void strictUuids(WebDataBinder binder) {
        binder.registerCustomEditor(UUID.class, new UuidFormatConfiguration.StrictUuidEditor());
    }
}
