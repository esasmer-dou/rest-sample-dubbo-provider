package com.reactor.sample.dubbo.provider.nativefull;

import com.reactor.rust.dubbo.config.DubboApplicationProperties;
import com.reactor.rust.dubbo.provider.NativeServiceContract;
import com.reactor.rust.dubbo.runtime.DubboCodecException;
import com.reactor.rust.dubbo.runtime.Hessian2Input;
import com.reactor.rust.dubbo.runtime.Hessian2Output;
import com.reactor.rust.dubbo.sample.dto.CreateCustomerCommand;
import com.reactor.rust.dubbo.sample.dto.CustomerMutationResult;
import com.reactor.rust.dubbo.sample.dto.CustomerStats;
import com.reactor.rust.dubbo.sample.dto.CustomerSummary;
import com.reactor.sample.dubbo.provider.nativeprovider.CatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativeprovider.NativeProviderConfiguration;
import com.reactor.sample.dubbo.provider.nativeprovider.StreamCatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativequery.CustomerQueryNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.service.CustomerCommandServiceImpl;
import com.reactor.sample.dubbo.provider.service.NestedCatalogServiceImpl;
import com.reactor.sample.dubbo.provider.service.StreamCatalogServiceImpl;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NativeFullProviderTest {
    @Test
    void generatedInventoryIncludesAll22RealMethods() {
        inventory(NestedCatalogNativeDefinition__NativeProvider.CONTRACT,
                "countCatalogItems", "getCatalogAttributes", "getCatalogInfo", "getCatalogTitle",
                "getNestedCatalogJson", "listFeaturedItems");
        inventory(CustomerCommandNativeDefinition__NativeProvider.CONTRACT,
                "createCustomer", "createCustomerTyped", "deleteCustomer", "patchCustomerSegment",
                "patchCustomerStatus", "patchCustomerStatusTyped");
        inventory(CustomerQueryNativeDefinition__NativeProvider.CONTRACT,
                "customerExists", "findCustomersBySegment", "findCustomersBySegmentJson",
                "findCustomersBySegmentUtf8", "getCustomer", "getCustomerDisplayName",
                "getCustomerStats", "getDatabaseCustomersJson");
        inventory(CatalogNativeDefinition__NativeProvider.CONTRACT, "getNestedCatalogJson");
        inventory(StreamCatalogNativeDefinition__NativeProvider.CONTRACT, "read");
        assertEquals("(JLjava/lang/String;Ljava/lang/String;)Lcom/reactor/rust/dubbo/sample/dto/CustomerMutationResult;",
                method(CustomerCommandNativeDefinition__NativeProvider.CONTRACT, "patchCustomerStatusTyped").descriptor());
        assertEquals("(J[B)[B", method(CustomerQueryNativeDefinition__NativeProvider.CONTRACT,
                "findCustomersBySegmentUtf8").descriptor());
    }

    @Test
    void realNestedCatalogRecordListMapAndPrimitiveResultsRoundTrip() {
        var contract = NestedCatalogNativeDefinition__NativeProvider.CONTRACT;
        var service = new NestedCatalogServiceImpl();
        var info = service.getCatalogInfo();
        assertEquals(info, result(contract, "getCatalogInfo", info));
        assertEquals(service.listFeaturedItems(3), result(contract, "listFeaturedItems", service.listFeaturedItems(3)));
        assertEquals(service.getCatalogAttributes(), result(contract, "getCatalogAttributes", service.getCatalogAttributes()));
        assertEquals(service.getCatalogTitle(), result(contract, "getCatalogTitle", service.getCatalogTitle()));
        assertEquals(3, result(contract, "countCatalogItems", 3));
        byte[] payload = service.getNestedCatalogJson();
        assertArrayEquals(payload, (byte[]) result(contract, "getNestedCatalogJson", payload));
    }

    @Test
    void nestedStreamListsUnicodeNullAndSignedZeroRoundTrip() {
        var rows = new StreamCatalogServiceImpl().read(32);
        assertEquals(rows, result(StreamCatalogNativeDefinition__NativeProvider.CONTRACT, "read", rows));
    }

    @Test
    void nullableResultsAndNullableBoxedIdAreNotCoerced() {
        var queries = CustomerQueryNativeDefinition__NativeProvider.CONTRACT;
        for (String name : List.of("getCustomer", "getCustomerStats", "findCustomersBySegment", "getDatabaseCustomersJson", "getCustomerDisplayName")) {
            assertNull(result(queries, name, null), name);
        }
        var mutation = new CustomerMutationResult("invalid", "r1", false, null, "", "", "", "", "invalid", "now");
        assertEquals(mutation, result(CustomerCommandNativeDefinition__NativeProvider.CONTRACT, "createCustomerTyped", mutation));
        assertNull(result(NestedCatalogNativeDefinition__NativeProvider.CONTRACT, "getCatalogAttributes", null));
    }

    @Test
    void typedCommandArgumentsPreserveUnicodeAndNullFields() {
        var contract = CustomerCommandNativeDefinition__NativeProvider.CONTRACT;
        var command = new CreateCustomerCommand("C1", "\u0130pek \ud83d\ude80", null, null, "r1");
        assertArrayEquals(new Object[]{command}, arguments(contract, "createCustomerTyped", command));
        assertArrayEquals(new Object[]{null}, arguments(contract, "createCustomerTyped", (Object) null));
        assertArrayEquals(new Object[]{42L, null, "r2"}, arguments(contract, "patchCustomerStatusTyped", 42L, null, "r2"));
    }

    @Test
    void rawCommandArgumentsStayOpaqueBytesIncludingEmptyAndNull() {
        var contract = CustomerCommandNativeDefinition__NativeProvider.CONTRACT;
        for (byte[] bytes : new byte[][]{null, new byte[0], new byte[]{0, (byte) 0xff, '\"', '\\'}}) {
            assertArrayEquals(bytes, (byte[]) arguments(contract, "createCustomer", (Object) bytes)[0]);
            for (String name : List.of("patchCustomerSegment", "patchCustomerStatus", "deleteCustomer")) {
                Object[] decoded = arguments(contract, name, 42L, bytes);
                assertEquals(42L, decoded[0]);
                assertArrayEquals(bytes, (byte[]) decoded[1]);
            }
        }
    }

    @Test
    void queryArgumentsAndTypedResultsKeepTheirActualShapes() {
        var contract = CustomerQueryNativeDefinition__NativeProvider.CONTRACT;
        byte[] json = "{\"segment\":\"standard\",\"limit\":5}".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(json, (byte[]) arguments(contract, "findCustomersBySegmentJson", (Object) json)[0]);
        assertArrayEquals(new Object[]{null, 5}, arguments(contract, "findCustomersBySegment", null, 5));
        assertEquals(Long.MAX_VALUE, arguments(contract, "findCustomersBySegmentUtf8", Long.MAX_VALUE, new byte[0])[0]);
        var summary = new CustomerSummary(42L, "C1", "\u0130pek", "standard", null, "active", "now");
        assertEquals(summary, result(contract, "getCustomer", summary));
        assertEquals(List.of(summary), result(contract, "findCustomersBySegment", List.of(summary)));
        var stats = new CustomerStats(3, 2, 1, "now");
        assertEquals(stats, result(contract, "getCustomerStats", stats));
        assertEquals(false, result(contract, "customerExists", false));
    }

    @Test
    void generatedDispatcherRunsExistingCommandValidationWithoutARepository() throws Throwable {
        var contract = CustomerCommandNativeDefinition__NativeProvider.CONTRACT;
        var service = new CustomerCommandServiceImpl(null);
        var invalid = (CustomerMutationResult) contract.dispatcher().invoke(service, "createCustomerTyped",
                new Class<?>[]{CreateCustomerCommand.class}, arguments(contract, "createCustomerTyped", (Object) null));
        assertFalse(invalid.success());
        assertNull(invalid.customerId());
        assertEquals("customerNo and fullName are required", invalid.message());
        byte[] raw = (byte[]) contract.dispatcher().invoke(service, "createCustomer", new Class<?>[]{byte[].class},
                arguments(contract, "createCustomer", (Object) new byte[]{(byte) 0xff}));
        assertTrue(new String(raw, StandardCharsets.UTF_8).contains("invalid_customer_command"));
    }

    @Test
    void outputBound4096Rejects4097RatherThanTruncating() {
        var contract = StreamCatalogNativeDefinition__NativeProvider.CONTRACT;
        var allowed = Collections.nCopies(4096, null);
        assertEquals(allowed, result(contract, "read", allowed, 4096));
        var out = new Hessian2Output();
        try {
            out.attach(ByteBuffer.allocateDirect(262144), 0);
            assertThrows(DubboCodecException.class, () -> contract.writeResult(1, out, Collections.nCopies(4097, null)));
            assertEquals(0, out.position(), "oversized list rejected before writing its elements");
        } finally { out.detach(); }
    }

    @Test
    void configuredReaderBound1024IsIndependentOfGeneratedOutputBound() {
        assertThrows(DubboCodecException.class, () -> result(StreamCatalogNativeDefinition__NativeProvider.CONTRACT,
                "read", Collections.nCopies(1025, null), 1024));
    }

    @Test
    void mapNullValuesRoundTripButNullKeysAreExplicitlyRejected() {
        var contract = NestedCatalogNativeDefinition__NativeProvider.CONTRACT;
        var values = new LinkedHashMap<String, String>();
        values.put("nullable", null);
        assertEquals(values, result(contract, "getCatalogAttributes", values));
        values.put(null, "invalid");
        assertThrows(DubboCodecException.class, () -> result(contract, "getCatalogAttributes", values));
    }

    @Test
    void fullConfigurationPreservesDbAndMethodBoundsAndOldProfileDefaults() throws IOException {
        var properties = fullProperties();
        var configuration = NativeProviderConfiguration.from(properties);
        assertEquals(2, configuration.options().businessWorkers());
        assertEquals(16, configuration.options().queueCapacity());
        assertEquals(262144, configuration.options().maxPayloadBytes());
        assertEquals(1024, configuration.options().maxCollectionItems());
        assertEquals(2, properties.getInt("sample.db.maximum-pool-size"));
        assertFalse(properties.getBoolean("sample.db.read-only"));
        assertFalse(properties.getBoolean("sample.db.schema-init"));
        var execution = NativeFullProviderApplication.execution(properties, configuration,
                CustomerCommandNativeDefinition__NativeProvider.CONTRACT);
        assertEquals(2, execution.maxConcurrentInvocations());
        assertEquals(1, execution.methodMaxConcurrentInvocations().get("patchCustomerStatusTyped"));
        assertEquals(1, execution.methodMaxConcurrentInvocations().get("deleteCustomer"));
        assertEquals(4, NativeProviderConfiguration.from(resource("native-provider.properties")).options().businessWorkers());
        assertTrue(resource("native-db-query-provider.properties").getBoolean("sample.db.read-only"));
    }

    @Test
    void generatedMetadataResolvesFqcnOverridesAndRejectsWiderLimits() throws IOException {
        var values = fullProperties().asProperties();
        var contract = CustomerCommandNativeDefinition__NativeProvider.CONTRACT;
        String key = "dubbo.provider.service." + contract.serviceType().getName() + ".method.createCustomer.max-concurrent";
        values.setProperty(key, "1");
        var properties = DubboApplicationProperties.from(values);
        assertEquals(1, NativeFullProviderApplication.execution(properties, NativeProviderConfiguration.from(properties), contract)
                .methodMaxConcurrentInvocations().get("createCustomer"));
        values.setProperty(key, "3");
        var invalid = DubboApplicationProperties.from(values);
        assertThrows(IllegalArgumentException.class, () -> NativeFullProviderApplication.execution(invalid,
                NativeProviderConfiguration.from(invalid), contract));
        values.remove(key);
        values.setProperty("dubbo.provider.service.CustomerCommandService.max-concurrent", "3");
        var widerService = DubboApplicationProperties.from(values);
        assertThrows(IllegalArgumentException.class, () -> NativeFullProviderApplication.execution(widerService,
                NativeProviderConfiguration.from(widerService), contract));
    }

    static DubboApplicationProperties fullProperties() throws IOException {
        return resource("native-full-provider.properties");
    }

    private static DubboApplicationProperties resource(String name) throws IOException {
        var values = new Properties();
        try (var in = NativeFullProviderTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(in, name);
            values.load(in);
        }
        return DubboApplicationProperties.from(values);
    }

    private static void inventory(NativeServiceContract<?> contract, String... names) {
        assertEquals(List.of(names), contract.methods().stream().map(NativeServiceContract.Method::name).toList());
        assertEquals("", contract.group());
        assertEquals("0.0.0", contract.version());
    }

    static NativeServiceContract.Method method(NativeServiceContract<?> contract, String name) {
        return contract.methods().stream().filter(method -> method.name().equals(name)).findFirst().orElseThrow();
    }

    private static Object[] arguments(NativeServiceContract<?> contract, String name, Object... arguments) {
        var out = new Hessian2Output();
        var in = new Hessian2Input();
        int id = method(contract, name).id();
        try {
            out.attach(ByteBuffer.allocateDirect(262144), 0);
            contract.writeArguments(id, out, arguments);
            in.attach(out.buffer(), out.position(), 1024);
            Object[] decoded = contract.readArguments(id, in);
            assertEquals(0, in.remaining());
            return decoded;
        } finally { in.detach(); out.detach(); }
    }

    private static Object result(NativeServiceContract<?> contract, String name, Object value) {
        return result(contract, name, value, 1024);
    }

    private static Object result(NativeServiceContract<?> contract, String name, Object value, int maxItems) {
        var out = new Hessian2Output();
        var in = new Hessian2Input();
        int id = method(contract, name).id();
        try {
            out.attach(ByteBuffer.allocateDirect(262144), 0);
            contract.writeResult(id, out, value);
            in.attach(out.buffer(), out.position(), maxItems);
            Object decoded = contract.readResult(id, in);
            assertEquals(0, in.remaining());
            return decoded;
        } finally { in.detach(); out.detach(); }
    }
}
