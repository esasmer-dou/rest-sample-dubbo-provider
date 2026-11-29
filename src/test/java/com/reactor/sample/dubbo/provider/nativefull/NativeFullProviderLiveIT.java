package com.reactor.sample.dubbo.provider.nativefull;

import com.reactor.rust.dubbo.config.DubboApplicationProperties;
import com.reactor.rust.dubbo.provider.NativeProviderFactory;
import com.reactor.rust.dubbo.provider.NativeServiceContract;
import com.reactor.rust.dubbo.provider.ProviderDispatcherDecorator;
import com.reactor.rust.dubbo.provider.ProviderMethodDispatcher;
import com.reactor.rust.dubbo.runtime.DubboCodecException;
import com.reactor.rust.dubbo.runtime.Hessian2Input;
import com.reactor.rust.dubbo.runtime.Hessian2Output;
import com.reactor.rust.dubbo.sample.CatalogJsonService;
import com.reactor.rust.dubbo.sample.NestedCatalogService;
import com.reactor.rust.dubbo.sample.dto.CatalogInfo;
import com.reactor.rust.dubbo.sample.dto.CreateCustomerCommand;
import com.reactor.rust.dubbo.sample.dto.CustomerMutationResult;
import com.reactor.rust.dubbo.sample.dto.CustomerStats;
import com.reactor.rust.dubbo.sample.dto.CustomerSummary;
import com.reactor.sample.dubbo.provider.db.PostgresCustomerRepository;
import com.reactor.sample.dubbo.provider.nativeprovider.CatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativeprovider.NativeProviderConfiguration;
import com.reactor.sample.dubbo.provider.nativeprovider.StreamCatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativequery.CustomerQueryNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.service.CustomerCommandServiceImpl;
import com.reactor.sample.dubbo.provider.service.CustomerQueryServiceImpl;
import com.reactor.sample.dubbo.provider.service.NestedCatalogServiceImpl;
import com.reactor.sample.dubbo.provider.service.StreamCatalogServiceImpl;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit EmaTech selector only (*IT is not a default Surefire unit-test selector). One engine/JVM. */
class NativeFullProviderLiveIT {
    private static final AtomicLong IDS = new AtomicLong();

    @Test
    void actualFiveServiceBindingsRoundTripAgainstOwnedPostgresAndSharedAbi3() throws Exception {
        String nativePath = System.getProperty("reactor.dubbo.native.path");
        assertNotNull(nativePath, "Explicit accepted shared ABI-3 library required; never silently skip");
        assertTrue(Files.isRegularFile(Path.of(nativePath)));
        var values = NativeFullProviderTest.fullProperties().asProperties();
        for (String[] setting : new String[][]{{"sample.db.jdbc-url", "REACTOR_TEST_JDBC_URL"},
                {"sample.db.username", "REACTOR_TEST_JDBC_USER"}, {"sample.db.password", "REACTOR_TEST_JDBC_PASSWORD"}}) {
            String value = System.getenv(setting[1]);
            assertNotNull(value, "Owned PostgreSQL fixture required: " + setting[1]);
            values.setProperty(setting[0], value);
        }
        // This explicit live fixture may initialize only the isolated test database selected above.
        values.setProperty("sample.db.schema-init", "true");
        var properties = DubboApplicationProperties.from(values);
        var configuration = NativeProviderConfiguration.from(properties);
        int port = configuration.options().port();
        String token = UUID.randomUUID().toString().replace("-", "");
        String customerNo = "NF-" + token.substring(0, 12);
        String segment = "nf-" + token.substring(0, 12);
        long createdId = 0;
        try (var repository = PostgresCustomerRepository.fromProperties(properties)) {
            var queries = new CustomerQueryServiceImpl(repository);
            var commands = new CustomerCommandServiceImpl(repository);
            var servedJson = new AtomicReference<byte[]>();
            var capture = new ProviderDispatcherDecorator() {
                @Override
                public <T> ProviderMethodDispatcher<T> decorate(Class<T> serviceType, ProviderMethodDispatcher<T> dispatcher) {
                    if (serviceType != NestedCatalogService.class && serviceType != CatalogJsonService.class) return dispatcher;
                    return (service, methodName, parameterTypes, arguments) -> {
                        Object result = dispatcher.invoke(service, methodName, parameterTypes, arguments);
                        if (methodName.equals("getNestedCatalogJson")) {
                            // Snapshot this invocation before encoding, not a second timestamped business call.
                            assertTrue(servedJson.compareAndSet(null, ((byte[]) result).clone()), "Previous snapshot must be consumed");
                        }
                        return result;
                    };
                }
            };
            try (var provider = NativeProviderFactory.start(configuration.options(),
                    NativeFullProviderApplication.bindings(properties, configuration, queries, commands), capture)) {
                try {
                    var nested = NestedCatalogNativeDefinition__NativeProvider.CONTRACT;
                    var expected = new NestedCatalogServiceImpl();
                    assertEquals(3, success(call(port, nested, "countCatalogItems")));
                    assertEquals(expected.getCatalogTitle(), success(call(port, nested, "getCatalogTitle")));
                    assertEquals(expected.getCatalogAttributes(), success(call(port, nested, "getCatalogAttributes")));
                    assertEquals(expected.listFeaturedItems(3), success(call(port, nested, "listFeaturedItems", 3)));
                    assertEquals(expected.getCatalogTitle(), ((CatalogInfo) success(call(port, nested, "getCatalogInfo"))).title());
                    assertCapturedJsonRoundTrip(port, nested, servedJson);
                    assertCapturedJsonRoundTrip(port, CatalogNativeDefinition__NativeProvider.CONTRACT, servedJson);
                    var stream = StreamCatalogNativeDefinition__NativeProvider.CONTRACT;
                    assertEquals(new StreamCatalogServiceImpl().read(32), success(call(port, stream, "read", 32)));
                    try (var socket = new Socket()) {
                        socket.connect(new InetSocketAddress("127.0.0.1", port), 2000);
                        socket.setSoTimeout(6000);
                        Reply rejected = call(socket, stream, "read", 4097);
                        assertEquals(70, rejected.status(), "Output-codec failure is SERVICE_ERROR, not a successful RPC result");
                        assertEquals(-1, rejected.flag(), "Transport error carries a Hessian error string, not a result flag");
                        String error = assertInstanceOf(String.class, rejected.value());
                        assertEquals("generated provider dispatcher failed: " + DubboCodecException.class.getName()
                                + ": Collection exceeds generated bound", error);
                        assertTrue(error.codePointCount(0, error.length()) <= 128, "Native error message remains bounded");
                        assertEquals(List.of(), success(call(socket, stream, "read", 0)), "next frame recovers on the same connection");
                    }

                    var command = CustomerCommandNativeDefinition__NativeProvider.CONTRACT;
                    var query = CustomerQueryNativeDefinition__NativeProvider.CONTRACT;
                    var invalid = (CustomerMutationResult) success(call(port, command, "createCustomerTyped", (Object) null));
                    assertFalse(invalid.success());
                    assertNull(invalid.customerId());
                    var created = (CustomerMutationResult) success(call(port, command, "createCustomerTyped",
                            new CreateCustomerCommand(customerNo, "\u0130pek \ud83d\ude80", segment, "p04@example.invalid", token)));
                    assertTrue(created.success());
                    assertNotNull(created.customerId());
                    createdId = created.customerId();
                    long id = createdId;
                    assertEquals(true, success(call(port, query, "customerExists", id)));
                    assertEquals("\u0130pek \ud83d\ude80", success(call(port, query, "getCustomerDisplayName", id)));
                    assertEquals(customerNo, ((CustomerSummary) success(call(port, query, "getCustomer", id))).customerNo());
                    Reply missing = call(port, query, "getCustomer", Long.MAX_VALUE);
                    assertEquals(20, missing.status());
                    assertEquals(2, missing.flag(), "null has the protocol null-result flag, not an empty DTO");
                    assertNull(missing.value());
                    assertEquals(1, ((List<?>) success(call(port, query, "findCustomersBySegment", segment, 5))).size());
                    assertJsonContains(call(port, query, "findCustomersBySegmentJson", json("{\"segment\":\"" + segment + "\",\"limit\":5}")), customerNo);
                    assertJsonContains(call(port, query, "findCustomersBySegmentUtf8", 5L, json(segment)), customerNo);
                    assertInstanceOf(CustomerStats.class, success(call(port, query, "getCustomerStats")));
                    assertJsonContains(call(port, query, "getDatabaseCustomersJson"), "\"customers\"");

                    assertJsonContains(call(port, command, "createCustomer", json("{\"customerNo\":\"" + customerNo
                            + "\",\"fullName\":\"Raw \u0130pek\",\"segment\":\"" + segment + "\",\"requestId\":\"" + token + "\"}")), "customer_created_or_updated");
                    assertEquals("Raw \u0130pek", repository.findCustomer(id).fullName());
                    assertJsonContains(call(port, command, "patchCustomerSegment", id,
                            json("{\"segment\":\"" + segment + "-p\",\"requestId\":\"" + token + "\"}")), "customer_segment_updated");
                    assertEquals(segment + "-p", repository.findCustomer(id).segment());
                    assertJsonContains(call(port, command, "patchCustomerStatus", id,
                            json("{\"status\":\"passive\",\"requestId\":\"" + token + "\"}")), "customer_status_updated");
                    assertEquals("passive", repository.findCustomer(id).status());
                    var updated = (CustomerMutationResult) success(call(port, command, "patchCustomerStatusTyped", id, "active", token));
                    assertTrue(updated.success());
                    assertEquals("active", repository.findCustomer(id).status());
                    assertJsonContains(call(port, command, "deleteCustomer", id,
                            json("{\"reason\":\"fixture cleanup\",\"requestId\":\"" + token + "\"}")), "\"deleted\":true");
                    assertNull(repository.findCustomer(id));
                    assertEquals(0, provider.activeCodecContexts());
                } finally {
                    if (createdId != 0) repository.deleteCustomer(createdId);
                }
            }
        }
    }

    private static byte[] json(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    private static void assertCapturedJsonRoundTrip(int port, NativeServiceContract<?> contract,
            AtomicReference<byte[]> servedJson) throws Exception {
        byte[] actual = (byte[]) success(call(port, contract, "getNestedCatalogJson"));
        byte[] snapshot = servedJson.getAndSet(null);
        assertNotNull(snapshot, "Actual service invocation must supply the snapshot");
        assertArrayEquals(snapshot, actual);
    }

    private static void assertJsonContains(Reply reply, String expected) {
        assertTrue(new String((byte[]) success(reply), StandardCharsets.UTF_8).contains(expected), expected);
    }

    private static Object success(Reply reply) {
        assertEquals(20, reply.status(), () -> "RPC status: " + reply);
        assertNotEquals(0, reply.flag(), () -> "Business failure: " + reply);
        return reply.value();
    }

    private record Reply(int status, int flag, Object value) {}

    /** Test-only bounded framing follows the existing native-provider NativeWire fixture. */
    private static Reply call(int port, NativeServiceContract<?> contract, String name, Object... arguments) throws Exception {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 2000);
            socket.setSoTimeout(6000);
            return call(socket, contract, name, arguments);
        }
    }

    private static Reply call(Socket socket, NativeServiceContract<?> contract, String name, Object... arguments) throws Exception {
        var method = NativeFullProviderTest.method(contract, name);
        var out = new Hessian2Output();
        byte[] body;
        try {
            out.attach(ByteBuffer.allocateDirect(262144), 0);
            out.writeString("2.0.2");
            out.writeString(contract.serviceType().getName());
            out.writeString(contract.version());
            out.writeString(name);
            out.writeString(method.descriptor().substring(1, method.descriptor().indexOf(')')));
            contract.writeArguments(method.id(), out, arguments);
            out.writeMapStart();
            out.writeMapEnd();
            body = new byte[out.position()];
            out.buffer().duplicate().flip().get(body);
        } finally { out.detach(); }
        long id = IDS.incrementAndGet();
        var wire = new DataOutputStream(socket.getOutputStream());
        wire.writeShort(0xdabb);
        wire.writeByte(0xc2);
        wire.writeByte(0);
        wire.writeLong(id);
        wire.writeInt(body.length);
        wire.write(body);
        wire.flush();
        var response = new DataInputStream(socket.getInputStream());
        assertEquals(0xdabb, response.readUnsignedShort());
        int flags = response.readUnsignedByte();
        assertEquals(0, flags & 0x80);
        assertEquals(2, flags & 0x1f);
        int status = response.readUnsignedByte();
        assertEquals(id, response.readLong());
        int length = response.readInt();
        assertTrue(length >= 0 && length <= 262144, "bounded response");
        byte[] bytes = response.readNBytes(length);
        assertEquals(length, bytes.length);
        var in = new Hessian2Input();
        try {
            in.attach(ByteBuffer.allocateDirect(length).put(bytes), length, 1024);
            if (status != 20) {
                String error = in.readString();
                assertEquals(0, in.remaining());
                return new Reply(status, -1, error);
            }
            int flag = in.readInt();
            Object value = switch (flag) {
                case 0 -> in.readDynamic();
                case 1 -> contract.readResult(method.id(), in);
                case 2 -> null;
                default -> throw new AssertionError("Unexpected result flag: " + flag);
            };
            assertEquals(0, in.remaining());
            return new Reply(status, flag, value);
        } finally { in.detach(); }
    }
}
