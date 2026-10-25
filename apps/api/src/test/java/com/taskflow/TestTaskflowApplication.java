package com.taskflow;

import com.taskflow.support.TestcontainersConfiguration;
import org.springframework.boot.SpringApplication;

/**
 * 개발 실행 진입점: {@code ./gradlew bootTestRun} — Docker 만 있으면 compose 없이 Testcontainers MariaDB 로 API 를
 * 띄운다(포트 8090). 컨테이너는 JVM 이 끝나면 Ryuk 가 지운다.
 */
public class TestTaskflowApplication {

    public static void main(String[] args) {
        SpringApplication.from(TaskflowApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
