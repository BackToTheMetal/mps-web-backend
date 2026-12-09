package org.mps.server.cucumber.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.util.List;
import java.util.Map;

import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import io.cucumber.datatable.DataTable;
import org.mps.server.cucumber.ScenarioContext;
import org.mps.server.cucumber.ScenarioContext.HttpOutcome;
import org.mps.server.cucumber.TableAssertions;
import org.mps.server.rest.dto.BranchDto;
import org.mps.server.rest.dto.ForkRequestDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.mps.server.rest.dto.RepositoryDto;

/**
 * Steps for server metadata, repository discovery, branch lifecycle, and user session management.
 */
public final class ServerAndBranchSteps {
    private final ScenarioContext context;

    public ServerAndBranchSteps(ScenarioContext context) {
        this.context = context;
    }

    @Given("the MPS backend is running with language plugin {word}")
    public void verifyRunningWithPlugin(String pluginId) {
        final HttpOutcome health = context.get("/api/health");
        ScenarioContext.assertStatus(200, health);
        assertEquals("ready", health.json().path("status").asText());
        final boolean present = context.languages().stream().anyMatch(lang -> pluginId.equals(lang.getProvider()));
        assertTrue(present, "Expected language provider '" + pluginId + "' to be registered in /api/languages");
    }

    @Given("the MPS backend is running with language plugin {word} version {word}")
    public void ensureRunningWithPluginVersion(String pluginId, String version) throws Exception {
        context.restartBackendWithPluginVersion(version);
        verifyRunningWithPlugin(pluginId);
    }

    @When("the MPS backend restarts with language plugin version {word}")
    public void restartWithPluginVersion(String version) throws Exception {
        context.restartBackendWithPluginVersion(version);
        final HttpOutcome health = context.get("/api/health");
        ScenarioContext.assertStatus(200, health);
        assertEquals("ready", health.json().path("status").asText());
    }

    @Given("a repository {string} is provisioned with language {word} from plugin {word} and model {word}")
    public void provisionRepositoryWithPluginVersion(String repoName, String provider, String version, String modelName) throws Exception {
        final var repo = context.provisionRepository(repoName, modelName, provider, false, version);
        context.selectProvisionedRepository(repo);
    }

    @Then("language provider {word} supports releases:")
    public void assertProviderReleases(String provider, DataTable releasesTable) {
        final List<Integer> versions = context.languages().stream()
                .filter(r -> provider.equals(r.getProvider()))
                .map(r -> r.getVersion().getVersion())
                .toList();
        for (final Map<String, String> row : TableAssertions.rows(releasesTable)) {
            final int expected = Integer.parseInt(row.get("version"));
            assertTrue(versions.contains(expected), "Expected release " + expected + " for provider '" + provider + "'. Found: " + versions);
        }
    }

    @When("a client requests server health")
    public void requestHealth() {
        context.get("/api/health");
    }

    @When("a client requests server experiments")
    public void requestExperiments() {
        context.get("/api/experiments");
    }

    @When("a client requests available languages")
    public void requestLanguages() {
        context.get("/api/languages");
    }

    @Then("language provider {word} is available with concepts:")
    public void assertLanguageConcepts(String provider, DataTable conceptsTable) {
        final List<LanguageReleaseDto> releases = context.languages();
        final List<String> rootNames = releases.stream()
                .filter(r -> provider.equals(r.getProvider()))
                .flatMap(r -> r.getRoots().stream())
                .map(f -> f.getName())
                .toList();
        assertFalse(rootNames.isEmpty(), "No root concepts found for provider " + provider);
        for (final Map<String, String> row : TableAssertions.rows(conceptsTable)) {
            final String expected = row.get("concept");
            assertTrue(rootNames.stream().anyMatch(actual -> ScenarioContext.matchesFeature(actual, expected)),
                    "Missing concept '" + expected + "' in provider '" + provider + "'. Found: " + rootNames);
        }
    }

    @Given("the default repository is selected")
    public void selectDefaultRepository() {
        context.setCurrentRepoId(context.defaultRepoId());
        context.setCurrentBranch("main");
    }

    @Given("branch {word} is forked from {word}")
    public void forkBranchGiven(String branchAlias, String commitRef) {
        forkBranch("#system", branchAlias, commitRef);
    }

    @When("user {word} forks branch {word} from {word}")
    public void forkBranch(String user, String branchAlias, String commitRef) {
        final String actualName = context.allocateUniqueBranch(branchAlias);
        final String commitId = "main".equals(commitRef) ? context.mainHead() : context.resolveCommitId(commitRef);
        final HttpOutcome outcome = context.postJson("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/branches",
                new ForkRequestDto(actualName, commitId));
        if (outcome.status() == 200) {
            final BranchDto branch = ScenarioContext.readJson(outcome.body(), BranchDto.class);
            context.registerBranchAlias(branchAlias, branch.getName());
            context.refreshSession(user, branch.getName());
        }
    }

    @Given("active branch is {word}")
    public void setActiveBranch(String branchAlias) {
        context.setCurrentBranch(branchAlias);
    }

    @Given("user {word} switches to branch {word}")
    public void userSwitchesToBranch(String user, String branchAlias) {
        context.refreshSession(user, branchAlias);
    }

    @When("user {word} refreshes working copy")
    public void userRefreshesWorkingCopy(String user) {
        final var session = context.session(user);
        final String branch = session.branch() != null ? session.branch() : context.currentBranch();
        context.refreshSession(user, branch);
    }

    @When("user {word} deletes branch {word} with discard {word}")
    public void deleteBranch(String user, String branchAlias, String flag) {
        final String actualBranch = context.resolveBranch(branchAlias);
        final var session = context.requireSession(user);
        final String head = session.head() != null ? session.head() : context.mainHead();
        final String path = context.branchPath(actualBranch, "")
                + "?head=" + ScenarioContext.enc(head)
                + "&discard=" + ScenarioContext.enc(flag)
                + "&epoch=" + ScenarioContext.enc(session.epoch())
                + "&revision=" + session.revision();
        context.delete(path);
    }

    @When("a client lists repositories")
    public void listRepositories() {
        context.get("/api/repositories");
    }

    @When("a client lists branches")
    public void listBranches() {
        context.get("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/branches");
    }

    @Then("repositories include the default repository")
    public void assertDefaultRepositoryListed() {
        final List<RepositoryDto> repos = context.getList("/api/repositories", new TypeReference<>() {});
        assertTrue(repos.stream().anyMatch(r -> context.defaultRepoId().equals(r.getId())),
                "Default repository " + context.defaultRepoId() + " not present in " + repos);
    }

    @Then("repositories match:")
    public void assertRepositoriesMatch(DataTable expectedTable) {
        final List<RepositoryDto> repos = context.getList("/api/repositories", new TypeReference<>() {});
        TableAssertions.assertMatches(expectedTable, repos, this::repositoryCellMatches, "Repositories");
    }

    @Then("repositories include:")
    public void assertRepositoriesInclude(DataTable expectedTable) {
        final List<RepositoryDto> repos = context.getList("/api/repositories", new TypeReference<>() {});
        TableAssertions.assertIncludes(expectedTable, repos, this::repositoryCellMatches, "Repositories");
    }

    @Then("branches include {word}")
    public void assertBranchListed(String branchAlias) {
        final String actual = context.resolveBranch(branchAlias);
        final List<BranchDto> branches = context.getList("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/branches",
                new TypeReference<>() {});
        assertTrue(branches.stream().anyMatch(b -> actual.equals(b.getName())),
                "Expected branch " + actual + " in " + branches);
    }

    @Then("branches match:")
    public void assertBranchesMatch(DataTable expectedTable) {
        final List<BranchDto> branches = context.getList("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/branches",
                new TypeReference<>() {});
        TableAssertions.assertMatches(expectedTable, branches, this::branchCellMatches, "Branches");
    }

    @Then("branches include:")
    public void assertBranchesInclude(DataTable expectedTable) {
        final List<BranchDto> branches = context.getList("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/branches",
                new TypeReference<>() {});
        TableAssertions.assertIncludes(expectedTable, branches, this::branchCellMatches, "Branches");
    }

    private boolean repositoryCellMatches(RepositoryDto repo, Map.Entry<String, String> cell) {
        return switch (cell.getKey()) {
            case "id" -> {
                final String expected = "default".equals(cell.getValue()) ? context.defaultRepoId() : cell.getValue();
                yield TableAssertions.cellEquals(repo.getId(), expected, context);
            }
            case "name" -> TableAssertions.cellEquals(repo.getName(), cell.getValue(), context);
            case "model" -> TableAssertions.cellEquals(repo.getModel(), cell.getValue(), context);
            default -> throw new IllegalArgumentException("Unsupported repository column: " + cell.getKey());
        };
    }

    private boolean branchCellMatches(BranchDto branch, Map.Entry<String, String> cell) {
        return switch (cell.getKey()) {
            case "id" -> TableAssertions.cellEquals(branch.getId(), context.resolveBranch(cell.getValue()), context);
            case "name" -> TableAssertions.cellEquals(branch.getName(), context.resolveBranch(cell.getValue()), context);
            case "head" -> TableAssertions.cellEquals(branch.getHead(), context.resolveCommitId(cell.getValue()), context);
            default -> throw new IllegalArgumentException("Unsupported branch column: " + cell.getKey());
        };
    }

    @Then("branch {word} does not exist")
    public void assertBranchNotFound(String branchAlias) {
        final String actual = context.resolveBranch(branchAlias);
        final HttpOutcome outcome = context.get(context.branchPath(actual, "/working-copy"));
        assertEquals(404, outcome.status(), "Expected branch " + actual + " to be absent (404), got " + outcome.status());
    }
}
