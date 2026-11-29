package com.reactor.sample.dubbo.provider.nativefull;

import com.reactor.rust.dubbo.provider.GenerateNativeProvider;
import com.reactor.rust.dubbo.sample.NestedCatalogService;

@GenerateNativeProvider(service = NestedCatalogService.class, group = "", version = "0.0.0")
final class NestedCatalogNativeDefinition {}
