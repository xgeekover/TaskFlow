package com.taskflow.shared.infrastructure.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * JDBC 바인딩·매핑 헬퍼 (D-005, D-006, D-007). 모든 모듈의 {@code infrastructure.persistence} 가 쓴다.
 *
 * <h2>시간 — 반드시 이 헬퍼를 거친다</h2>
 * {@code Instant} 를 {@code JdbcClient.param(..)} 에 그대로 넘기지 않는다. MariaDB Connector/J 3.5.10 의
 * {@code InstantCodec} 은 URL 의 {@code connectionTimeZone}·{@code preserveInstants} 를 무시하고
 * <b>JVM 기본 시간대</b>로 벽시계 값을 만든다 — Asia/Seoul JVM 에서는 DATETIME(6) 에 UTC+9 값이 저장된다
 * (왕복 테스트가 이 동작을 고정해 둔다). 그래서 {@code Instant} 는 UTC {@code LocalDateTime} 으로 바꿔 바인딩하고,
 * 읽을 때도 {@code LocalDateTime} 으로 받아 UTC 로 해석한다. 드라이버는 {@code LocalDateTime} 을 시간대 변환 없이
 * 그대로 보낸다({@code pureLocalDateTime} 기본값 true).
 *
 * <h2>UUID·LocalDate</h2>
 * 그대로 바인딩한다. 드라이버가 UUID 는 문자열로, LocalDate 는 'YYYY-MM-DD' 로 변환 없이 보낸다.
 * 읽기는 아래 메서드로 한다 — MariaDB 네이티브 UUID 컬럼은 {@code getObject(col, UUID.class)} 로 매핑된다.
 */
public final class JdbcValues {

    private JdbcValues() {
    }

    /** {@code DATETIME(6)} 파라미터 값: UTC 벽시계, 마이크로초 미만은 버린다(컬럼 정밀도와 같게). */
    public static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    /** {@code DATETIME(6)} 컬럼을 UTC 로 해석해 읽는다. NULL 이면 null. */
    public static Instant getInstant(ResultSet rs, String column) throws SQLException {
        LocalDateTime value = rs.getObject(column, LocalDateTime.class);
        return value == null ? null : value.toInstant(ZoneOffset.UTC);
    }

    /** MariaDB {@code UUID} 컬럼을 읽는다. NULL 이면 null. */
    public static UUID getUuid(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, UUID.class);
    }

    /** {@code DATE} 컬럼을 읽는다. NULL 이면 null. */
    public static LocalDate getLocalDate(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }
}
