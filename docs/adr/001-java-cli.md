# ADR-001: Java 25 local CLI with SQLite

Status: proposed for MVP; owner prefers Java.

## Context
Batch import, translation APIs, validation, caching and export dominate the workload. No ML training, server or UI required. Primary development environment is macOS.

## Decision
Java 25 LTS, Maven Wrapper, Picocli, Java HttpClient, Jackson JSON/YAML, SQLite JDBC, versioned SQL migrations, SLF4J + Logback, bounded virtual threads, JUnit 5 + AssertJ + WireMock, ArchUnit, GitHub Actions. Pin dependencies and verify Java 25/macOS compatibility at bootstrap. Start with a modular monolith, plain constructors for dependency injection, JDBC repositories and explicit transactions.

## Alternatives
- Python: strong data/LLM ecosystem, but less familiar to owner and unnecessary for API-centric processing.
- Spring Boot non-web: useful for DI and configuration in a larger application; unnecessary overhead at MVP. Add later only if justified.
- PostgreSQL: robust concurrency and multi-user operation; unnecessary operational overhead for single-user local batches.
- Spring Batch: mature batch infrastructure; revisit if execution complexity exceeds the local checkpoint model.

## Consequences
Simple local deployment (initially executable JAR + installed JDK), no external DB server. SQLite permits one writer at a time; serialize short write transactions, keep HTTP outside transactions and use a single coordinator initially. Virtual threads do not remove provider rate/concurrency limits. Native-image or jpackage distribution deferred.
