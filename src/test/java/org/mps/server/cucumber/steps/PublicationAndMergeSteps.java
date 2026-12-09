package org.mps.server.cucumber.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.cucumber.datatable.DataTable;
import io.cucumber.java.ParameterType;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;
import org.mps.server.cucumber.ScenarioContext;
import org.mps.server.cucumber.ScenarioContext.HttpOutcome;
import org.mps.server.cucumber.ScenarioContext.NodeRef;
import org.mps.server.cucumber.ScenarioContext.UserSession;
import org.mps.server.cucumber.TableAssertions;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.DiscardRequestDto;
import org.mps.server.rest.dto.MergeRequestDto;
import org.mps.server.rest.dto.MergedDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.PageCommitDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.PublishedDto;
import org.mps.server.rest.dto.RootKeyDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.UpgradePreviewDto;
import org.mps.server.rest.dto.UpgradeRequestDto;
import org.mps.server.rest.dto.UpgradeResultDto;
import org.mps.server.rest.dto.UpgradeStepDto;

/**
 * Steps for full and selective commits, discard, change feeds, merging, and language upgrades.
 */
public final class PublicationAndMergeSteps {
    private final ScenarioContext context;

    public PublicationAndMergeSteps(ScenarioContext context) {
        this.context = context;
    }

    @ParameterType("[^\\s,]+(?:\\s*,\\s*[^\\s,]+)*")
    public List<String> aliases(String aliases) {
        return List.of(aliases.split("\\s*,\\s*"));
    }

    @When("user {word} commits working copy with message {string} as {word}")
    public void commitAll(String user, String message, String commitAlias) {
        executeCommit(user, message, commitAlias, List.of(), List.of());
    }

    @When("user {word} commits root {word} with message {string} as {word}")
    public void commitSingleRoot(String user, String rootAlias, String message, String commitAlias) {
        commitRoots(user, List.of(rootAlias), message, commitAlias);
    }

    @When("user {word} commits roots {aliases} with message {string} as {word}")
    public void commitRoots(String user, List<String> rootAliases, String message, String commitAlias) {
        final List<RootKeyDto> roots = rootAliases.stream().map(alias -> {
            final NodeRef ref = context.resolveNode(alias.strip());
            return new RootKeyDto(ref.modelId(), ref.nodeId());
        }).toList();
        executeCommit(user, message, commitAlias, List.of(), roots);
    }

    @When("user {word} commits model {word} with message {string} as {word}")
    public void commitSingleModel(String user, String modelRef, String message, String commitAlias) {
        commitModels(user, List.of(modelRef), message, commitAlias);
    }

    @When("user {word} commits models {aliases} with message {string} as {word}")
    public void commitModels(String user, List<String> modelRefs, String message, String commitAlias) {
        final List<String> models = modelRefs.stream().map(ref -> context.resolveModelId(ref.strip())).toList();
        executeCommit(user, message, commitAlias, models, List.of());
    }

    @When("user {word} commits selection with message {string} as {word}:")
    public void commitSelection(String user, String message, String commitAlias, DataTable selectionTable) {
        final var models = new ArrayList<String>();
        final var roots = new ArrayList<RootKeyDto>();
        for (final Map<String, String> row : TableAssertions.rows(selectionTable)) {
            final String kind = row.get("kind");
            if ("model".equalsIgnoreCase(kind)) {
                models.add(context.resolveModelId(row.get("model")));
            } else if ("root".equalsIgnoreCase(kind)) {
                final NodeRef ref = context.resolveNode(row.get("root"));
                final String modelId = row.containsKey("model") && !row.get("model").isBlank()
                        ? context.resolveModelId(row.get("model"))
                        : ref.modelId();
                roots.add(new RootKeyDto(modelId, ref.nodeId()));
            } else {
                throw new IllegalArgumentException("Unsupported commit selection kind: " + kind);
            }
        }
        executeCommit(user, message, commitAlias, models, roots);
    }

    @When("user {word} retries commit {word} with the same request ID")
    public void retryCommit(String user, String commitAlias) {
        final UserSession session = context.requireSession(user);
        final CommitRequestDto previous = session.lastCommitRequest();
        assertNotNull(previous, "No prior commit request recorded for user " + user);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/commit"), previous);
        if (outcome.status() == 200 && session.lastCommitResult() != null) {
            final PublishedDto replayed = ScenarioContext.readJson(outcome.body(), PublishedDto.class);
            assertEquals(session.lastCommitResult(), replayed, "Idempotent commit retry should return identical response.");
        }
    }

    @When("user {word} discards working copy changes")
    public void discard(String user) {
        final UserSession session = context.requireSession(user);
        final var request = new DiscardRequestDto(session.epoch(), session.revision());
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/discard"), request);
        if (outcome.status() == 200) {
            final StateDto reset = ScenarioContext.readJson(outcome.body(), StateDto.class);
            session.updateState(session.branch(), reset);
        }
    }

    @When("user {word} polls changes since revision {long} with epoch {string}")
    public void pollChangesWithEpoch(String user, long since, String epoch) {
        final UserSession session = context.requireSession(user);
        final HttpOutcome outcome = context.get(context.branchPath(session.branch(),
                "/working-copy/repository-changes?epoch=" + ScenarioContext.enc(epoch) + "&since=" + since));
        if (outcome.status() == 200) {
            session.setLastFeed(ScenarioContext.readJson(outcome.body(), ProjectFeedDto.class));
        }
    }

    @When("user {word} polls changes since revision {long}")
    public void pollChanges(String user, long since) {
        final UserSession session = context.requireSession(user);
        pollChangesWithEpoch(user, since, session.epoch());
    }

    @Then("working copy state has revision {long}, changedRoots {int}, and pendingEdits {word} {long}")
    public void assertWorkingCopyState(long rev, int roots, String cmp, long count) {
        final StateDto state = context.getJson(context.branchPath(context.currentBranch(), "/working-copy"), StateDto.class);
        assertEquals(rev, state.getRevision(), "Working copy revision mismatch");
        assertPendingState(state, roots, cmp, count);
    }

    @Then("working copy state has changedRoots {int} and pendingEdits {word} {long}")
    public void assertWorkingCopyPendingState(int roots, String cmp, long count) {
        final StateDto state = context.getJson(context.branchPath(context.currentBranch(), "/working-copy"), StateDto.class);
        assertPendingState(state, roots, cmp, count);
    }

    private static void assertPendingState(StateDto state, int roots, String cmp, long count) {
        assertEquals(roots, state.getChangedRoots(), "Working copy changedRoots mismatch");
        switch (cmp) {
            case "==" -> assertEquals(count, state.getPendingEdits(), "Working copy pendingEdits mismatch");
            case ">" -> assertTrue(state.getPendingEdits() > count, "Expected pendingEdits > " + count + ", was " + state.getPendingEdits());
            case ">=" -> assertTrue(state.getPendingEdits() >= count, "Expected pendingEdits >= " + count + ", was " + state.getPendingEdits());
            default -> throw new IllegalArgumentException("Unsupported comparison operator: " + cmp);
        }
    }

    @Then("user {word} epoch changed")
    public void assertEpochChanged(String user) {
        final UserSession session = context.requireSession(user);
        assertNotEquals(session.initialEpoch(), session.epoch(), "Expected epoch to rotate after discard");
    }

    @Then("change feed requires reload")
    public void assertFeedRequiresReload() {
        final HttpOutcome outcome = context.lastOutcome();
        ScenarioContext.assertStatus(200, outcome);
        final ProjectFeedDto feed = ScenarioContext.readJson(outcome.body(), ProjectFeedDto.class);
        assertTrue(Boolean.TRUE.equals(feed.getReload()), "Expected reload=true in change feed");
    }

    @Then("change feed returns {int} batches")
    public void assertFeedBatchCount(int count) {
        final HttpOutcome outcome = context.lastOutcome();
        ScenarioContext.assertStatus(200, outcome);
        final ProjectFeedDto feed = ScenarioContext.readJson(outcome.body(), ProjectFeedDto.class);
        assertEquals(count, feed.getBatches().size(), "Feed batch count mismatch");
    }

    @Then("commit {word} has {int} parent\\(s\\)")
    public void assertCommitParentCount(String commitAlias, int parentCount) {
        final CommitDto commit = context.commitDto(commitAlias);
        assertEquals(parentCount, commit.getParents().size(), "Commit parent count mismatch for " + commitAlias);
    }

    @Then("commit {word} contains model {word}")
    public void assertCommitContainsModel(String commitAlias, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final List<ModelInfoDto> models = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId) + "/models",
                new TypeReference<>() {});
        assertTrue(models.stream().anyMatch(m -> modelId.equals(m.getId()) || modelRef.equals(m.getName())),
                "Expected model '" + modelRef + "' in commit " + commitId);
    }

    @Then("commit {word} does not contain model {word}")
    public void assertCommitExcludesModel(String commitAlias, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final List<ModelInfoDto> models = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId) + "/models",
                new TypeReference<>() {});
        assertFalse(models.stream().anyMatch(m -> modelId.equals(m.getId()) || modelRef.equals(m.getName())),
                "Did not expect model '" + modelRef + "' in commit " + commitId);
    }

    @Then("commit {word} does not contain root {word} in model {word}")
    public void assertCommitExcludesRoot(String commitAlias, String rootAlias, String modelRef) {
        final NodeRef root = context.resolveNode(rootAlias);
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final PageRootSummaryDto page = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250",
                PageRootSummaryDto.class);
        assertFalse(page.getItems().stream().anyMatch(r -> root.nodeId().equals(r.getId())),
                "Did not expect root " + root.nodeId() + " in commit " + commitId);
    }

    @When("a client lists commits")
    public void listCommits() {
        listCommitsOnBranch(context.currentBranch());
    }

    @When("a client lists commits on branch {word}")
    public void listCommitsOnBranch(String branchAlias) {
        final String branch = context.resolveBranch(branchAlias);
        context.get(context.branchPath(branch, "/commits?offset=0&limit=100"));
    }

    @Then("commits match:")
    public void assertCommitsMatch(DataTable expectedTable) {
        assertCommitsOnBranchMatch(context.currentBranch(), expectedTable);
    }

    @Then("commits on branch {word} match:")
    public void assertCommitsOnBranchMatch(String branchAlias, DataTable expectedTable) {
        final List<CommitDto> items = fetchCommits(branchAlias);
        TableAssertions.assertMatches(expectedTable, items, this::commitCellMatches, "Commits");
    }

    @Then("commits include:")
    public void assertCommitsInclude(DataTable expectedTable) {
        assertCommitsOnBranchInclude(context.currentBranch(), expectedTable);
    }

    @Then("commits on branch {word} include:")
    public void assertCommitsOnBranchInclude(String branchAlias, DataTable expectedTable) {
        final List<CommitDto> items = fetchCommits(branchAlias);
        TableAssertions.assertIncludes(expectedTable, items, this::commitCellMatches, "Commits");
    }

    private List<CommitDto> fetchCommits(String branchAlias) {
        final String branch = context.resolveBranch(branchAlias);
        return context.getJson(context.branchPath(branch, "/commits?offset=0&limit=100"), PageCommitDto.class).getItems();
    }

    private boolean commitCellMatches(CommitDto commit, Map.Entry<String, String> cell) {
        return switch (cell.getKey()) {
            case "id" -> TableAssertions.cellEquals(commit.getId(), context.resolveCommitId(cell.getValue()), context);
            case "message" -> TableAssertions.cellEquals(commit.getMessage(), cell.getValue(), context);
            case "edits" -> TableAssertions.cellEquals(Integer.toString(commit.getEdits()), cell.getValue(), context);
            case "parent" -> TableAssertions.cellEquals(commit.getParent(), context.resolveCommitId(cell.getValue()), context);
            default -> throw new IllegalArgumentException("Unsupported commit column: " + cell.getKey());
        };
    }

    @Then("branch commit history includes {word}")
    public void assertBranchHistoryIncludes(String commitAlias) {
        final String commitId = context.resolveCommitId(commitAlias);
        final PageCommitDto history = context.getJson(context.branchPath(context.currentBranch(), "/commits?offset=0&limit=100"),
                PageCommitDto.class);
        assertTrue(history.getItems().stream().anyMatch(c -> commitId.equals(c.getId())),
                "Commit " + commitId + " not found in history of " + context.currentBranch());
    }

    @When("user {word} merges branch {word} into active branch with message {string} as {word}")
    public void mergeBranch(String user, String sourceBranch, String message, String mergeAlias) {
        final UserSession targetSession = context.requireSession(user);
        final String actualSource = context.resolveBranch(sourceBranch);
        final StateDto sourceState = context.getJson(context.branchPath(actualSource, "/working-copy"), StateDto.class);
        final var request = new MergeRequestDto(
                targetSession.epoch(),
                targetSession.revision(),
                targetSession.head(),
                actualSource,
                sourceState.getHead(),
                message).requestId(UUID.randomUUID().toString());
        final HttpOutcome outcome = context.postJson(context.branchPath(targetSession.branch(), "/merge"), request);
        if (outcome.status() == 200) {
            final MergedDto merged = ScenarioContext.readJson(outcome.body(), MergedDto.class);
            context.registerMergeAlias(mergeAlias, merged);
            targetSession.updateState(targetSession.branch(), merged.getState());
        }
    }

    @When("user {word} requests merge details between {word} and {word}")
    public void mergeDetailsBetweenCommits(String user, String beforeCommit, String afterCommit) {
        final String before = context.resolveCommitId(beforeCommit);
        final String after = context.resolveCommitId(afterCommit);
        final String modelId = context.resolveModelId("default");
        final PageRootSummaryDto roots = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(after)
                        + "/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=10",
                PageRootSummaryDto.class);
        assertFalse(roots.getItems().isEmpty(), "No roots found in commit " + after);
        final String rootId = roots.getItems().getFirst().getId();
        context.get("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/models/" + ScenarioContext.enc(modelId)
                + "/merge-details/" + ScenarioContext.enc(rootId) + "?before=" + ScenarioContext.enc(before) + "&after=" + ScenarioContext.enc(after));
    }

    @When("user {word} requests merge details for root {word} between {word} and {word}")
    public void mergeDetailsForRoot(String user, String rootAlias, String beforeCommit, String afterCommit) {
        final NodeRef root = context.resolveNode(rootAlias);
        final String before = context.resolveCommitId(beforeCommit);
        final String after = context.resolveCommitId(afterCommit);
        context.get("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/models/" + ScenarioContext.enc(root.modelId())
                + "/merge-details/" + ScenarioContext.enc(root.nodeId()) + "?before=" + ScenarioContext.enc(before) + "&after=" + ScenarioContext.enc(after));
    }

    @Then("merge result status is {string}")
    public void assertMergeStatus(String status) {
        final MergedDto merged = ScenarioContext.readJson(context.lastOutcome().body(), MergedDto.class);
        assertEquals(status, merged.getReport().getStatus().getValue());
    }

    @Then("merge conflicts include root {word}")
    public void assertMergeConflictsInclude(String rootAlias) {
        final NodeRef root = context.resolveNode(rootAlias);
        final var json = context.lastOutcome().json();
        assertNotNull(json, "Expected merge conflict JSON");
        final var conflicts = json.path("report").path("conflicts");
        assertTrue(conflicts.isArray() && !conflicts.isEmpty(), "Expected non-empty merge conflicts: " + json);
        boolean found = false;
        for (final var item : conflicts) {
            if (root.nodeId().equals(item.path("root").asText())) {
                found = true;
                break;
            }
        }
        assertTrue(found, "Conflict for root " + root.nodeId() + " not found in " + conflicts);
    }

    @When("user {word} previews upgrade of provider {word} to version {int}")
    public void previewUpgrade(String user, String provider, int version) {
        final UserSession session = context.requireSession(user);
        final var request = new UpgradeRequestDto(session.epoch(), session.revision(), session.head(), provider, version);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/language-upgrades/preview"), request);
        if (outcome.status() == 200) {
            session.setLastUpgradePreview(ScenarioContext.readJson(outcome.body(), UpgradePreviewDto.class));
        }
    }

    @When("user {word} applies upgrade of provider {word} to version {int} with message {string} as {word}")
    public void applyUpgrade(String user, String provider, int version, String message, String commitAlias) {
        final UserSession session = context.requireSession(user);
        final var request = new UpgradeRequestDto(session.epoch(), session.revision(), session.head(), provider, version)
                .message(message)
                .requestId(UUID.randomUUID().toString());
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/language-upgrades/apply"), request);
        if (outcome.status() == 200) {
            final UpgradeResultDto result = ScenarioContext.readJson(outcome.body(), UpgradeResultDto.class);
            context.registerCommitAlias(commitAlias, new PublishedDto(result.getCommit(), result.getState()));
            session.setLastUpgradeResult(result);
            session.updateState(session.branch(), result.getState());
        }
    }

    @Then("upgrade preview for {word} includes model {word} and step {word} {int} -> {int} with changedRoots {int}")
    public void assertUpgradePreviewIncludes(String user, String modelRef, String provider, int from, int to, int changedRoots) {
        final UpgradePreviewDto preview = context.requireSession(user).lastUpgradePreview();
        assertNotNull(preview, "No upgrade preview recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertTrue(preview.getModels().contains(modelId),
                "Expected preview models " + preview.getModels() + " to include " + modelRef + " (" + modelId + ")");
        assertTrue(preview.getSteps().contains(new UpgradeStepDto(provider, from, to)),
                "Expected step " + provider + " " + from + " -> " + to + " in " + preview.getSteps());
        assertEquals(changedRoots, preview.getChangedRoots(), "Upgrade preview changedRoots mismatch");
    }

    @Then("upgrade preview for {word} excludes model {word}")
    public void assertUpgradePreviewExcludes(String user, String modelRef) {
        final UpgradePreviewDto preview = context.requireSession(user).lastUpgradePreview();
        assertNotNull(preview, "No upgrade preview recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertFalse(preview.getModels().contains(modelId),
                "Expected preview models " + preview.getModels() + " to exclude " + modelRef + " (" + modelId + ")");
    }

    @Then("upgrade result for {word} includes model {word} and step {word} {int} -> {int}")
    public void assertUpgradeResultIncludes(String user, String modelRef, String provider, int from, int to) {
        final UpgradeResultDto result = context.requireSession(user).lastUpgradeResult();
        assertNotNull(result, "No upgrade result recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertTrue(result.getModels().contains(modelId),
                "Expected upgrade models " + result.getModels() + " to include " + modelRef + " (" + modelId + ")");
        assertTrue(result.getSteps().contains(new UpgradeStepDto(provider, from, to)),
                "Expected step " + provider + " " + from + " -> " + to + " in " + result.getSteps());
    }

    @Then("upgrade result for {word} excludes model {word}")
    public void assertUpgradeResultExcludes(String user, String modelRef) {
        final UpgradeResultDto result = context.requireSession(user).lastUpgradeResult();
        assertNotNull(result, "No upgrade result recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertFalse(result.getModels().contains(modelId),
                "Expected upgrade models " + result.getModels() + " to exclude " + modelRef + " (" + modelId + ")");
    }

    @Then("model {word} has language {word} at version {int}")
    public void assertWorkingModelLanguageVersion(String modelRef, String provider, int version) {
        final String modelId = context.resolveModelId(modelRef);
        final List<ModelInfoDto> models = context.getList(context.branchPath(context.currentBranch(), "/working-copy/models"),
                new TypeReference<>() {});
        final ModelInfoDto model = models.stream().filter(m -> modelId.equals(m.getId())).findFirst()
                .orElseThrow(() -> new AssertionError("Model not found in working copy: " + modelRef));
        final var lang = model.getLanguages().get(provider);
        assertNotNull(lang, "Language provider '" + provider + "' missing on model " + modelRef);
        assertEquals(version, lang.getVersion(), "Language version mismatch on model " + modelRef);
    }

    @Then("model {word} in commit {word} has language {word} at version {int}")
    public void assertCommitModelLanguageVersion(String modelRef, String commitAlias, String provider, int version) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final List<ModelInfoDto> models = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId) + "/models",
                new TypeReference<>() {});
        final ModelInfoDto model = models.stream().filter(m -> modelId.equals(m.getId())).findFirst()
                .orElseThrow(() -> new AssertionError("Model not found in commit " + commitAlias + ": " + modelRef));
        final var lang = model.getLanguages().get(provider);
        assertNotNull(lang, "Language provider '" + provider + "' missing on model " + modelRef + " in commit " + commitAlias);
        assertEquals(version, lang.getVersion(), "Language version mismatch on model " + modelRef + " in commit " + commitAlias);
    }

    private void executeCommit(String user, String message, String commitAlias, List<String> models, List<RootKeyDto> roots) {
        final UserSession session = context.requireSession(user);
        final String requestId = UUID.randomUUID().toString();
        final var request = new CommitRequestDto(session.epoch(), session.revision(), session.head(), message)
                .requestId(requestId)
                .models(models)
                .roots(roots);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/commit"), request);
        if (outcome.status() == 200) {
            final PublishedDto published = ScenarioContext.readJson(outcome.body(), PublishedDto.class);
            context.registerCommitAlias(commitAlias, published);
            session.updateState(session.branch(), published.getState());
            session.recordCommit(request, published);
        }
    }
}
