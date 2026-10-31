package com.taskflow.support;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * 실행한 SQL 문장 수 (테스트 전략 E-19, NFR-124 "목록·집계 SQL 수가 결과 행 수에 비례하지 않는다").
 *
 * <p>테스트 컨텍스트의 {@link DataSource} 빈은 {@link IntegrationTestBoundaries} 가 이 래퍼로 감싼다(E-7 — 공용 구성, 컨텍스트 하나).
 * 래퍼는 연결에서 만든 {@code Statement}·{@code PreparedStatement}·{@code CallableStatement} 의 {@code execute*} 호출을 센다 — 새
 * 의존성 없이 JDK 프록시로. 세는 것은 {@link #measure} 안에서 <b>그 스레드가</b> 실행한 문장뿐이다(평소에는 스레드 변수 확인만).
 * MockMvc 요청은 필터 체인(Spring Session JDBC 의 세션 읽기·저장 포함)부터 컨트롤러·저장소까지 테스트 스레드에서 동기로 돌므로 그
 * 스레드의 수가 요청 하나의 수다 — 스케줄러 등 다른 스레드의 문장은 세지 않는다({@code SqlStatementCounterTest} 가 확인한다).
 * 요청마다 일정한 문장(세션·인증)은 그대로 두고 결과 20행·100행 요청의 수를 비교해 판정한다.
 */
public final class SqlStatementCounter {

    private static final ThreadLocal<List<String>> RECORDING = new ThreadLocal<>();
    private static final int SQL_PREVIEW_LENGTH = 160;

    private SqlStatementCounter() {
    }

    /** {@code action} 을 실행하는 동안 이 스레드가 실행한 SQL 문장을 모은다(겹쳐 부르면 안쪽만 센다). */
    public static <T> Measured<T> measure(ThrowingSupplier<T> action) throws Exception {
        List<String> outer = RECORDING.get();
        List<String> statements = new ArrayList<>();
        RECORDING.set(statements);
        try {
            T result = action.get();
            return new Measured<>(result, List.copyOf(statements));
        } finally {
            if (outer == null) {
                RECORDING.remove();
            } else {
                RECORDING.set(outer);
            }
        }
    }

    /** 이미 감쌌으면 그대로 돌려준다. */
    static DataSource wrap(DataSource target) {
        return target instanceof CountingDataSource ? target : new CountingDataSource(target);
    }

    @FunctionalInterface
    public interface ThrowingSupplier<T> {

        T get() throws Exception;
    }

    /**
     * 측정 결과 — 실행 순서의 SQL(공백을 줄인 앞부분).
     *
     * @param statements 실행한 문장
     */
    public record Measured<T>(T result, List<String> statements) {

        public int count() {
            return statements.size();
        }

        /** 같은 문장이 몇 번 실행됐는가(처음 나온 순서) — N+1 이면 한 문장이 행 수만큼 나온다. */
        public Map<String, Integer> histogram() {
            Map<String, Integer> histogram = new LinkedHashMap<>();
            statements.forEach(sql -> histogram.merge(sql, 1, Integer::sum));
            return histogram;
        }
    }

    private static void record(String sql) {
        List<String> statements = RECORDING.get();
        if (statements != null) {
            String compact = sql == null ? "<batch>" : sql.strip().replaceAll("\\s+", " ");
            statements.add(compact.length() <= SQL_PREVIEW_LENGTH ? compact
                    : compact.substring(0, SQL_PREVIEW_LENGTH) + "…");
        }
    }

    /** 연결을 세는 프록시로 감싸 내준다 — 나머지(unwrap 포함)는 원래 DataSource 에 맡긴다. */
    private static final class CountingDataSource extends DelegatingDataSource {

        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return countingConnection(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return countingConnection(super.getConnection(username, password));
        }
    }

    private static Connection countingConnection(Connection target) {
        return (Connection) Proxy.newProxyInstance(SqlStatementCounter.class.getClassLoader(),
                new Class<?>[] {Connection.class}, new ConnectionHandler(target));
    }

    /** {@code createStatement}·{@code prepareStatement}·{@code prepareCall} 의 결과를 세는 프록시로 감싼다. */
    private record ConnectionHandler(Connection target) implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            switch (method.getName()) {
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "SqlStatementCounter(" + target + ")";
                default:
                    break;
            }
            Object result = delegate(target, method, args);
            String name = method.getName();
            if (result instanceof Statement statement && (name.equals("createStatement")
                    || name.equals("prepareStatement") || name.equals("prepareCall"))) {
                String sql = name.equals("createStatement") ? null : (String) args[0];
                return Proxy.newProxyInstance(SqlStatementCounter.class.getClassLoader(),
                        new Class<?>[] {method.getReturnType()}, new StatementHandler(statement, sql, (Connection) proxy));
            }
            return result;
        }
    }

    /** {@code execute*} 한 번 = 문장 하나(배치는 한 번). */
    private record StatementHandler(Statement target, String preparedSql, Connection connection)
            implements InvocationHandler {

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            switch (name) {
                case "equals":
                    return proxy == args[0];
                case "hashCode":
                    return System.identityHashCode(proxy);
                case "toString":
                    return "SqlStatementCounter(" + target + ")";
                case "getConnection":
                    return connection;
                default:
                    break;
            }
            if (name.startsWith("execute")) {
                String sql = preparedSql;
                if (sql == null && args != null && args.length > 0 && args[0] instanceof String text) {
                    sql = text;
                }
                record(sql);
            }
            return delegate(target, method, args);
        }
    }

    private static Object delegate(Object target, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
