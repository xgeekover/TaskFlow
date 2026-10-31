package com.taskflow.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.SqlStatementCounter.Measured;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.TestApi;
import com.taskflow.support.api.TestApi.RegisteredUser;
import com.zaxxer.hikari.HikariDataSource;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * E-19 카운터 자체 검증 — 세는 범위가 "측정 중인 스레드의 문장"이고, MockMvc 요청이 그 스레드에서 돌아 요청 하나의 문장이 모두
 * 잡히는지(다른 스레드의 문장은 섞이지 않는지) 확인한다. 이것이 깨지면 {@code ListSqlStatementCountIntegrationTest} 의 비교가 의미를
 * 잃는다.
 */
class SqlStatementCounterTest extends IntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    MockMvc mockMvc;

    @Test
    void countsOnlyTheStatementsOfTheMeasuringThread() throws Exception {
        AtomicInteger fromOtherThread = new AtomicInteger();
        Measured<Integer> measured = SqlStatementCounter.measure(() -> {
            Thread other = new Thread(() -> fromOtherThread.set(jdbc.sql("SELECT 2").query(Integer.class).single()));
            other.start();
            other.join();
            jdbc.sql("SELECT 1").query(Integer.class).single();
            return jdbc.sql("SELECT :n").param("n", 3).query(Integer.class).single();
        });
        assertThat(fromOtherThread).as("다른 스레드의 문장도 실제로 실행됐다").hasValue(2);
        assertThat(measured.statements()).as("측정 스레드의 문장만, 실행 순서대로").containsExactly("SELECT 1", "SELECT ?");
        assertThat(SqlStatementCounter.measure(() -> "아무것도 안 함").count()).isZero();
    }

    @Test
    void aMockMvcRequestRunsOnTheTestThreadSoAllItsStatementsAreCounted() throws Exception {
        RegisteredUser user = new TestApi(mockMvc).register("sqlcount");
        Measured<ApiResponse> me = SqlStatementCounter.measure(() -> user.browser().get("/api/v1/auth/me"));
        me.result().expectStatus(200);
        assertThat(me.statements()).as("세션 읽기·저장과 사용자 조회 — 요청 하나의 문장: %s", me.statements())
                .anyMatch(sql -> sql.contains("users"))
                .anyMatch(sql -> sql.toUpperCase().contains("SPRING_SESSION"));
        Measured<ApiResponse> again = SqlStatementCounter.measure(() -> user.browser().get("/api/v1/auth/me"));
        assertThat(again.count()).as("같은 요청은 같은 수 — 결정적이다").isEqualTo(me.count());
    }

    @Test
    void theWrapperStillUnwrapsToThePool() throws Exception {
        assertThat(dataSource.unwrap(HikariDataSource.class)).isNotNull();
        assertThat(dataSource.isWrapperFor(HikariDataSource.class)).isTrue();
    }
}
