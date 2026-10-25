package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.ZoneId;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;

/**
 * D-045 P-05: 백엔드 테스트 JVM 의 기본 시간대는 {@code Asia/Seoul} 로 고정된다({@code build.gradle} 의 test 태스크가
 * {@code user.timezone} 을 넘긴다). 서버 기본(UTC)과 달라서 기본 시간대를 잘못 쓰면 9시간 차이로 드러나고, CI(UTC)와
 * 로컬의 결과가 같아진다. 이 설정이 빠지면 이 테스트가 알려 준다(IDE 에서 Gradle 을 거치지 않고 실행하면 실패할 수 있다).
 */
class TestJvmDefaultTimeZoneTest {

    @Test
    void testJvmDefaultTimeZoneIsAsiaSeoul() {
        assertThat(System.getProperty("user.timezone")).isEqualTo("Asia/Seoul");
        assertThat(TimeZone.getDefault().getID()).isEqualTo("Asia/Seoul");
        assertThat(ZoneId.systemDefault()).isEqualTo(ZoneId.of("Asia/Seoul"));
    }
}
