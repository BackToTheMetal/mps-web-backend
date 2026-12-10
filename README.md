# MPS Web Backend

Spring Boot (Java 21) REST server for collaborative, branch-based **JetBrains MPS (`2026.1.2`)** model persistence, editing, three-way merging, and language upgrades backed by **Dolt**.

## Local setup

Install JetBrains MPS **2026.1.2**, build **261.27258.1085**, plus Maven and Dolt. On macOS, choose the MPS download for Apple Silicon or Intel and run `brew install maven dolt`. On Windows, add Maven's `bin` directory to your user `Path` and install Dolt with `winget install --id DoltHub.Dolt --exact` or the Windows MSI. Open a new terminal after installing the tools. [MPS downloads](https://www.jetbrains.com/mps/download/) · [Maven installation](https://maven.apache.org/install.html) · [Dolt releases](https://github.com/dolthub/dolt/releases)

Run the commands below from the repository root. The server command builds the backend, creates the local database if needed, runs Liquibase, and provisions a `Demo` repository with an empty `example.main` model.

### macOS

1. Start Dolt in Terminal A and leave it running.

   ```sh
   bash dev.sh dolt
   ```

2. Start the backend in Terminal B.

   ```sh
   bash dev.sh server
   ```

### Windows

1. Start Dolt in PowerShell A and leave it running.

   ```powershell
   .\dev.ps1 dolt
   ```

2. Start the backend in PowerShell B.

   ```powershell
   .\dev.ps1 server
   ```

Open [health](http://127.0.0.1:8080/api/health) to check that the backend is ready and [repositories](http://127.0.0.1:8080/api/repositories) to confirm that `Demo` is listed. Stop either process with **Ctrl+C** in its terminal.

## Run the Cucumber stories

Keep Dolt running. The test command builds both MindMap fixtures, creates a temporary database, and starts its own backend. For a test-only session, start Dolt and go directly to these commands.

| Run | macOS | Windows |
| --- | --- | --- |
| Full Maven verification | `bash dev.sh test` | `.\dev.ps1 test` |
| MindMap smoke feature | `bash dev.sh test mindmap_smoke.feature` | `.\dev.ps1 test mindmap_smoke.feature` |

The optional argument matches part of a path under [`src/test/resources/features`](src/test/resources/features). Reports go to `target/cucumber/` for the full suite and `target/cucumber-filtered/` for a filtered run. Test backend logs are in `target/integration-runs/`.

## Local configuration

- **MPS** — The scripts use `/Applications/MPS.app/Contents` on macOS and `C:\Program Files\JetBrains\MPS 2026.1.2` on Windows. Set `MPS_HOME` if yours is installed elsewhere. The scripts use the Java runtime bundled with MPS.
- **Ports** — Dolt listens on `127.0.0.1:3307` with the local passwordless `root` account. The backend listens on `127.0.0.1:8080`. Set `MPS_DEV_DOLT_PORT` or `MPS_DEV_HTTP_PORT` to change those ports. Use the same Dolt port in both terminals.
- **Dolt data** — The data directory is `~/Library/Application Support/mps-web-backend/dolt` on macOS and `%LOCALAPPDATA%\mps-web-backend\dolt` on Windows. Set `MPS_DEV_DOLT_DATA_DIR` to choose another persistent directory.
- **Test overrides** — Set `MPS_TEST_DOLT_URL`, `MPS_TEST_DOLT_USER`, and `MPS_TEST_DOLT_PASSWORD` to use an existing test instance. The JDBC URL ends in `/` and the test account needs permission to create and drop databases. Set `MPS_TEST_FEATURES_DIRECTORY` to use another feature directory.
- **Manual database configuration** — Liquibase reads `MPS_DATABASE_URL`, `MPS_DATABASE_USER`, and `MPS_DATABASE_PASSWORD`. The backend reads the equivalent `MPS_SERVER_DATABASE_*` settings plus `MPS_SERVER_DOLT_DATABASE`. Both URLs include the database name and `?sessionVariables=dolt_transaction_commit=0`. [Liquibase configuration](database/pom.xml) · [Backend defaults](src/main/resources/application.yml)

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
