# MPS Web Backend

Spring Boot (Java 21) REST server for collaborative, branch-based **JetBrains MPS (`2026.1.2`)** model persistence, editing, three-way merging, and language upgrades backed by **Dolt**.

## Architecture

* **API-First OpenAPI Contract:** `src/main/resources/openapi/openapi.yml` generates `org.mps.server.rest.api.*` interfaces and `org.mps.server.rest.dto.*` DTOs.
* **Layered Package Structure:**
  * `config/` — `ServerProperties`, `WebConfiguration` (JSON content negotiation, encoded-slash passthrough, static editor assets)
  * `model/` — Pure domain types, semantic exceptions, `BlockLayout`, `BlockSnapshots`, and `MergeDiff`
  * `repository/` — `ModelStorageRepository`, `DoltSessionManager` (`mps-dolt-pool` HikariCP), and `DoltModelStorageRepository` (native Dolt branches, `AS OF` queries, `DOLT_DIFF`, `DOLT_MERGE`, `DOLT_RESET`, `DOLT_TAG`, and Dolt-ignored draft feeds/receipts)
  * `mps/` — `MpsRuntime`, `RepositoryRevision`, `MemoryModel`, `NodeCodec` (direct `SModel`/`SNode` mapping), `ModelTree`, `NodeEditing`, `CandidateValidator`, `LanguageProvider` SPI, and `LanguageUpgrades`
  * `src/test/resources/plugin/mindmap/` — Standalone test `LanguageProvider` plugins (`v1` and `v2` of `MindMapPlugin`) bundling the compiled MPS MindMap sample language and `v1 -> v2` migration
  * `service/` — Business logic interfaces & implementations (`RepositoryService`, `ModelViewService`, `WorkingCopyService`, `PublicationService`, `ServerInfoService`)
  * `rest/` — Thin `@RestController`s, `RequestTraceFilter`, and `GlobalExceptionHandler`

## Build & Verify

```powershell
$env:MPS_HOME = 'C:\Program Files\JetBrains\MPS 2026.1.2'
$env:JAVA_HOME = Join-Path $env:MPS_HOME 'jbr'
mvn verify
```

To execute the **JBehave** integration suite (`src/test/resources/stories/*.story`) against a local Dolt SQL server:

```powershell
$env:MPS_TEST_DOLT_URL = 'jdbc:mysql://127.0.0.1:3307/'
$env:MPS_TEST_DOLT_USER = 'root'
$env:MPS_TEST_DOLT_PASSWORD = ''
mvn verify
```

Or invoke the standalone CLI runner with a language plugin folder and a JBehave stories folder:

```powershell
java -cp "target/test-classes;target/mps-web-backend-1.0.0-SNAPSHOT.jar;target/test-lib/*" `
  org.mps.server.jbehave.JBehaveCliRunner `
  --plugin-dir src/test/resources/plugin `
  --stories-dir src/test/resources/stories
```

## Database Initialization & Run

```powershell
$env:MPS_DATABASE_URL = 'jdbc:mysql://127.0.0.1:3307/mps_web_backend?sessionVariables=dolt_transaction_commit=0'
$env:MPS_DATABASE_USER = 'root'
mvn -f database/pom.xml liquibase:update
.\run.ps1 -ServerArguments @('--provision', '--repository=Demo', '--model=example.main')
.\run.ps1 -ServerArguments @('--server.port=8080')
```
