package com.taskflow.customfield;

import static com.taskflow.support.api.CustomFieldApi.createField;
import static com.taskflow.support.api.CustomFieldApi.createSelectField;
import static com.taskflow.support.api.CustomFieldApi.fieldsPath;
import static com.taskflow.support.api.CustomFieldApi.optionsPath;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.LockWaits;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TestApi;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 개수 상한의 집합 불변식 잠금 (ADR-011 §3.4 — 활성 필드 50 은 {@code projects} 행, 필드당 활성 옵션 100 은 그 필드 행, D-042,
 * README §4.1 "동시 요청이 경쟁해도 상한을 넘지 않아야 한다"). 결정적으로 잰다(타이밍 운에 기대지 않는다 — D-059): 별도 연결이 부모 행을
 * <b>공유</b> 잠금으로 쥔 동안 두 요청을 보낸다 — 배타 잠금을 얻으려는 요청만 기다린다(공유 잠금·FK 검사는 공유 잠금과 충돌하지 않으므로
 * 배타 잠금을 빼면 기다리지 않고 끝나 이 테스트가 실패한다). 놓으면 하나는 상한 안에서 성공하고 다른 하나는 잠근 뒤 다시 센 값으로
 * 422 {@code LIMIT_EXCEEDED}.
 */
class CustomFieldLockIntegrationTest extends IntegrationTest {

    private static final long RESPONSE_TIMEOUT_SECONDS = 90;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    private TestApi api;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        api = new TestApi(mockMvc);
        pool = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void stopPool() {
        pool.shutdownNow();
    }

    /** 활성 49개에서 동시에 둘 — 둘 다 프로젝트 행 배타 잠금을 기다리고, 하나 201·하나 422, 활성은 정확히 50. */
    @Test
    void concurrentFieldCreatesWaitForTheProjectRowAndNeverExceedFifty() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "cflock");
        IntStream.range(0, 49).forEach(i -> createField(world.manager1(), world.p1(), "base_" + i, "TEXT"));
        List<ApiResponse> responses;
        try (Blocker blocker = Blocker.share(dataSource, "SELECT id FROM projects WHERE id = ? LOCK IN SHARE MODE",
                world.p1())) {
            Future<ApiResponse> first = pool.submit(() -> world.manager1().browser().post(fieldsPath(world.p1()),
                    Map.of("fieldKey", "race_a", "name", "경쟁 A", "fieldType", "TEXT")));
            LockWaits.awaitAtLeast(1, "필드 생성이 프로젝트 행 배타 잠금을 기다려야 한다");
            Future<ApiResponse> second = pool.submit(() -> world.admin1().browser().post(fieldsPath(world.p1()),
                    Map.of("fieldKey", "race_b", "name", "경쟁 B", "fieldType", "NUMBER")));
            LockWaits.awaitAtLeast(2, "두 번째 생성도 프로젝트 행을 기다려야 한다");
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(responses).filteredOn(response -> response.status() == 422).singleElement()
                .satisfies(response -> assertThat(response.code()).isEqualTo("LIMIT_EXCEEDED"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM custom_field_definitions WHERE project_id = :p AND archived_at IS NULL")
                .param("p", world.p1Id()).query(Long.class).single()).isEqualTo(50);
    }

    /** 활성 옵션 99개에서 동시에 둘 — 둘 다 필드 행 배타 잠금을 기다리고, 하나 201·하나 422, 활성 옵션은 정확히 100. */
    @Test
    void concurrentOptionCreatesWaitForTheFieldRowAndNeverExceedOneHundred() throws Exception {
        ProjectWorld world = ProjectWorld.create(api, "cfoptlock");
        ApiResponse field = createSelectField(world.manager1(), world.p1(), "tags", "MULTI_SELECT",
                IntStream.range(0, 99).mapToObj(i -> "옵션 " + i).toList());
        String fieldId = field.json("$.id");
        List<ApiResponse> responses;
        try (Blocker blocker = Blocker.share(dataSource,
                "SELECT id FROM custom_field_definitions WHERE id = ? LOCK IN SHARE MODE", fieldId)) {
            Future<ApiResponse> first = pool.submit(() -> world.manager1().browser().post(optionsPath(fieldId),
                    Map.of("label", "경쟁 A")));
            LockWaits.awaitAtLeast(1, "옵션 추가가 필드 행 배타 잠금을 기다려야 한다");
            Future<ApiResponse> second = pool.submit(() -> world.admin1().browser().post(optionsPath(fieldId),
                    Map.of("label", "경쟁 B")));
            LockWaits.awaitAtLeast(2, "두 번째 옵션 추가도 필드 행을 기다려야 한다");
            blocker.release();
            responses = List.of(first.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS),
                    second.get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
        assertThat(responses).extracting(ApiResponse::status).containsExactlyInAnyOrder(201, 422);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM custom_field_options WHERE field_id = :f AND archived_at IS NULL")
                .param("f", UUID.fromString(fieldId)).query(Long.class).single()).isEqualTo(100);
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT position) FROM custom_field_options WHERE field_id = :f")
                .param("f", UUID.fromString(fieldId)).query(Long.class).single()).as("위치가 겹치지 않는다").isEqualTo(100);
    }

    /** 부모 행을 공유 잠금으로 쥐는 별도 연결(트랜잭션) — 닫으면 롤백. */
    private static final class Blocker implements AutoCloseable {

        private final Connection connection;

        private Blocker(Connection connection) {
            this.connection = connection;
        }

        static Blocker share(DataSource dataSource, String sql, String id) throws SQLException {
            Connection connection = dataSource.getConnection();
            connection.setAutoCommit(false);
            Blocker blocker = new Blocker(connection);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, id);
                try (ResultSet resultSet = statement.executeQuery()) {
                    assertThat(resultSet.next()).as("blocker 가 잠근 행: %s", sql).isTrue();
                }
            } catch (SQLException | RuntimeException e) {
                blocker.close();
                throw e;
            }
            return blocker;
        }

        void release() throws SQLException {
            connection.commit();
        }

        @Override
        public void close() throws SQLException {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }
}
