# rest-sample-dubbo-provider

[English](README.md) | [Türkçe](README.tr.md)

[![Java 21](https://img.shields.io/badge/Java-21-orange.svg)](#requirements)
[![Platform 4.10.1](https://img.shields.io/badge/rust--java--rest-4.10.1-blue.svg)](https://github.com/esasmer-dou/rust-java-rest)
[![Release 0.9.0](https://img.shields.io/badge/release-0.9.0-green.svg)](CHANGELOG.md)

Reference **Dubbo 2 provider** serving catalog and PostgreSQL-backed customer services on port `20880` for [rest-sample-dubbo-consumer](https://github.com/esasmer-dou/rest-sample-dubbo-consumer). Supports both classic plain-Java Dubbo and lightweight native-provider profiles (`java-rust-dubbo:0.10.0`).

```text
Dubbo Consumer (:20880) ─► Provider Services (Catalog / Customer Query & Command) ─► HikariCP ─► PostgreSQL
```

---

## Requirements

- **Java 21** · **Maven 3.9+**
- **PostgreSQL 16** (local Docker Compose included in [docker/docker-compose.yml](docker/docker-compose.yml))

---

## Quick Start

### 1. Start PostgreSQL

```bash
docker compose -f docker/docker-compose.yml up -d postgres
```

### 2. Build & Run the Provider

```bash
mvn clean package
mvn exec:java
```

Default listener: `127.0.0.1:20880` (ZooKeeper disabled by default; schema and seed data bootstrap automatically in local mode).

Override database or bind settings with `-D` or environment variables:

```bash
java \
  -Ddubbo.provider.bind-host=0.0.0.0 \
  -Ddubbo.provider.port=20880 \
  -Dsample.db.jdbc-url=jdbc:postgresql://127.0.0.1:15432/reactor_sample \
  -Dsample.db.username=reactor \
  -Dsample.db.password=reactor \
  -jar target/rest-sample-dubbo-provider-0.9.0.jar
```

---

## Maven Profiles (Choose Your Footprint)

| Profile | Description |
|---|---|
| *(default / `-Pfull-provider`)* | Full Apache Dubbo 3.3.5 provider (Catalog + Customer Query & Command) |
| `-Pnative-provider` | Lightweight native Rust Dubbo provider (Catalog only, zero Netty/Apache Dubbo) |
| `-Pnative-db-query-provider` | Native Rust Dubbo provider for PostgreSQL customer queries |
| `-Pnative-full-provider` | Native Rust Dubbo provider for full catalog + customer CRUD |
| `-Pstream-catalog-provider` | Large-list streaming catalog provider (`StreamCatalogService`) |
| `-Pglowroot` | Adds optional Glowroot telemetry integration (`0.10.0`) |

Build a native profile example:

```bash
mvn -Pnative-full-provider clean package
```

---

## Tuning Guide

Defaults live in [rest-sample-dubbo-provider.properties](src/main/resources/rest-sample-dubbo-provider.properties). Keep provider concurrency aligned with your PostgreSQL HikariCP pool so slow queries never exhaust threads:

```properties
# Thread pool & I/O footprint
dubbo.provider.executor.thread-pool=eager
dubbo.provider.executor.io-threads=1
dubbo.provider.executor.core-threads=1
dubbo.provider.executor.max-threads=8
dubbo.provider.executor.queue-capacity=16

# Service & method concurrency caps (match DB pool size!)
dubbo.provider.service.default.max-concurrent=16
dubbo.provider.service.CustomerQueryService.max-concurrent=2
dubbo.provider.service.CustomerCommandService.max-concurrent=2
dubbo.provider.service.CustomerCommandService.method.patchCustomerStatus.max-concurrent=1
dubbo.provider.service.CustomerCommandService.method.deleteCustomer.max-concurrent=1

# Production: disable demo auto-DDL and use Flyway/Liquibase
sample.db.schema-init=false
sample.db.maximum-pool-size=4
```

Ready-made overlays:
- [production.properties](src/main/resources/config/production.properties)
- [advanced-tuning.properties](src/main/resources/config/advanced-tuning.properties)

---

## Further Reading

- [Native Provider Guide](docs/NATIVE_PROVIDER.md) · [Docker Setup](docker/README.md) · [Functional Operations](docs/functional-operations.md) · [Changelog](CHANGELOG.md)
