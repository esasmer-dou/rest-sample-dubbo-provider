package com.reactor.sample.dubbo.provider.db;

import com.reactor.rust.dubbo.config.DubboApplicationProperties;
import com.reactor.rust.dubbo.provider.jdbc.HikariDataSources;
import com.reactor.rust.dubbo.sample.dto.CustomerListResponse;
import com.reactor.sample.dubbo.provider.service.CustomerQueryServiceImpl;
import com.reactor.sample.utility.json.SampleJsonCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "REACTOR_TEST_JDBC_URL", matches = ".+")
class CustomerQueryRowStreamingIntegrationTest {
    @Test
    void postgresRowsMatchTypedBusinessAndReturnSinglePoolConnectionOnSuccessCancelAndOverflow() {
        var values = DubboApplicationProperties.load("native-db-query-provider.properties").asProperties();
        values.setProperty("sample.db.jdbc-url", System.getenv("REACTOR_TEST_JDBC_URL"));
        if (System.getenv("REACTOR_TEST_JDBC_USER") != null) {
            values.setProperty("sample.db.username", System.getenv("REACTOR_TEST_JDBC_USER"));
        }
        if (System.getenv("REACTOR_TEST_JDBC_PASSWORD") != null) {
            values.setProperty("sample.db.password", System.getenv("REACTOR_TEST_JDBC_PASSWORD"));
        }
        values.setProperty("sample.db.read-only", "false");
        values.setProperty("sample.db.schema-init", "true");
        values.setProperty("sample.db.maximum-pool-size", "1");
        values.setProperty("sample.db.minimum-idle", "0");
        values.setProperty("sample.command.idempotency.enabled", "false");
        values.setProperty("sample.native-provider.max-payload-bytes", "1024");
        var properties = DubboApplicationProperties.from(values);
        String token = UUID.randomUUID().toString().substring(0, 20);
        String segment = "P11-" + token;
        try (var pool = HikariDataSources.create(values, "sample.db");
             var repository = new PostgresCustomerRepository(pool, properties)) {
            var customer = repository.createCustomer("A-" + token, "\u00c7a\u011fr\u0131\n\"\\", segment, "");
            Long oversizedId = null;
            try {
                var service = new CustomerQueryServiceImpl(repository);
                var expected = new CustomerListResponse(service.findCustomersBySegment(segment, 3));
                byte[] utf8 = service.findCustomersBySegmentUtf8(3, segment.getBytes(StandardCharsets.UTF_8));
                assertEquals(expected, SampleJsonCodec.read(utf8, CustomerListResponse.class));
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
                byte[] json = service.findCustomersBySegmentJson(
                        ("{\"segment\":\"" + segment + "\",\"limit\":3}").getBytes(StandardCharsets.UTF_8));
                assertArrayEquals(utf8, json);
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());

                assertEquals(1, repository.forEachCustomerBySegment(segment, 3, row -> false));
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
                assertThrows(IllegalStateException.class,
                        () -> repository.forEachCustomerBySegment(segment, 3, row -> {
                            throw new IllegalArgumentException("callback failure");
                        }));
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());

                oversizedId = repository.createCustomer("B-" + token, String.valueOf((char) 1).repeat(128),
                        segment, "e".repeat(160)).id();
                var failure = assertThrows(IllegalStateException.class,
                        () -> service.findCustomersBySegmentUtf8(3, segment.getBytes(StandardCharsets.UTF_8)));
                assertTrue(failure.getCause().getMessage().contains("max-payload-bytes=1024"));
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
                repository.deleteCustomer(oversizedId);
                oversizedId = null;
                assertArrayEquals(utf8,
                        service.findCustomersBySegmentUtf8(3, segment.getBytes(StandardCharsets.UTF_8)));
                assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            } finally {
                if (oversizedId != null) repository.deleteCustomer(oversizedId);
                repository.deleteCustomer(customer.id());
            }
        }
    }
}
