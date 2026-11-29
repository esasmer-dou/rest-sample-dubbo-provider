package com.reactor.sample.dubbo.provider.service;

import com.reactor.sample.model.customer.SampleCustomer;
import com.reactor.sample.utility.json.SampleJsonWriter;

import java.time.Instant;
import java.util.List;

final class CustomerQueryJsonWriter extends SampleJsonWriter {

    private static final String SUMMARY_PREFIX = "{\"customers\":[";
    private static final String SUMMARY_FIELDS =
            "{\"id\":,\"customerNo\":,\"fullName\":,\"segment\":,\"email\":,\"status\":,\"updatedAt\":}";
    private final int maxPayloadBytes;

    CustomerQueryJsonWriter() {
        this(262144); // Existing sample.native-provider.max-payload-bytes default.
    }

    CustomerQueryJsonWriter(int maxPayloadBytes) {
        if (maxPayloadBytes < 1) throw new IllegalArgumentException("maxPayloadBytes must be positive");
        this.maxPayloadBytes = maxPayloadBytes;
        checkPayloadSize(SUMMARY_PREFIX.length() + 2L);
    }

    byte[] customerSummaries(List<SampleCustomer> customers) {
        var rows = customerSummaries();
        for (SampleCustomer customer : customers) rows.append(customer);
        return rows.finish();
    }

    CustomerSummaries customerSummaries() {
        return new CustomerSummaries();
    }

    final class CustomerSummaries {
        private final StringBuilder json = json(Math.min(256, maxPayloadBytes)).append(SUMMARY_PREFIX);
        private long jsonBytes = SUMMARY_PREFIX.length();
        private int count;
        private boolean finished;

        void append(SampleCustomer row) {
            ensureOpen();
            String updatedAt = row.updatedAt().toString();
            long nextBytes = jsonBytes + (count == 0 ? 0 : 1) + SUMMARY_FIELDS.length()
                    + Long.toString(row.id()).length() + jsonStringBytes(row.customerNo())
                    + jsonStringBytes(row.fullName()) + jsonStringBytes(row.segment())
                    + jsonStringBytes(row.email()) + jsonStringBytes(row.status()) + jsonStringBytes(updatedAt);
            // Check before copying any row fields; a large JDBC value cannot grow the JSON unboundedly.
            try {
                checkPayloadSize(nextBytes + 2);
            } catch (IllegalStateException oversized) {
                finished = true;
                throw oversized;
            }
            if (count != 0) json.append(',');
            json.append('{');
            field(json, "id", row.id()).append(',');
            nullableField(json, "customerNo", row.customerNo()).append(',');
            nullableField(json, "fullName", row.fullName()).append(',');
            nullableField(json, "segment", row.segment()).append(',');
            nullableField(json, "email", row.email()).append(',');
            nullableField(json, "status", row.status()).append(',');
            nullableField(json, "updatedAt", updatedAt);
            json.append('}');
            jsonBytes = nextBytes;
            count++;
        }

        byte[] finish() {
            ensureOpen();
            finished = true;
            return utf8(json.append("]}"));
        }

        private void ensureOpen() {
            if (finished) throw new IllegalStateException("Customer summaries already finished");
        }
    }

    private void checkPayloadSize(long jsonBytes) {
        // ABI-3 encodes one response-value tag followed by Hessian binary chunks of at most 65535 bytes.
        long chunks = (jsonBytes - 1) / 65535;
        long remaining = jsonBytes - chunks * 65535;
        int finalHeader = remaining <= 15 ? 1 : remaining <= 1023 ? 2 : 3;
        if (1 + jsonBytes + chunks * 3 + finalHeader > maxPayloadBytes) {
            throw new IllegalStateException("Customer summaries exceed sample.native-provider.max-payload-bytes="
                    + maxPayloadBytes);
        }
    }

    private static long jsonStringBytes(String value) {
        if (value == null) return 4;
        long bytes = 2;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"', '\\', '\b', '\f', '\n', '\r', '\t' -> bytes += 2;
                default -> {
                    if (character < 0x20) bytes += 6;
                    else if (character < 0x80) bytes++;
                    else if (character < 0x800) bytes += 2;
                    else if (Character.isHighSurrogate(character) && index + 1 < value.length()
                            && Character.isLowSurrogate(value.charAt(index + 1))) {
                        bytes += 4;
                        index++;
                    } else if (Character.isSurrogate(character)) bytes++; // String.getBytes(UTF_8) uses '?'.
                    else bytes += 3;
                }
            }
        }
        return bytes;
    }

    byte[] databaseCustomers(List<SampleCustomer> customers) {
        StringBuilder json = json(512 + customers.size() * 160);
        json.append('{');
        stringField(json, "source", "rest-sample-dubbo-provider").append(',');
        stringField(json, "service", "CustomerQueryService").append(',');
        stringField(json, "storage", "postgresql-jdbc-hikari").append(',');
        stringField(json, "generatedAt", Instant.now().toString()).append(',');
        json.append("\"customers\":[");
        for (int index = 0; index < customers.size(); index++) {
            if (index > 0) {
                json.append(',');
            }
            appendCustomer(json, customers.get(index));
        }
        return utf8(json.append("]}"));
    }

    private void appendCustomer(StringBuilder json, SampleCustomer customer) {
        json.append('{');
        field(json, "id", customer.id()).append(',');
        stringField(json, "customerNo", customer.customerNo()).append(',');
        stringField(json, "fullName", customer.fullName()).append(',');
        stringField(json, "segment", customer.segment()).append(',');
        stringField(json, "email", customer.email()).append(',');
        stringField(json, "status", customer.status()).append(',');
        stringField(json, "createdAt", customer.createdAt().toString()).append(',');
        stringField(json, "updatedAt", customer.updatedAt().toString());
        json.append('}');
    }

    private StringBuilder nullableField(StringBuilder json, String name, String value) {
        quote(json, name).append(':');
        return value == null ? json.append("null") : quote(json, value);
    }
}
