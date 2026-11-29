package com.reactor.sample.dubbo.provider.service;

import com.reactor.sample.model.customer.SampleCustomer;
import com.reactor.sample.utility.json.SampleJsonWriter;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomerQueryJsonWriterTest {

    @Test
    void incrementalRowsMatchLegacyUtf8IncludingNullsControlsAndSurrogates() {
        var rows = List.of(
                new SampleCustomer(Long.MIN_VALUE, null,
                        "\0\b\f\n\r\t\"\\\u007f\u0080\u07ff\u0800\ud83d\ude00\ud800X\udc00",
                        null, null, null, Instant.EPOCH, Instant.parse("2026-11-01T01:02:03.123456Z")),
                new SampleCustomer(Long.MAX_VALUE, "C-2", "\u00c7a\u011fr\u0131", "standard", "", "active",
                        Instant.EPOCH, Instant.EPOCH));
        var output = new CustomerQueryJsonWriter().customerSummaries();
        rows.forEach(output::append);
        assertArrayEquals(new LegacySummaryWriter().write(rows), output.finish());
        assertThrows(IllegalStateException.class, () -> output.append(rows.get(0)));
        assertThrows(IllegalStateException.class, output::finish);
    }

    @Test
    void byteBoundIncludesUtf8EscapingEnvelopeAndHessianChunkHeaders() {
        for (int length : new int[]{16, 1023, 1024, 65535, 65536, 131070, 131071, 262131}) {
            List<SampleCustomer> rows;
            if (length == 16) {
                rows = List.of();
            } else {
                int base = new LegacySummaryWriter().write(List.of(customer(""))).length;
                rows = List.of(customer("x".repeat(length - base)));
            }
            byte[] expected = new LegacySummaryWriter().write(rows);
            assertEquals(length, expected.length);
            int cap = hessianResponseBytes(length);
            assertArrayEquals(expected, new CustomerQueryJsonWriter(cap).customerSummaries(rows));
            assertThrows(IllegalStateException.class,
                    () -> new CustomerQueryJsonWriter(cap - 1).customerSummaries(rows));
        }

        for (String value : List.of("\u00e7\u011f\u0131", "\ud83d\ude00", "\0\n\"\\", "\ud800X\udc00")) {
            var rows = List.of(customer(value.repeat(20)));
            int cap = hessianResponseBytes(new LegacySummaryWriter().write(rows).length);
            assertArrayEquals(new LegacySummaryWriter().write(rows),
                    new CustomerQueryJsonWriter(cap).customerSummaries(rows));
            assertThrows(IllegalStateException.class,
                    () -> new CustomerQueryJsonWriter(cap - 1).customerSummaries(rows));
        }
    }

    @Test
    void rejectsOversizedRowBeforeAppendingAndNeverReturnsPartialOutput() {
        var output = new CustomerQueryJsonWriter(1024).customerSummaries();
        output.append(customer("small"));
        assertThrows(IllegalStateException.class, () -> output.append(customer("\0".repeat(10000))));
        assertThrows(IllegalStateException.class, output::finish);
    }

    private static SampleCustomer customer(String name) {
        return new SampleCustomer(7, "C-7", name, "standard", null, "active", Instant.EPOCH, Instant.EPOCH);
    }

    private static int hessianResponseBytes(int length) {
        int bytes = 1;
        while (length > 65535) {
            bytes += 65538;
            length -= 65535;
        }
        return bytes + length + (length <= 15 ? 1 : length <= 1023 ? 2 : 3);
    }

    private static final class LegacySummaryWriter extends SampleJsonWriter {
        byte[] write(List<SampleCustomer> customers) {
            StringBuilder json = json(32).append("{\"customers\":[");
            for (int index = 0; index < customers.size(); index++) {
                if (index != 0) json.append(',');
                var row = customers.get(index);
                json.append('{');
                field(json, "id", row.id()).append(',');
                nullable(json, "customerNo", row.customerNo()).append(',');
                nullable(json, "fullName", row.fullName()).append(',');
                nullable(json, "segment", row.segment()).append(',');
                nullable(json, "email", row.email()).append(',');
                nullable(json, "status", row.status()).append(',');
                nullable(json, "updatedAt", row.updatedAt().toString());
                json.append('}');
            }
            return utf8(json.append("]}"));
        }

        private StringBuilder nullable(StringBuilder json, String name, String value) {
            quote(json, name).append(':');
            return value == null ? json.append("null") : quote(json, value);
        }
    }

    @Test void summaryHasTheTypedHttpShapeIncludingNullEscapesAndEmptyList() throws Exception {
        var writer = new CustomerQueryJsonWriter();
        assertEquals("{\"customers\":[]}", new String(writer.customerSummaries(List.of()), StandardCharsets.UTF_8));
        var row = new SampleCustomer(7, "C-7", "Çağrı\n\"\\", "standard", null, "active",
                Instant.EPOCH, Instant.EPOCH);
        String actual = new String(writer.customerSummaries(List.of(row)), StandardCharsets.UTF_8);
        assertEquals("{\"customers\":[{\"id\":7,\"customerNo\":\"C-7\",\"fullName\":\"Çağrı\\n\\\"\\\\\",\"segment\":\"standard\",\"email\":null,\"status\":\"active\",\"updatedAt\":\"1970-01-01T00:00:00Z\"}]}", actual);
    }

    @Test
    void writesStableUtf8DatabasePayloadWithoutIntermediateDtos() {
        SampleCustomer customer = new SampleCustomer(
                1,
                "C-1",
                "Çağrı Özkan",
                "pilot",
                "c@example.com",
                "active",
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-01-02T00:00:00Z"));

        String json = new String(
                new CustomerQueryJsonWriter().databaseCustomers(List.of(customer)),
                StandardCharsets.UTF_8);

        assertTrue(json.contains("\"fullName\":\"Çağrı Özkan\""));
        assertTrue(json.contains("\"customers\":[{"));
        assertTrue(json.contains("\"storage\":\"postgresql-jdbc-hikari\""));
    }
}
