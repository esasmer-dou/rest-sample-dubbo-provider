# rest-sample-dubbo-provider

[English](README.md) | [Türkçe](README.tr.md)

[![Java 21](https://img.shields.io/badge/Java-21-orange.svg)](#gereksinimler)
[![Platform 4.10.1](https://img.shields.io/badge/rust--java--rest-4.10.1-blue.svg)](https://github.com/esasmer-dou/rust-java-rest)
[![Sürüm 0.9.0](https://img.shields.io/badge/release-0.9.0-green.svg)](CHANGELOG.md)

[rest-sample-dubbo-consumer](https://github.com/esasmer-dou/rest-sample-dubbo-consumer) için `20880` portunda katalog ve PostgreSQL destekli müşteri servisleri sunan referans **Dubbo 2 provider** uygulaması. Hem klasik Java Dubbo hem de düşük bellekli native provider profillerini (`java-rust-dubbo:0.10.0`) destekler.

```text
Dubbo Consumer (:20880) ─► Provider Servisleri (Katalog / Müşteri Sorgu & Komut) ─► HikariCP ─► PostgreSQL
```

---

## Gereksinimler

- **Java 21** · **Maven 3.9+**
- **PostgreSQL 16** (yerel Docker Compose [docker/docker-compose.yml](docker/docker-compose.yml) içinde hazırdır)

---

## Hızlı Başlangıç

### 1. PostgreSQL'i Başlatın

```bash
docker compose -f docker/docker-compose.yml up -d postgres
```

### 2. Provider'ı Derleyin ve Çalıştırın

```bash
mvn clean package
mvn exec:java
```

Varsayılan dinleyici: `127.0.0.1:20880` (yerel modda ZooKeeper kapalıdır; örnek şema ve başlangıç verileri otomatik oluşturulur).

Veritabanı veya port ayarlarını `-D` ya da ortam değişkenleriyle değiştirebilirsiniz:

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

## Maven Profilleri

| Profil | Açıklama |
|---|---|
| *(varsayılan / `-Pfull-provider`)* | Tam Apache Dubbo 3.3.5 provider (Katalog + Müşteri Sorgu & Komut) |
| `-Pnative-provider` | Hafif Rust native Dubbo provider (yalnızca katalog, Netty/Apache Dubbo yok) |
| `-Pnative-db-query-provider` | PostgreSQL müşteri sorguları için native Rust Dubbo provider |
| `-Pnative-full-provider` | Katalog + tam müşteri CRUD için native Rust Dubbo provider |
| `-Pstream-catalog-provider` | Büyük liste streaming katalog provider'ı (`StreamCatalogService`) |
| `-Pglowroot` | İsteğe bağlı Glowroot telemetri entegrasyonunu (`0.10.0`) ekler |

Native profil derleme örneği:

```bash
mvn -Pnative-full-provider clean package
```

---

## Tuning Rehberi

Varsayılan ayarlar [rest-sample-dubbo-provider.properties](src/main/resources/rest-sample-dubbo-provider.properties) içindedir. Yavaş sorguların thread havuzunu kilitlememesi için provider eşzamanlılığını PostgreSQL HikariCP havuz boyutunuzla hizalayın:

```properties
# Thread havuzu ve I/O ayak izi
dubbo.provider.executor.thread-pool=eager
dubbo.provider.executor.io-threads=1
dubbo.provider.executor.core-threads=1
dubbo.provider.executor.max-threads=8
dubbo.provider.executor.queue-capacity=16

# Servis ve metot eşzamanlılık sınırları (DB havuz boyutuna göre ayarlayın)
dubbo.provider.service.default.max-concurrent=16
dubbo.provider.service.CustomerQueryService.max-concurrent=2
dubbo.provider.service.CustomerCommandService.max-concurrent=2
dubbo.provider.service.CustomerCommandService.method.patchCustomerStatus.max-concurrent=1
dubbo.provider.service.CustomerCommandService.method.deleteCustomer.max-concurrent=1

# Üretimde demo otomatik DDL'i kapatın; Flyway/Liquibase kullanın
sample.db.schema-init=false
sample.db.maximum-pool-size=4
```

Hazır katman dosyaları:
- [production.properties](src/main/resources/config/production.properties)
- [advanced-tuning.properties](src/main/resources/config/advanced-tuning.properties)

---

## İlgili Rehberler

- [Native Provider Rehberi](docs/NATIVE_PROVIDER.tr.md) · [Docker Kurulumu](docker/README.md) · [Fonksiyonel Operasyonlar](docs/functional-operations.tr.md) · [Kullanıcı Rehberi](docs/USER_GUIDE.tr.md) · [Değişiklik Günlüğü](CHANGELOG.md)
