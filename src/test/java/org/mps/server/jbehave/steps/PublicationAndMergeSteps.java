package org.mps.server.jbehave.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jbehave.core.annotations.Then;
import org.jbehave.core.annotations.When;
import org.jbehave.core.model.ExamplesTable;
import org.mps.server.jbehave.ScenarioContext;
import org.mps.server.jbehave.ScenarioContext.HttpOutcome;
import org.mps.server.jbehave.ScenarioContext.NodeRef;
import org.mps.server.jbehave.ScenarioContext.UserSession;
import org.mps.server.jbehave.TableAssertions;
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
 * JBehave steps for full and selective commits, discard, change feeds, merging, and language upgrades.
 */
public final class PublicationAndMergeSteps {
    private final ScenarioContext context;

    public PublicationAndMergeSteps(ScenarioContext context) {
        this.context = context;
    }

    @When("user $user commits working copy with message \"$message\" as $commitAlias")
    public void commitAll(String user, String message, String commitAlias) {
        executeCommit(user, message, commitAlias, List.of(), List.of());
    }

    @When("user $user commits root $rootAlias with message \"$message\" as $commitAlias")
    public void commitSingleRoot(String user, String rootAlias, String message, String commitAlias) {
        commitRoots(user, List.of(rootAlias), message, commitAlias);
    }

    @When("user $user commits roots $rootAliases with message \"$message\" as $commitAlias")
    public void commitRoots(String user, List<String> rootAliases, String message, String commitAlias) {
        final List<RootKeyDto> roots = rootAliases.stream().map(alias -> {
            final NodeRef ref = context.resolveNode(alias.strip());
            return new RootKeyDto(ref.modelId(), ref.nodeId());
        }).toList();
        executeCommit(user, message, commitAlias, List.of(), roots);
    }

    @When("user $user commits model $modelRef with message \"$message\" as $commitAlias")
    public void commitSingleModel(String user, String modelRef, String message, String commitAlias) {
        commitModels(user, List.of(modelRef), message, commitAlias);
    }

    @When("user $user commits models $modelRefs with message \"$message\" as $commitAlias")
    public void commitModels(String user, List<String> modelRefs, String message, String commitAlias) {
        final List<String> models = modelRefs.stream().map(ref -> context.resolveModelId(ref.strip())).toList();
        executeCommit(user, message, commitAlias, models, List.of());
    }

    @When("user $user commits selection with message \"$message\" as $commitAlias: $selectionTable")
    public void commitSelection(String user, String message, String commitAlias, ExamplesTable selectionTable) {
        final var models = new ArrayList<String>();
        final var roots = new ArrayList<RootKeyDto>();
        for (final Map<String, String> row : selectionTable.getRows()) {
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

    @When("user $user retries commit $commitAlias with the same request ID")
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

    @When("user $user discards working copy changes")
    public void discard(String user) {
        final UserSession session = context.requireSession(user);
        final var request = new DiscardRequestDto(session.epoch(), session.revision());
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/discard"), request);
        if (outcome.status() == 200) {
            final StateDto reset = ScenarioContext.readJson(outcome.body(), StateDto.class);
            session.updateState(session.branch(), reset);
        }
    }

    @When(value = "user $user polls changes since revision $since with epoch \"$epoch\"", priority = 10)
    public void pollChangesWithEpoch(String user, long since, String epoch) {
        final UserSession session = context.requireSession(user);
        final HttpOutcome outcome = context.get(context.branchPath(session.branch(),
                "/working-copy/repository-changes?epoch=" + ScenarioContext.enc(epoch) + "&since=" + since));
        if (outcome.status() == 200) {
            session.setLastFeed(ScenarioContext.readJson(outcome.body(), ProjectFeedDto.class));
        }
    }

    @When("user $user polls changes since revision $since")
    public void pollChanges(String user, long since) {
        final UserSession session = context.requireSession(user);
        pollChangesWithEpoch(user, since, session.epoch());
    }

    @Then("working copy state has revision $rev, changedRoots $roots, and pendingEdits $cmp $count")
    public void assertWorkingCopyState(long rev, int roots, String cmp, long count) {
        final StateDto state = context.getJson(context.branchPath(context.currentBranch(), "/working-copy"), StateDto.class);
        assertEquals(rev, state.getRevision(), "Working copy revision mismatch");
        assertPendingState(state, roots, cmp, count);
    }

    @Then("working copy state has changedRoots $roots and pendingEdits $cmp $count")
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

    @Then("user $user epoch changed")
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

    @Then("change feed returns $count batches")
    public void assertFeedBatchCount(int count) {
        final HttpOutcome outcome = context.lastOutcome();
        ScenarioContext.assertStatus(200, outcome);
        final ProjectFeedDto feed = ScenarioContext.readJson(outcome.body(), ProjectFeedDto.class);
        assertEquals(count, feed.getBatches().size(), "Feed batch count mismatch");
    }

    @Then("commit $commitAlias has $parentCount parent(s)")
    public void assertCommitParentCount(String commitAlias, int parentCount) {
        final CommitDto commit = context.commitDto(commitAlias);
        assertEquals(parentCount, commit.getParents().size(), "Commit parent count mismatch for " + commitAlias);
    }

    @Then("commit $commitAlias contains model $modelRef")
    public void assertCommitContainsModel(String commitAlias, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final List<ModelInfoDto> models = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId) + "/models",
                new TypeReference<>() {});
        assertTrue(models.stream().anyMatch(m -> modelId.equals(m.getId()) || modelRef.equals(m.getName())),
                "Expected model '" + modelRef + "' in commit " + commitId);
    }

    @Then("commit $commitAlias does not contain model $modelRef")
    public void assertCommitExcludesModel(String commitAlias, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        final List<ModelInfoDto> models = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId) + "/models",
                new TypeReference<>() {});
        assertFalse(models.stream().anyMatch(m -> modelId.equals(m.getId()) || modelRef.equals(m.getName())),
                "Did not expect model '" + modelRef + "' in commit " + commitId);
    }

    @Then("commit $commitAlias does not contain root $rootAlias in model $modelRef")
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

    @When(value = "a client lists commits on branch $branchAlias", priority = 10)
    public void listCommitsOnBranch(String branchAlias) {
        final String branch = context.resolveBranch(branchAlias);
        context.get(context.branchPath(branch, "/commits?offset=0&limit=100"));
    }

    @Then("commits match: $expectedTable")
    public void assertCommitsMatch(ExamplesTable expectedTable) {
        assertCommitsOnBranchMatch(context.currentBranch(), expectedTable);
    }

    @Then(value = "commits on branch $branchAlias match: $expectedTable", priority = 10)
    public void assertCommitsOnBranchMatch(String branchAlias, ExamplesTable expectedTable) {
        final List<CommitDto> items = fetchCommits(branchAlias);
        TableAssertions.assertMatches(expectedTable, items, this::commitCellMatches, "Commits");
    }

    @Then("commits include: $expectedTable")
    public void assertCommitsInclude(ExamplesTable expectedTable) {
        assertCommitsOnBranchInclude(context.currentBranch(), expectedTable);
    }

    @Then(value = "commits on branch $branchAlias include: $expectedTable", priority = 10)
    public void assertCommitsOnBranchInclude(String branchAlias, ExamplesTable expectedTable) {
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

    @Then("branch commit history includes $commitAlias")
    public void assertBranchHistoryIncludes(String commitAlias) {
        final String commitId = context.resolveCommitId(commitAlias);
        final PageCommitDto history = context.getJson(context.branchPath(context.currentBranch(), "/commits?offset=0&limit=100"),
                PageCommitDto.class);
        assertTrue(history.getItems().stream().anyMatch(c -> commitId.equals(c.getId())),
                "Commit " + commitId + " not found in history of " + context.currentBranch());
    }

    @When("user $user merges branch $sourceBranch into active branch with message \"$message\" as $mergeAlias")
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

    @When("user $user requests merge details between $beforeCommit and $afterCommit")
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

    @When("user $user requests merge details for root $rootAlias between $beforeCommit and $afterCommit")
    public void mergeDetailsForRoot(String user, String rootAlias, String beforeCommit, String afterCommit) {
        final NodeRef root = context.resolveNode(rootAlias);
        final String before = context.resolveCommitId(beforeCommit);
        final String after = context.resolveCommitId(afterCommit);
        context.get("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/models/" + ScenarioContext.enc(root.modelId())
                + "/merge-details/" + ScenarioContext.enc(root.nodeId()) + "?before=" + ScenarioContext.enc(before) + "&after=" + ScenarioContext.enc(after));
    }

    @Then("merge result status is \"$status\"")
    public void assertMergeStatus(String status) {
        final MergedDto merged = ScenarioContext.readJson(context.lastOutcome().body(), MergedDto.class);
        assertEquals(status, merged.getReport().getStatus().getValue());
    }

    @Then("merge conflicts include root $rootAlias")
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

    @When("user $user previews upgrade of provider $provider to version $version")
    public void previewUpgrade(String user, String provider, int version) {
        final UserSession session = context.requireSession(user);
        final var request = new UpgradeRequestDto(session.epoch(), session.revision(), session.head(), provider, version);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/language-upgrades/preview"), request);
        if (outcome.status() == 200) {
            session.setLastUpgradePreview(ScenarioContext.readJson(outcome.body(), UpgradePreviewDto.class));
        }
    }

    @When("user $user applies upgrade of provider $provider to version $version with message \"$message\" as $commitAlias")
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

    @Then("upgrade preview for $user includes model $modelRef and step $provider $from -> $to with changedRoots $changedRoots")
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

    @Then("upgrade preview for $user excludes model $modelRef")
    public void assertUpgradePreviewExcludes(String user, String modelRef) {
        final UpgradePreviewDto preview = context.requireSession(user).lastUpgradePreview();
        assertNotNull(preview, "No upgrade preview recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertFalse(preview.getModels().contains(modelId),
                "Expected preview models " + preview.getModels() + " to exclude " + modelRef + " (" + modelId + ")");
    }

    @Then("upgrade result for $user includes model $modelRef and step $provider $from -> $to")
    public void assertUpgradeResultIncludes(String user, String modelRef, String provider, int from, int to) {
        final UpgradeResultDto result = context.requireSession(user).lastUpgradeResult();
        assertNotNull(result, "No upgrade result recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertTrue(result.getModels().contains(modelId),
                "Expected upgrade models " + result.getModels() + " to include " + modelRef + " (" + modelId + ")");
        assertTrue(result.getSteps().contains(new UpgradeStepDto(provider, from, to)),
                "Expected step " + provider + " " + from + " -> " + to + " in " + result.getSteps());
    }

    @Then("upgrade result for $user excludes model $modelRef")
    public void assertUpgradeResultExcludes(String user, String modelRef) {
        final UpgradeResultDto result = context.requireSession(user).lastUpgradeResult();
        assertNotNull(result, "No upgrade result recorded for user " + user);
        final String modelId = context.resolveModelId(modelRef);
        assertFalse(result.getModels().contains(modelId),
                "Expected upgrade models " + result.getModels() + " to exclude " + modelRef + " (" + modelId + ")");
    }

    @Then("model $modelRef has language $provider at version $version")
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

    @Then(value = "model $modelRef in commit $commitAlias has language $provider at version $version", priority = 10)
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
