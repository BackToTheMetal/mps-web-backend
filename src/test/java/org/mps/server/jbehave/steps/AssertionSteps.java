package org.mps.server.jbehave.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

import org.jbehave.core.annotations.Then;
import org.jbehave.core.model.ExamplesTable;
import org.mps.server.jbehave.ScenarioContext;
import org.mps.server.jbehave.ScenarioContext.HttpOutcome;
import org.mps.server.jbehave.ScenarioContext.NodeRef;
import org.mps.server.jbehave.TableAssertions;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.NodeDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.PropertyFieldDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.RootSummaryDto;

/**
 * JBehave assertion steps for HTTP envelopes, diagnostics, models, roots, and node properties/references/children.
 */
public final class AssertionSteps {
    private final ScenarioContext context;

    public AssertionSteps(ScenarioContext context) {
        this.context = context;
    }

    @Then("the last request succeeded")
    public void assertLastSucceeded() {
        ScenarioContext.assertStatus(200, context.lastOutcome());
    }

    @Then("the last request failed with status $status")
    public void assertLastFailed(int status) {
        final HttpOutcome outcome = context.lastOutcome();
        assertEquals(status, outcome.status(), "Unexpected status with body: " + outcome.body());
    }

    @Then("the last error message contains \"$text\"")
    public void assertLastErrorContains(String text) {
        final HttpOutcome outcome = context.lastOutcome();
        assertNotNull(outcome.json(), "Expected JSON error body, got: " + outcome.body());
        final String message = outcome.json().path("error").asText(outcome.body());
        assertTrue(message.contains(text), "Expected error containing '" + text + "' but was: " + outcome.body());
    }

    @Then("the validation diagnostics include: $table")
    public void assertDiagnostics(ExamplesTable table) {
        final HttpOutcome outcome = context.lastOutcome();
        assertNotNull(outcome.json(), "Expected JSON validation envelope, got: " + outcome.body());
        final JsonNode diagnostics = outcome.json().path("diagnostics");
        assertTrue(diagnostics.isArray() && !diagnostics.isEmpty(), "Expected diagnostics array in: " + outcome.body());
        for (final Map<String, String> row : table.getRows()) {
            final String expectedMessage = row.getOrDefault("message", "");
            boolean matched = false;
            for (final JsonNode item : diagnostics) {
                if (item.path("message").asText("").contains(expectedMessage)) {
                    matched = true;
                    break;
                }
            }
            assertTrue(matched, "Diagnostic message '" + expectedMessage + "' not found in " + diagnostics);
        }
    }

    @Then("response headers match: $table")
    public void assertHeaders(ExamplesTable table) {
        final HttpOutcome outcome = context.lastOutcome();
        for (final Map<String, String> row : table.getRows()) {
            final String name = row.get("header");
            final String expected = row.get("value");
            final String actual = outcome.headers().firstValue(name).orElse(null);
            if ("#nonblank".equals(expected)) {
                assertNotNull(actual, "Missing header " + name);
                assertFalse(actual.isBlank(), "Header " + name + " should not be blank");
            } else {
                assertEquals(expected, actual, "Header " + name + " mismatch");
            }
        }
    }

    @Then("working copy contains models: $expectedTable")
    public void assertWorkingModels(ExamplesTable expectedTable) {
        final List<ModelInfoDto> models = context.getList(context.branchPath(context.currentBranch(), "/working-copy/models"),
                new TypeReference<>() {});
        final List<String> names = models.stream().map(ModelInfoDto::getName).toList();
        for (final Map<String, String> row : expectedTable.getRows()) {
            final String expectedName = row.get("name");
            assertTrue(names.contains(expectedName), "Expected model '" + expectedName + "' in " + names);
        }
    }

    @Then("working copy root count in model $modelRef is $count")
    public void assertWorkingRootCount(String modelRef, int count) {
        final String modelId = context.resolveModelId(modelRef);
        final ModelSnapshotDto snapshot = context.getJson(
                context.branchPath(context.currentBranch(), "/working-copy/models/" + ScenarioContext.enc(modelId)), ModelSnapshotDto.class);
        assertEquals(count, snapshot.getRoots().size(), "Root count mismatch in model " + modelId);
    }

    @Then("node $nodeAlias has properties: $expectedTable")
    public void assertNodeProperties(String nodeAlias, ExamplesTable expectedTable) {
        assertNodePropertiesOnBranch(nodeAlias, context.currentBranch(), expectedTable);
    }

    @Then(value = "node $nodeAlias on branch $branchAlias has properties: $expectedTable", priority = 10)
    public void assertNodePropertiesOnBranch(String nodeAlias, String branchAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String branch = context.resolveBranch(branchAlias);
        final NodeDetailsDto details = context.nodeDetails(branch, ref.modelId(), ref.nodeId());
        assertPropertiesMatch(details, expectedTable);
    }

    @Then(value = "node $nodeAlias in commit $commitAlias has properties: $expectedTable", priority = 10)
    public void assertNodePropertiesInCommit(String nodeAlias, String commitAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String commitId = context.resolveCommitId(commitAlias);
        final NodeDetailsDto details = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(ref.modelId()) + "/nodes/" + ScenarioContext.enc(ref.nodeId()),
                NodeDetailsDto.class);
        assertPropertiesMatch(details, expectedTable);
    }

    @Then("node $nodeAlias does not have property $propName")
    public void assertNodePropertyUnset(String nodeAlias, String propName) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(context.currentBranch(), ref.modelId(), ref.nodeId());
        assertPropertyUnset(details, propName);
    }

    @Then(value = "node $nodeAlias in commit $commitAlias does not have property $propName", priority = 10)
    public void assertNodePropertyUnsetInCommit(String nodeAlias, String commitAlias, String propName) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String commitId = context.resolveCommitId(commitAlias);
        final NodeDetailsDto details = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(ref.modelId()) + "/nodes/" + ScenarioContext.enc(ref.nodeId()),
                NodeDetailsDto.class);
        assertPropertyUnset(details, propName);
    }

    @Then("node $nodeAlias has concept $conceptName")
    public void assertNodeConcept(String nodeAlias, String conceptName) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(context.currentBranch(), ref.modelId(), ref.nodeId());
        assertTrue(ScenarioContext.matchesFeature(details.getConcept().getName(), conceptName),
                "Expected node " + nodeAlias + " to have concept '" + conceptName + "', but was '" + details.getConcept().getName() + "'");
    }

    private static void assertPropertyUnset(NodeDetailsDto details, String propName) {
        final var field = details.getProperties().stream()
                .filter(p -> ScenarioContext.matchesFeature(p.getFeature().getName(), propName))
                .findFirst();
        assertTrue(field.isEmpty() || field.get().getValue() == null,
                "Expected property '" + propName + "' to be absent or null on node " + details.getId()
                        + ", but was: " + (field.isPresent() ? field.get().getValue() : null));
    }

    @Then("node $nodeAlias has references: $expectedTable")
    public void assertNodeReferences(String nodeAlias, ExamplesTable expectedTable) {
        assertNodeReferencesOnBranch(nodeAlias, context.currentBranch(), expectedTable);
    }

    @Then(value = "node $nodeAlias on branch $branchAlias has references: $expectedTable", priority = 10)
    public void assertNodeReferencesOnBranch(String nodeAlias, String branchAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String branch = context.resolveBranch(branchAlias);
        final NodeDetailsDto details = context.nodeDetails(branch, ref.modelId(), ref.nodeId());
        for (final Map<String, String> row : expectedTable.getRows()) {
            final String refName = row.get("name");
            final String expectedTarget = row.get("target");
            final NodeRef expectedRef = context.resolveNode(expectedTarget);
            final var field = details.getReferences().stream()
                    .filter(r -> ScenarioContext.matchesFeature(r.getFeature().getName(), refName))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Reference '" + refName + "' missing on node " + details.getId()));
            assertNotNull(field.getTarget(), "Reference '" + refName + "' target is null");
            assertEquals(expectedRef.nodeId(), field.getTarget().getNode(), "Reference '" + refName + "' target node mismatch");
        }
    }

    @Then("node $nodeAlias has children: $expectedTable")
    public void assertNodeChildren(String nodeAlias, ExamplesTable expectedTable) {
        assertNodeChildrenOnBranch(nodeAlias, context.currentBranch(), expectedTable);
    }

    @Then(value = "node $nodeAlias on branch $branchAlias has children: $expectedTable", priority = 10)
    public void assertNodeChildrenOnBranch(String nodeAlias, String branchAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String branch = context.resolveBranch(branchAlias);
        final RootDto root = context.getJson(
                context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(ref.modelId()) + "/roots/" + ScenarioContext.enc(ref.nodeId())),
                RootDto.class);
        assertChildrenMatch(root.getTree(), expectedTable);
    }

    @Then("root $rootAlias has folder \"$folder\"")
    public void assertRootFolder(String rootAlias, String folder) {
        assertRootFolderOnBranch(rootAlias, context.currentBranch(), folder);
    }

    @Then(value = "root $rootAlias on branch $branchAlias has folder \"$folder\"", priority = 10)
    public void assertRootFolderOnBranch(String rootAlias, String branchAlias, String folder) {
        final NodeRef ref = context.resolveNode(rootAlias);
        final String branch = context.resolveBranch(branchAlias);
        final RootDto root = context.getJson(
                context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(ref.modelId()) + "/roots/" + ScenarioContext.enc(ref.nodeId())),
                RootDto.class);
        assertEquals(folder, root.getFolder());
    }

    @Then(value = "root $rootAlias in commit $commitAlias has folder \"$folder\"", priority = 10)
    public void assertRootFolderInCommit(String rootAlias, String commitAlias, String folder) {
        final NodeRef ref = context.resolveNode(rootAlias);
        final String commitId = context.resolveCommitId(commitAlias);
        final RootDto root = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(ref.modelId()) + "/roots/" + ScenarioContext.enc(ref.nodeId()),
                RootDto.class);
        assertEquals(folder, root.getFolder());
    }

    @Then("root nodes match: $expectedTable")
    public void assertWorkingRootNodesMatch(ExamplesTable expectedTable) {
        assertWorkingRootNodesInModelMatch("default", expectedTable);
    }

    @Then("root nodes include: $expectedTable")
    public void assertWorkingRootNodesInclude(ExamplesTable expectedTable) {
        assertWorkingRootNodesInModelInclude("default", expectedTable);
    }

    @Then(value = "root nodes in model $modelRef match: $expectedTable", priority = 10)
    public void assertWorkingRootNodesInModelMatch(String modelRef, ExamplesTable expectedTable) {
        final List<RootSummaryDto> roots = fetchWorkingRoots(modelRef, context.currentBranch());
        TableAssertions.assertMatches(expectedTable, roots, this::rootCellMatches, "Working copy root nodes");
    }

    @Then(value = "root nodes in model $modelRef include: $expectedTable", priority = 10)
    public void assertWorkingRootNodesInModelInclude(String modelRef, ExamplesTable expectedTable) {
        final List<RootSummaryDto> roots = fetchWorkingRoots(modelRef, context.currentBranch());
        TableAssertions.assertIncludes(expectedTable, roots, this::rootCellMatches, "Working copy root nodes");
    }

    @Then(value = "root nodes in model $modelRef on branch $branchAlias match: $expectedTable", priority = 20)
    public void assertBranchRootNodesMatch(String modelRef, String branchAlias, ExamplesTable expectedTable) {
        final String modelId = context.resolveModelId(modelRef);
        final String branch = context.resolveBranch(branchAlias);
        final List<RootSummaryDto> roots = context.getJson(
                context.branchPath(branch, "/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250"),
                PageRootSummaryDto.class).getItems();
        TableAssertions.assertMatches(expectedTable, roots, this::rootCellMatches, "Branch head root nodes");
    }

    @Then(value = "root nodes in model $modelRef on branch $branchAlias include: $expectedTable", priority = 20)
    public void assertBranchRootNodesInclude(String modelRef, String branchAlias, ExamplesTable expectedTable) {
        final String modelId = context.resolveModelId(modelRef);
        final String branch = context.resolveBranch(branchAlias);
        final List<RootSummaryDto> roots = context.getJson(
                context.branchPath(branch, "/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250"),
                PageRootSummaryDto.class).getItems();
        TableAssertions.assertIncludes(expectedTable, roots, this::rootCellMatches, "Branch head root nodes");
    }

    @Then(value = "root nodes in model $modelRef in commit $commitAlias match: $expectedTable", priority = 20)
    public void assertCommitRootNodesMatch(String modelRef, String commitAlias, ExamplesTable expectedTable) {
        final List<RootSummaryDto> roots = fetchCommitRoots(modelRef, commitAlias);
        TableAssertions.assertMatches(expectedTable, roots, this::rootCellMatches, "Commit root nodes");
    }

    @Then(value = "root nodes in model $modelRef in commit $commitAlias include: $expectedTable", priority = 20)
    public void assertCommitRootNodesInclude(String modelRef, String commitAlias, ExamplesTable expectedTable) {
        final List<RootSummaryDto> roots = fetchCommitRoots(modelRef, commitAlias);
        TableAssertions.assertIncludes(expectedTable, roots, this::rootCellMatches, "Commit root nodes");
    }

    @Then("properties of node $nodeAlias match: $expectedTable")
    public void assertExactNodeProperties(String nodeAlias, ExamplesTable expectedTable) {
        assertExactNodePropertiesOnBranch(nodeAlias, context.currentBranch(), expectedTable);
    }

    @Then(value = "properties of node $nodeAlias on branch $branchAlias match: $expectedTable", priority = 10)
    public void assertExactNodePropertiesOnBranch(String nodeAlias, String branchAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(context.resolveBranch(branchAlias), ref.modelId(), ref.nodeId());
        TableAssertions.assertMatches(expectedTable, details.getProperties(), this::propertyCellMatches, "Node properties");
    }

    @Then(value = "properties of node $nodeAlias in commit $commitAlias match: $expectedTable", priority = 10)
    public void assertExactNodePropertiesInCommit(String nodeAlias, String commitAlias, ExamplesTable expectedTable) {
        final NodeRef ref = context.resolveNode(nodeAlias);
        final String commitId = context.resolveCommitId(commitAlias);
        final NodeDetailsDto details = context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(ref.modelId()) + "/nodes/" + ScenarioContext.enc(ref.nodeId()),
                NodeDetailsDto.class);
        TableAssertions.assertMatches(expectedTable, details.getProperties(), this::propertyCellMatches, "Commit node properties");
    }

    private List<RootSummaryDto> fetchWorkingRoots(String modelRef, String branchAlias) {
        final String modelId = context.resolveModelId(modelRef);
        final String branch = context.resolveBranch(branchAlias);
        return context.getJson(
                context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250"),
                PageRootSummaryDto.class).getItems();
    }

    private List<RootSummaryDto> fetchCommitRoots(String modelRef, String commitAlias) {
        final String modelId = context.resolveModelId(modelRef);
        final String commitId = context.resolveCommitId(commitAlias);
        return context.getJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/commits/" + ScenarioContext.enc(commitId)
                        + "/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250",
                PageRootSummaryDto.class).getItems();
    }

    private boolean rootCellMatches(RootSummaryDto root, Map.Entry<String, String> cell) {
        return switch (cell.getKey()) {
            case "id" -> TableAssertions.cellEquals(root.getId(), context.resolveNode(cell.getValue()).nodeId(), context);
            case "folder" -> TableAssertions.cellEquals(root.getFolder(), cell.getValue(), context);
            case "label" -> TableAssertions.cellEquals(root.getLabel(), cell.getValue(), context);
            case "concept" -> ScenarioContext.matchesFeature(root.getConcept(), cell.getValue());
            default -> throw new IllegalArgumentException("Unsupported root node column: " + cell.getKey());
        };
    }

    private boolean propertyCellMatches(PropertyFieldDto prop, Map.Entry<String, String> cell) {
        return switch (cell.getKey()) {
            case "name" -> ScenarioContext.matchesFeature(prop.getFeature().getName(), cell.getValue());
            case "id" -> TableAssertions.cellEquals(prop.getFeature().getId(), cell.getValue(), context);
            case "value" -> TableAssertions.cellEquals(prop.getValue(), cell.getValue(), context);
            default -> throw new IllegalArgumentException("Unsupported property column: " + cell.getKey());
        };
    }

    private static void assertPropertiesMatch(NodeDetailsDto details, ExamplesTable expectedTable) {
        for (final Map<String, String> row : expectedTable.getRows()) {
            final String propName = row.get("name");
            final String expectedVal = row.get("value");
            final var prop = details.getProperties().stream()
                    .filter(p -> ScenarioContext.matchesFeature(p.getFeature().getName(), propName))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Property '" + propName + "' missing on node " + details.getId()));
            assertEquals(expectedVal, prop.getValue(), "Property '" + propName + "' mismatch");
        }
    }

    private static void assertChildrenMatch(NodeDto parent, ExamplesTable expectedTable) {
        final var children = parent.getChildren();
        for (final Map<String, String> row : expectedTable.getRows()) {
            final String role = row.get("role");
            final String concept = row.get("concept");
            final String name = row.get("name");
            final boolean found = children.stream().anyMatch(child ->
                    ScenarioContext.matchesFeature(child.getRole().getName(), role)
                            && ScenarioContext.matchesFeature(child.getNode().getConcept().getName(), concept)
                            && (name == null || name.isBlank() || child.getNode().getProperties().stream()
                                    .anyMatch(p -> ScenarioContext.matchesFeature(p.getFeature().getName(), "name") && name.equals(p.getValue()))));
            assertTrue(found, "Child matching (role=" + role + ", concept=" + concept + ", name=" + name + ") not found under " + parent.getId());
        }
    }
}
