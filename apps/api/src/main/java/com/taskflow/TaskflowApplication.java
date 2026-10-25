package com.taskflow;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * {@code UserDetailsServiceAutoConfiguration} 은 제외한다: 사용자 저장소가 없으면 Boot 가 메모리 사용자 "user" 를 만들고
 * 생성한 비밀번호를 WARN 로그에 남긴다 — 비밀번호를 로그에 남기지 않는다는 규칙(CLAUDE.md §5) 위반이다.
 * 실제 사용자 조회는 Phase 2(identity)에서 구현한다.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class TaskflowApplication {

    public static void main(String[] args) {
        SpringApplication.run(TaskflowApplication.class, args);
    }
}
