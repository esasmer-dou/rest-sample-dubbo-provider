package com.reactor.sample.dubbo.provider.nativefull;

import com.reactor.rust.dubbo.config.DubboApplicationProperties;
import com.reactor.rust.dubbo.provider.NativeProviderBinding;
import com.reactor.rust.dubbo.provider.NativeProviderFactory;
import com.reactor.rust.dubbo.provider.NativeServiceContract;
import com.reactor.rust.dubbo.provider.PlainDubboProvider;
import com.reactor.rust.dubbo.sample.CustomerCommandService;
import com.reactor.rust.dubbo.sample.CustomerQueryService;
import com.reactor.sample.dubbo.provider.db.PostgresCustomerRepository;
import com.reactor.sample.dubbo.provider.nativeprovider.CatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativeprovider.NativeProviderConfiguration;
import com.reactor.sample.dubbo.provider.nativeprovider.StreamCatalogNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.nativequery.CustomerQueryNativeDefinition__NativeProvider;
import com.reactor.sample.dubbo.provider.service.CatalogJsonServiceImpl;
import com.reactor.sample.dubbo.provider.service.CustomerCommandServiceImpl;
import com.reactor.sample.dubbo.provider.service.CustomerQueryServiceImpl;
import com.reactor.sample.dubbo.provider.service.NestedCatalogServiceImpl;
import com.reactor.sample.dubbo.provider.service.StreamCatalogServiceImpl;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** Explicit full sample surface on the existing one-shot shared ABI-3 JNI engine. */
public final class NativeFullProviderApplication {
    private NativeFullProviderApplication() {}

    public static void main(String[] args) throws InterruptedException {
        var properties = DubboApplicationProperties.load("native-full-provider.properties");
        var configuration = NativeProviderConfiguration.from(properties);
        String nativePath = System.getProperty("reactor.dubbo.native.path");
        if (nativePath == null || nativePath.isBlank()) {
            throw new IllegalArgumentException("Select the accepted ABI-3 library explicitly with -Dreactor.dubbo.native.path");
        }
        var stopped = new CountDownLatch(1);
        try (var repository = PostgresCustomerRepository.fromProperties(properties)) {
            var queries = new CustomerQueryServiceImpl(repository);
            var services = bindings(properties, configuration, queries, new CustomerCommandServiceImpl(repository));
            if (properties.getBoolean("sample.db.warmup", false)) queries.warmupDatabase();
            try (var provider = NativeProviderFactory.start(configuration.options(), services, null)) {
                Thread hook = new Thread(() -> {
                    try { provider.close(); }
                    finally { stopped.countDown(); }
                }, "sample-native-full-shutdown");
                Runtime.getRuntime().addShutdownHook(hook);
                try {
                    System.out.println("Native full provider ready: port=" + configuration.options().port()
                            + ", engine=shared-ABI3, registry=false, services=5, methods=22");
                    stopped.await();
                } finally {
                    try { Runtime.getRuntime().removeShutdownHook(hook); }
                    catch (IllegalStateException shuttingDown) { stopped.await(); }
                }
            }
        }
    }

    static List<NativeProviderBinding<?>> bindings(DubboApplicationProperties properties,
            NativeProviderConfiguration configuration, CustomerQueryService queries, CustomerCommandService commands) {
        return List.of(
                NestedCatalogNativeDefinition__NativeProvider.bind(new NestedCatalogServiceImpl(),
                        execution(properties, configuration, NestedCatalogNativeDefinition__NativeProvider.CONTRACT)),
                CustomerCommandNativeDefinition__NativeProvider.bind(commands,
                        execution(properties, configuration, CustomerCommandNativeDefinition__NativeProvider.CONTRACT)),
                CustomerQueryNativeDefinition__NativeProvider.bind(queries,
                        execution(properties, configuration, CustomerQueryNativeDefinition__NativeProvider.CONTRACT)),
                CatalogNativeDefinition__NativeProvider.bind(new CatalogJsonServiceImpl(),
                        execution(properties, configuration, CatalogNativeDefinition__NativeProvider.CONTRACT)),
                StreamCatalogNativeDefinition__NativeProvider.bind(new StreamCatalogServiceImpl(),
                        execution(properties, configuration, StreamCatalogNativeDefinition__NativeProvider.CONTRACT)));
    }

    /** Resolve the existing service/method keys from generated metadata, never reflective method discovery. */
    static PlainDubboProvider.ServiceExecutionConfig execution(DubboApplicationProperties properties,
            NativeProviderConfiguration configuration, NativeServiceContract<?> contract) {
        String prefix = "dubbo.provider.service.";
        String full = prefix + contract.serviceType().getName();
        String simple = prefix + contract.serviceType().getSimpleName();
        int maximum = properties.getInt(full + ".max-concurrent", properties.getInt(simple + ".max-concurrent",
                properties.getInt(prefix + "default.max-concurrent", configuration.execution().maxConcurrentInvocations())));
        if (maximum < 1 || maximum > configuration.execution().maxConcurrentInvocations()) {
            throw new IllegalArgumentException("Service concurrency exceeds native service-max-concurrent: " + simple);
        }
        var methods = new LinkedHashMap<String, Integer>();
        for (var method : contract.methods()) {
            String suffix = ".method." + method.name() + ".max-concurrent";
            int limit = properties.getInt(full + suffix, properties.getInt(simple + suffix, maximum));
            if (limit < 1 || limit > maximum) {
                throw new IllegalArgumentException("Method concurrency exceeds service limit: " + simple + suffix);
            }
            if (limit != maximum) methods.put(method.name(), limit);
        }
        return PlainDubboProvider.ServiceExecutionConfig.bounded(maximum, methods);
    }
}
