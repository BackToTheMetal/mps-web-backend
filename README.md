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

Set the pinned MPS installation and its bundled Java runtime.

```powershell
$env:MPS_HOME = 'C:\Program Files\JetBrains\MPS 2026.1.2'
$env:JAVA_HOME = Join-Path $env:MPS_HOME 'jbr'
```

Build the MindMap v1 and v2 test fixtures by installing the backend locally, generating both MindMap projects with the MPS Ant task, and packaging their language providers. The same steps run in Linux CI. [CI workflow](.github/workflows/build.yml)

```powershell
mvn install -DskipTests
if ($LASTEXITCODE -ne 0) { throw 'Backend build failed.' }
$antClasspath = "$env:MPS_HOME/lib/ant/lib/*;$env:MPS_HOME/lib/*;$env:MPS_HOME/lib/mpsant/*"
foreach ($release in 'v1', 'v2') {
    $fixture = (Resolve-Path "src/test/resources/plugin/mindmap/$release").Path
    $project = Join-Path $fixture 'target/mps'
    $log = Join-Path $fixture 'target/make-log'
    New-Item -ItemType Directory -Force -Path $project, $log | Out-Null
    Get-ChildItem -LiteralPath (Join-Path $fixture 'mps') -Force | Copy-Item -Destination $project -Recurse -Force
    & (Join-Path $env:JAVA_HOME 'bin/java.exe') -cp $antClasspath org.apache.tools.ant.Main `
        -f (Join-Path $fixture 'scripts/mindmap.xml') `
        "-Dmps.home=$env:MPS_HOME" "-Dmindmap.project=$project" "-Dmake.log=$log"
    if ($LASTEXITCODE -ne 0) { throw "MindMap $release generation failed." }
    mvn -f (Join-Path $fixture 'pom.xml') package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw "MindMap $release packaging failed." }
}
```

With both fixtures built and Dolt listening locally, `mvn verify` runs the **Cucumber** integration suite through Maven Failsafe. It reads Gherkin `.feature` files under `src/test/resources/features`. The harness provisions a temporary database and removes it when the run finishes.

```powershell
$env:MPS_TEST_DOLT_URL = 'jdbc:mysql://127.0.0.1:3307/'
$env:MPS_TEST_DOLT_USER = 'root'
$env:MPS_TEST_DOLT_PASSWORD = ''
mvn verify
```

Override the feature directory with `MPS_TEST_FEATURES_DIRECTORY` or `-Dmps.test.features.dir=<directory>`. Cucumber writes HTML, JSON, and JUnit XML reports under `target/cucumber/`. Backend logs for the integration test are under `target/integration-runs/`.

After packaging the backend, you can invoke the standalone CLI runner with the fixture and feature directories. Omit `--feature` to run the full suite.

```powershell
& (Join-Path $env:JAVA_HOME 'bin/java.exe') --enable-native-access=ALL-UNNAMED `
  -cp "target/test-classes;target/mps-web-backend-1.0.0-SNAPSHOT.jar;target/test-lib/*" `
  org.mps.server.cucumber.CucumberCliRunner `
  --plugin-dir src/test/resources/plugin/mindmap `
  --features-dir src/test/resources/features `
  --feature mindmap `
  --report-dir target/cucumber-mindmap
```

## Database Initialization & Run

```powershell
$env:MPS_DATABASE_URL = 'jdbc:mysql://127.0.0.1:3307/mps_web_backend?sessionVariables=dolt_transaction_commit=0'
$env:MPS_DATABASE_USER = 'root'
mvn -f database/pom.xml liquibase:update
.\run.ps1 -ServerArguments @('--provision', '--repository=Demo', '--model=example.main')
.\run.ps1 -ServerArguments @('--server.port=8080')
```
