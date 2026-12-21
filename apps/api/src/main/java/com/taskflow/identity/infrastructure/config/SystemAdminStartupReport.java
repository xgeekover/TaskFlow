package com.taskflow.identity.infrastructure.config;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.identity.application.SystemAdminPolicy.ConfigurationSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

/**
 * 기동 보고 한 줄 (D-147) — 설정된 시스템 관리자 주소의 <b>수</b>와 그중 아직 계정이 없는 주소의 수. 주소는 남기지 않는다.
 *
 * <p>목록에 있지만 가입하지 않은 주소는 그 주소로 누군가 가입하는 순간 관리자가 된다(이메일 인증이 없다 — 사용자 결정 Q2). 그런 주소가 있으면
 * WARN 으로 알려 운영자가 "먼저 가입, 그다음 목록, 그다음 재시작" 순서를 지켰는지 볼 수 있게 한다. 기동이 끝난 뒤({@link ApplicationReadyEvent}
 * — Flyway 가 스키마를 만든 뒤) 한 번 돈다. {@code @EventListener} 가 아니라 인터페이스로 받는다(AR-11a 는 모듈 사이 이벤트 리스너 규칙이다).
 */
@Component
class SystemAdminStartupReport implements ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(SystemAdminStartupReport.class);

    private final SystemAdminPolicy policy;

    SystemAdminStartupReport(SystemAdminPolicy policy) {
        this.policy = policy;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        report();
    }

    /** 보고 한 줄을 남긴다(테스트가 직접 부른다). */
    void report() {
        ConfigurationSummary summary = policy.configurationSummary();
        String line = line(summary);
        if (summary.withoutAccount() > 0) {
            log.warn(line);
        } else {
            log.info(line);
        }
    }

    /** 보고 문장 — 수만 담는다. */
    static String line(ConfigurationSummary summary) {
        if (summary.configured() == 0) {
            return "System administrators (TASKFLOW_SYSTEM_ADMIN_EMAILS): 0 configured entries, 0 without an account"
                    + " - no system administrator.";
        }
        String line = "System administrators (TASKFLOW_SYSTEM_ADMIN_EMAILS): " + summary.configured()
                + " configured entries, " + summary.withoutAccount() + " without an account";
        return summary.withoutAccount() > 0
                ? line + " - an account registered later with a listed address becomes a system administrator"
                        + " (register first, then list, then restart)."
                : line + ".";
    }
}
