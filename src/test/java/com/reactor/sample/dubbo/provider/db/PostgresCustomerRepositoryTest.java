package com.reactor.sample.dubbo.provider.db;

import com.reactor.rust.dubbo.config.DubboApplicationProperties;
import com.reactor.sample.dubbo.provider.service.CustomerQueryServiceImpl;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

class PostgresCustomerRepositoryTest {
    private static final String SEGMENT_SQL = """
            select id, customer_no, full_name, segment, email, status, created_at, updated_at
            from sample_customers
            where segment = ?
            order by id
            limit ?
            """;

    @Test
    void rowQueryKeepsTheListQuerySqlBindingsNormalizationAndSingleExecution() {
        for (String segment : new String[]{null, " \t", " VIP "}) {
            for (int limit : new int[]{Integer.MIN_VALUE, 0, 1, 2, 101, Integer.MAX_VALUE}) {
                var listed = new JdbcProbe(0);
                var streamed = new JdbcProbe(0);
                repository(listed, 262144).findCustomersBySegment(segment, limit);
                assertEquals(0, repository(streamed, 262144).forEachCustomerBySegment(
                        segment, limit, row -> fail("unexpected row")));
                assertEquals(SEGMENT_SQL, streamed.sql);
                assertEquals(listed.sql, streamed.sql);
                assertEquals(listed.bindings, streamed.bindings);
                int bounded = Math.max(1, Math.min(limit, 100));
                assertEquals(Map.of(1, segment == null || segment.isBlank() ? "standard" : segment,
                        2, bounded), streamed.bindings);
                assertEquals(bounded, streamed.maxRows);
                assertEquals(bounded, streamed.fetchSize);
                assertEquals(1, listed.queries);
                assertEquals(1, streamed.queries);
                listed.assertClosed();
                streamed.assertClosed();
            }
        }
    }

    @Test
    void bothJsonEntryPointsWriteIdenticalRowsAndCloseJdbcBeforeReturningBytes() {
        var jsonJdbc = new JdbcProbe(2);
        var utf8Jdbc = new JdbcProbe(2);
        byte[] json = new CustomerQueryServiceImpl(repository(jsonJdbc, 262144)).findCustomersBySegmentJson(
                "{\"segment\":\"standard\",\"limit\":2}".getBytes(StandardCharsets.UTF_8));
        jsonJdbc.assertClosed();
        byte[] utf8 = new CustomerQueryServiceImpl(repository(utf8Jdbc, 262144)).findCustomersBySegmentUtf8(
                2, "standard".getBytes(StandardCharsets.UTF_8));
        utf8Jdbc.assertClosed();
        assertArrayEquals(json, utf8);
        String first = "{\"id\":1,\"customerNo\":\"C-1\",\"fullName\":\"\u00c7a\u011fr\u0131\\n\\\"\\\\\","
                + "\"segment\":\"standard\",\"email\":null,\"status\":\"active\","
                + "\"updatedAt\":\"2026-11-01T01:02:03.123456Z\"}";
        String second = first.replace("\"id\":1", "\"id\":2").replace("C-1", "C-2");
        assertEquals("{\"customers\":[" + first + "," + second + "]}", new String(json, StandardCharsets.UTF_8));
        assertEquals(1, jsonJdbc.queries);
        assertEquals(1, utf8Jdbc.queries);
    }

    @Test
    void applicationRowBoundDoesNotTrustDriverHintsOrRetainAResultList() {
        var jdbc = new JdbcProbe(150);
        var count = new AtomicInteger();
        assertEquals(100, repository(jdbc, 262144).forEachCustomerBySegment("standard", 999, row -> {
            assertEquals(count.incrementAndGet(), row.id());
            assertFalse(jdbc.rowsClosed);
            return true;
        }));
        assertEquals(100, count.get());
        assertEquals(100, jdbc.nextCalls);
        assertEquals(1, jdbc.queries);
        jdbc.assertClosed();
    }

    @Test
    void emptyAndByteOverflowPathsCloseWithoutRetryAndSubsequentQueryRecovers() {
        var empty = new JdbcProbe(0);
        assertEquals("{\"customers\":[]}", new String(new CustomerQueryServiceImpl(repository(empty, 1024))
                .findCustomersBySegmentUtf8(3, new byte[0]), StandardCharsets.UTF_8));
        empty.assertClosed();

        var jdbc = new JdbcProbe(3);
        jdbc.names = index -> index == 2 ? "\0".repeat(10000) : "small";
        var repository = repository(jdbc, 1024);
        assertEquals(1024, repository.customerQueryMaxPayloadBytes());
        var service = new CustomerQueryServiceImpl(repository);
        var failure = assertThrows(IllegalStateException.class,
                () -> service.findCustomersBySegmentUtf8(3, new byte[0]));
        assertTrue(failure.getCause().getMessage().contains("sample.native-provider.max-payload-bytes=1024"));
        assertEquals(1, jdbc.queries);
        assertEquals(2, jdbc.nextCalls);
        jdbc.assertClosed();

        jdbc.names = index -> "small";
        assertTrue(service.findCustomersBySegmentUtf8(3, new byte[0]).length < 1024);
        assertEquals(2, jdbc.queries);
        jdbc.assertClosed();
    }

    @Test
    void conversionFailureAndCallbackCancellationCloseResources() {
        var broken = new JdbcProbe(2);
        broken.failTimestamp = true;
        var failure = assertThrows(IllegalStateException.class,
                () -> repository(broken, 262144).forEachCustomerBySegment("standard", 2, row -> true));
        assertInstanceOf(SQLException.class, failure.getCause());
        assertEquals(1, broken.queries);
        broken.assertClosed();

        var cancelled = new JdbcProbe(5);
        assertEquals(1, repository(cancelled, 262144).forEachCustomerBySegment("standard", 5, row -> false));
        assertEquals(1, cancelled.nextCalls);
        cancelled.assertClosed();
    }

    @Test
    void invalidServiceInputsDoNotBorrowJdbc() {
        var jdbc = new JdbcProbe(1);
        var service = new CustomerQueryServiceImpl(repository(jdbc, 262144));
        assertThrows(IllegalArgumentException.class, () -> service.findCustomersBySegmentJson(null));
        assertThrows(IllegalArgumentException.class, () -> service.findCustomersBySegmentJson(new byte[4097]));
        assertThrows(IllegalArgumentException.class,
                () -> service.findCustomersBySegmentUtf8(1, new byte[]{(byte) 0xc3}));
        assertThrows(IllegalArgumentException.class,
                () -> service.findCustomersBySegmentUtf8(Long.MAX_VALUE, new byte[0]));
        assertEquals(0, jdbc.borrows);
    }

    private static PostgresCustomerRepository repository(JdbcProbe jdbc, int cap) {
        Properties properties = new Properties();
        properties.setProperty("sample.db.schema-init", "false");
        properties.setProperty("sample.native-provider.max-payload-bytes", Integer.toString(cap));
        return new PostgresCustomerRepository(jdbc.dataSource(), DubboApplicationProperties.from(properties));
    }

    private static final class JdbcProbe {
        final int total;
        final Map<Integer, Object> bindings = new HashMap<>();
        final List<String> closes = new ArrayList<>();
        IntFunction<String> names = index -> "\u00c7a\u011fr\u0131\n\"\\";
        int borrows, queries, nextCalls, position, maxRows, fetchSize;
        String sql;
        boolean rowsClosed, failTimestamp;

        JdbcProbe(int total) { this.total = total; }

        DataSource dataSource() {
            ResultSet rows = proxy(ResultSet.class, (method, args) -> switch (method) {
                case "next" -> { nextCalls++; yield ++position <= total; }
                case "getLong" -> (long) position;
                case "getString" -> switch ((String) args[0]) {
                    case "customer_no" -> "C-" + position;
                    case "full_name" -> names.apply(position);
                    case "segment" -> "standard";
                    case "email" -> null;
                    case "status" -> "active";
                    default -> throw new AssertionError(args[0]);
                };
                case "getTimestamp" -> {
                    if (failTimestamp) throw new SQLException("timestamp conversion failed");
                    yield Timestamp.from(Instant.parse("2026-11-01T01:02:03.123456Z"));
                }
                case "close" -> { rowsClosed = true; closes.add("rows"); yield null; }
                default -> throw new AssertionError(method);
            });
            PreparedStatement statement = proxy(PreparedStatement.class, (method, args) -> switch (method) {
                case "setString", "setInt" -> { bindings.put((int) args[0], args[1]); yield null; }
                case "setMaxRows" -> { maxRows = (int) args[0]; yield null; }
                case "setFetchSize" -> { fetchSize = (int) args[0]; yield null; }
                case "executeQuery" -> { queries++; yield rows; }
                case "close" -> { closes.add("statement"); yield null; }
                default -> throw new AssertionError(method);
            });
            Connection connection = proxy(Connection.class, (method, args) -> switch (method) {
                case "prepareStatement" -> { sql = (String) args[0]; yield statement; }
                case "close" -> { closes.add("connection"); yield null; }
                default -> throw new AssertionError("Unexpected transaction/connection operation: " + method);
            });
            return proxy(DataSource.class, (method, args) -> {
                if (!method.equals("getConnection")) throw new AssertionError(method);
                borrows++;
                position = nextCalls = 0;
                rowsClosed = false;
                closes.clear();
                return connection;
            });
        }

        void assertClosed() {
            assertEquals(List.of("rows", "statement", "connection"), closes);
        }
    }

    @FunctionalInterface
    private interface Call { Object invoke(String method, Object[] args) throws Throwable; }

    private static <T> T proxy(Class<T> type, Call call) {
        return type.cast(Proxy.newProxyInstance(PostgresCustomerRepositoryTest.class.getClassLoader(),
                new Class<?>[]{type}, (instance, method, args) -> call.invoke(method.getName(), args)));
    }
}
