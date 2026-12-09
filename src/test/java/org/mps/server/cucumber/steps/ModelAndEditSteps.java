package org.mps.server.cucumber.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.cucumber.datatable.DataTable;
import io.cucumber.java.ParameterType;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.When;
import org.mps.server.cucumber.ScenarioContext;
import org.mps.server.cucumber.ScenarioContext.HttpOutcome;
import org.mps.server.cucumber.ScenarioContext.NodeRef;
import org.mps.server.cucumber.ScenarioContext.UserSession;
import org.mps.server.cucumber.TableAssertions;
import org.mps.server.rest.dto.BatchRequestDto;
import org.mps.server.rest.dto.ContainmentDto;
import org.mps.server.rest.dto.EditDto;
import org.mps.server.rest.dto.EditKindDto;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.ImportsRequestDto;
import org.mps.server.rest.dto.ModelEditDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NewModelRequestDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.NodeDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectEditsRequestDto;
import org.mps.server.rest.dto.ProjectSnapshotDto;
import org.mps.server.rest.dto.TargetDto;

/**
 * Steps for working-copy model inspection, model creation and imports, and dynamic AST editing.
 */
public final class ModelAndEditSteps {
    private final ScenarioContext context;

    public ModelAndEditSteps(ScenarioContext context) {
        this.context = context;
    }

    @ParameterType("(?i:true|false)")
    public boolean booleanValue(String value) {
        return Boolean.parseBoolean(value);
    }

    @Given("user {word} inspects working copy snapshot")
    public void inspectSnapshot(String user) {
        final String branch = context.currentBranch();
        final ProjectSnapshotDto snapshot = context.getJson(context.branchPath(branch, "/working-copy/repository-snapshot"),
                ProjectSnapshotDto.class);
        context.session(user).updateState(branch, snapshot.getState());
        if (!snapshot.getModels().isEmpty()) {
            final ModelSnapshotDto first = snapshot.getModels().getFirst();
            context.setDefaultModelId(first.getModel().getId());
            context.registerModelAlias("default", first.getModel());
            context.registerModelAlias(first.getModel().getName(), first.getModel());
        }
    }

    @Given("root {word} is the {int}-th root in model {word}")
    public void captureNthRoot(String rootAlias, int oneBasedIndex, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final ModelSnapshotDto snapshot = context.getJson(context.branchPath(context.currentBranch(), "/working-copy/models/" + ScenarioContext.enc(modelId)),
                ModelSnapshotDto.class);
        final int zeroBased = oneBasedIndex - 1;
        assertTrue(zeroBased >= 0 && zeroBased < snapshot.getRoots().size(),
                "Root index " + oneBasedIndex + " out of range (total roots: " + snapshot.getRoots().size() + ")");
        context.registerNodeAlias(rootAlias, modelId, snapshot.getRoots().get(zeroBased).getTree().getId());
    }

    @Given("root {word} is added to model {word}")
    public void addDefaultRootGiven(String rootAlias, String modelRef) {
        final String user = context.activeUser();
        final UserSession session = context.requireSession(user);
        final ModelInfoDto model = context.workingModel(session.branch(), modelRef);
        final FeatureDto concept = context.resolveDefaultRootConcept(model);
        addRootByConcept(user, concept, model.getId(), "", rootAlias);
        ScenarioContext.assertStatus(200, context.lastOutcome());
    }

    @Given("root {word} of concept {word} is added to model {word}")
    public void addConceptRootGiven(String rootAlias, String conceptName, String modelRef) {
        addRoot(context.activeUser(), conceptName, modelRef, "", rootAlias);
    }

    @Given("child {word} of concept {word} is added in role {word} under {word}")
    public void addChildGiven(String nodeAlias, String conceptName, String roleName, String parentAlias) {
        addChild(context.activeUser(), conceptName, roleName, parentAlias, null, nodeAlias);
    }

    @When("user {word} creates model {word} in module {word}")
    public void createModel(String user, String modelName, String moduleName) {
        createModelWithAliasAndLanguages(user, modelName, moduleName, modelName, Map.of());
    }

    @When("user {word} creates model {word} in module {word} as {word}")
    public void createModelWithAlias(String user, String modelName, String moduleName, String modelAlias) {
        createModelWithAliasAndLanguages(user, modelName, moduleName, modelAlias, Map.of());
    }

    @When("user {word} creates model {word} in module {word} with languages:")
    public void createModelWithLanguages(String user, String modelName, String moduleName, DataTable languagesTable) {
        final var langs = new LinkedHashMap<String, Integer>();
        for (final Map<String, String> row : TableAssertions.rows(languagesTable)) {
            langs.put(row.get("provider"), Integer.parseInt(row.get("version")));
        }
        createModelWithAliasAndLanguages(user, modelName, moduleName, modelName, langs);
    }

    private void createModelWithAliasAndLanguages(String user, String modelName, String moduleName, String alias, Map<String, Integer> languages) {
        final UserSession session = context.requireSession(user);
        final var request = new NewModelRequestDto(UUID.randomUUID().toString(), session.epoch(), session.revision(), session.head(), modelName)
                .module(moduleName)
                .languages(languages);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/models"), request);
        if (outcome.status() == 200) {
            final ProjectBatchDto batch = ScenarioContext.readJson(outcome.body(), ProjectBatchDto.class);
            session.updateState(session.branch(), batch.getState());
            if (!batch.getModels().isEmpty()) {
                final ModelInfoDto created = batch.getModels().getFirst();
                context.registerModelAlias(alias, created);
                context.registerModelAlias(created.getName(), created);
            }
        }
    }

    @When("user {word} sets imports on model {word} to:")
    public void setImports(String user, String modelRef, DataTable importsTable) {
        final UserSession session = context.requireSession(user);
        final String modelId = context.resolveModelId(modelRef);
        final List<String> imports = TableAssertions.rows(importsTable).stream()
                .map(row -> context.resolveModelId(row.get("model")))
                .toList();
        final var request = new ImportsRequestDto(UUID.randomUUID().toString(), session.epoch(), session.revision(), session.head(), imports);
        final HttpOutcome outcome = context.putJson(context.branchPath(session.branch(), "/working-copy/models/" + ScenarioContext.enc(modelId) + "/imports"),
                request);
        if (outcome.status() == 200) {
            final ProjectBatchDto batch = ScenarioContext.readJson(outcome.body(), ProjectBatchDto.class);
            session.updateState(session.branch(), batch.getState());
        }
    }

    @When("user {word} resolves target choices for node {word} reference {word} matching {string}")
    public void resolveTargetChoices(String user, String nodeAlias, String refName, String query) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final String branch = context.requireSession(user).branch();
        final NodeDetailsDto details = context.nodeDetails(branch, node.modelId(), node.nodeId());
        final FeatureDto ref = context.resolveReferenceFeature(details, refName);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(node.modelId())
                + "/nodes/" + ScenarioContext.enc(node.nodeId()) + "/targets?ref=" + ScenarioContext.enc(ref.getId())
                + "&q=" + ScenarioContext.enc(query)));
    }

    @When("user {word} adds child concept {word} in role {word} under node {word} in model {word} as {word}")
    public void addChild(String user, String conceptName, String roleName, String parentAlias, String modelRef, String nodeAlias) {
        final UserSession session = context.requireSession(user);
        final NodeRef parent = context.resolveNode(parentAlias);
        final String modelId = modelRef == null || modelRef.isBlank() ? parent.modelId() : context.resolveModelId(modelRef);
        final NodeDetailsDto parentDetails = context.nodeDetails(session.branch(), modelId, parent.nodeId());
        final ContainmentDto containment = context.resolveContainment(parentDetails, roleName);
        final FeatureDto concept = context.resolveChildConcept(containment, conceptName);
        final String newId = context.nextNodeId();
        final var tree = new NodeDto(concept, List.of(), List.of(), List.of()).id(newId);
        final var edit = new EditDto(EditKindDto.ADD)
                .node(newId)
                .parent(parent.nodeId())
                .feature(containment.getRole())
                .tree(tree);
        executeEdit(user, modelId, List.of(edit), false, () -> context.registerNodeAlias(nodeAlias, modelId, newId));
    }

    @When("user {word} adds root concept {word} in model {word} in folder {string} as {word}")
    public void addRoot(String user, String conceptName, String modelRef, String folder, String rootAlias) {
        final FeatureDto concept = context.resolveRootConcept(conceptName);
        addRootByConcept(user, concept, context.resolveModelId(modelRef), folder, rootAlias);
    }

    private void addRootByConcept(String user, FeatureDto concept, String modelId, String folder, String rootAlias) {
        final String newId = context.nextNodeId();
        final var tree = new NodeDto(concept, List.of(), List.of(), List.of()).id(newId);
        final var edit = new EditDto(EditKindDto.ADD)
                .node(newId)
                .folder(folder)
                .tree(tree);
        executeEdit(user, modelId, List.of(edit), false, () -> context.registerNodeAlias(rootAlias, modelId, newId));
    }

    @When("user {word} lists root nodes in model {word}")
    public void listRootNodes(String user, String modelRef) {
        final String branch = context.requireSession(user).branch();
        final String modelId = context.resolveModelId(modelRef);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250"));
    }

    @When("user {word} lists properties of node {word}")
    public void listProperties(String user, String nodeAlias) {
        final String branch = context.requireSession(user).branch();
        final NodeRef node = context.resolveNode(nodeAlias);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(node.modelId())
                + "/nodes/" + ScenarioContext.enc(node.nodeId())));
    }

    @When("user {word} sets property {word} on node {word} to {string}")
    public void setProperty(String user, String propName, String nodeAlias, String value) {
        setPropertyInternal(user, propName, nodeAlias, value, false);
    }

    @When("user {word} sets property {word} on node {word} to {string} with rebase")
    public void setPropertyWithRebase(String user, String propName, String nodeAlias, String value) {
        setPropertyInternal(user, propName, nodeAlias, value, true);
    }

    @When("user {word} sets properties on node {word}:")
    public void setProperties(String user, String nodeAlias, DataTable propertiesTable) {
        setPropertiesInternal(user, nodeAlias, propertiesTable, false);
    }

    @When("user {word} sets properties on node {word} with rebase:")
    public void setPropertiesWithRebase(String user, String nodeAlias, DataTable propertiesTable) {
        setPropertiesInternal(user, nodeAlias, propertiesTable, true);
    }

    private void setPropertiesInternal(String user, String nodeAlias, DataTable propertiesTable, boolean allowRebase) {
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(session.branch(), node.modelId(), node.nodeId());
        final var edits = TableAssertions.rows(propertiesTable).stream().map(row -> {
            final FeatureDto feature = context.resolvePropertyFeature(details, row.get("name"));
            return new EditDto(EditKindDto.PROPERTY).node(node.nodeId()).feature(feature).value(row.get("value"));
        }).toList();
        executeEdit(user, node.modelId(), edits, allowRebase, null);
    }

    private void setPropertyInternal(String user, String propName, String nodeAlias, String value, boolean allowRebase) {
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(session.branch(), node.modelId(), node.nodeId());
        final FeatureDto feature = context.resolvePropertyFeature(details, propName);
        final var edit = new EditDto(EditKindDto.PROPERTY)
                .node(node.nodeId())
                .feature(feature)
                .value(value);
        executeEdit(user, node.modelId(), List.of(edit), allowRebase, null);
    }

    @When("user {word} sets reference {word} on node {word} to {word}")
    public void setReference(String user, String refName, String nodeAlias, String targetAlias) {
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeRef target = context.resolveNode(targetAlias);
        final NodeDetailsDto details = context.nodeDetails(session.branch(), node.modelId(), node.nodeId());
        final FeatureDto feature = context.resolveReferenceFeature(details, refName);
        final TargetDto targetDto = new TargetDto().node(target.nodeId());
        if (!node.modelId().equals(target.modelId())) {
            final List<ModelInfoDto> models = context.getList(context.branchPath(session.branch(), "/working-copy/models"),
                    new TypeReference<>() {});
            models.stream().filter(m -> target.modelId().equals(m.getId())).findFirst()
                    .ifPresent(m -> targetDto.model(m.getReference()));
        }
        final var edit = new EditDto(EditKindDto.REFERENCE)
                .node(node.nodeId())
                .feature(feature)
                .target(targetDto);
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user {word} moves node {word} under parent {word} in role {word}")
    public void moveUnderParent(String user, String nodeAlias, String parentAlias, String roleName) {
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeRef parent = context.resolveNode(parentAlias);
        final NodeDetailsDto parentDetails = context.nodeDetails(session.branch(), parent.modelId(), parent.nodeId());
        final ContainmentDto containment = context.resolveContainment(parentDetails, roleName);
        final var edit = new EditDto(EditKindDto.MOVE)
                .node(node.nodeId())
                .parent(parent.nodeId())
                .feature(containment.getRole());
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user {word} moves node {word} as root in folder {string}")
    public void moveAsRoot(String user, String nodeAlias, String folder) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final var edit = new EditDto(EditKindDto.MOVE).node(node.nodeId()).folder(folder);
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user {word} moves root {word} to folder {string}")
    public void moveRootFolder(String user, String rootAlias, String folder) {
        moveRootFolderInternal(user, rootAlias, folder, false);
    }

    @When("user {word} moves root {word} to folder {string} with rebase")
    public void moveRootFolderWithRebase(String user, String rootAlias, String folder) {
        moveRootFolderInternal(user, rootAlias, folder, true);
    }

    private void moveRootFolderInternal(String user, String rootAlias, String folder, boolean allowRebase) {
        final NodeRef root = context.resolveNode(rootAlias);
        final var edit = new EditDto(EditKindDto.FOLDER).node(root.nodeId()).folder(folder);
        executeEdit(user, root.modelId(), List.of(edit), allowRebase, null);
    }

    @When("user {word} deletes node {word}")
    public void deleteNode(String user, String nodeAlias) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final var edit = new EditDto(EditKindDto.REMOVE).node(node.nodeId());
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user {word} submits batch of edits with allowRebase={booleanValue}:")
    public void submitBatch(String user, boolean allowRebase, DataTable editTable) {
        final UserSession session = context.requireSession(user);
        final var items = new ArrayList<ModelEditDto>();
        for (final Map<String, String> row : TableAssertions.rows(editTable)) {
            final NodeRef targetNode = context.resolveNode(row.get("node"));
            final String modelId = row.containsKey("model") && !row.get("model").isBlank()
                    ? context.resolveModelId(row.get("model"))
                    : targetNode.modelId();
            final EditKindDto kind = EditKindDto.fromValue(row.get("kind"));
            final var edit = new EditDto(kind).node(targetNode.nodeId());
            switch (kind) {
                case FOLDER -> edit.folder(row.get("value"));
                case PROPERTY -> {
                    final NodeDetailsDto details = context.nodeDetails(session.branch(), modelId, targetNode.nodeId());
                    edit.feature(context.resolvePropertyFeature(details, row.get("feature")));
                    edit.value(row.get("value"));
                }
                case REMOVE -> {
                    // Only node ID required
                }
                default -> throw new IllegalArgumentException("Unsupported batch table edit kind: " + kind);
            }
            items.add(new ModelEditDto(modelId, edit));
        }
        final var request = new ProjectEditsRequestDto(UUID.randomUUID().toString(), session.epoch(), session.revision(), items)
                .head(session.head())
                .allowRebase(allowRebase);
        final HttpOutcome outcome = context.postJson(context.branchPath(session.branch(), "/working-copy/model-edits"), request);
        if (outcome.status() == 200) {
            final ProjectBatchDto batch = ScenarioContext.readJson(outcome.body(), ProjectBatchDto.class);
            session.updateState(session.branch(), batch.getState());
        }
    }

    @When("user {word} retries the last batch with the same batch ID")
    public void retryLastBatch(String user) {
        final UserSession session = context.requireSession(user);
        assertNotNull(session.lastBatchRequest(), "No prior batch recorded for user " + user);
        final HttpOutcome outcome = context.postJson(
                context.branchPath(session.branch(), "/working-copy/models/" + ScenarioContext.enc(session.lastBatchModel()) + "/edits"),
                session.lastBatchRequest());
        if (outcome.status() == 200 && session.lastBatchResult() != null) {
            final ProjectBatchDto replayed = ScenarioContext.readJson(outcome.body(), ProjectBatchDto.class);
            assertEquals(session.lastBatchResult(), replayed, "Idempotent retry should return identical batch response.");
        }
    }

    @When("user {word} reuses the last batch ID with a different folder {string} on node {word}")
    public void reuseBatchIdWithDifferentPayload(String user, String folder, String nodeAlias) {
        final UserSession session = context.requireSession(user);
        final BatchRequestDto previous = session.lastBatchRequest();
        assertNotNull(previous, "No prior batch recorded for user " + user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final var conflicted = new BatchRequestDto(previous.getId(), previous.getEpoch(), previous.getRevision(),
                List.of(new EditDto(EditKindDto.FOLDER).node(node.nodeId()).folder(folder)))
                .head(previous.getHead())
                .allowRebase(previous.getAllowRebase());
        context.postJson(context.branchPath(session.branch(), "/working-copy/models/" + ScenarioContext.enc(node.modelId()) + "/edits"),
                conflicted);
    }

    private void executeEdit(String user, String modelId, List<EditDto> edits, boolean allowRebase, Runnable onSuccess) {
        try {
            context.sendEdit(user, modelId, edits, allowRebase);
            if (onSuccess != null) {
                onSuccess.run();
            }
        } catch (ScenarioContext.LastRequestFailedException ignored) {
            // Outcome captured in ScenarioContext.lastOutcome() for subsequent status assertions.
        }
    }
}
