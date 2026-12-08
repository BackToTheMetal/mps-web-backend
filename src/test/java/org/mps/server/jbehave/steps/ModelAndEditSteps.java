package org.mps.server.jbehave.steps;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jbehave.core.annotations.Given;
import org.jbehave.core.annotations.When;
import org.jbehave.core.model.ExamplesTable;
import org.mps.server.jbehave.ScenarioContext;
import org.mps.server.jbehave.ScenarioContext.HttpOutcome;
import org.mps.server.jbehave.ScenarioContext.NodeRef;
import org.mps.server.jbehave.ScenarioContext.UserSession;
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
 * JBehave steps for working-copy model inspection, model creation/imports, and dynamic AST editing.
 */
public final class ModelAndEditSteps {
    private final ScenarioContext context;

    public ModelAndEditSteps(ScenarioContext context) {
        this.context = context;
    }

    @Given("user $user inspects working copy snapshot")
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

    @Given("root $rootAlias is the $index-th root in model $modelRef")
    public void captureNthRoot(String rootAlias, int oneBasedIndex, String modelRef) {
        final String modelId = context.resolveModelId(modelRef);
        final ModelSnapshotDto snapshot = context.getJson(context.branchPath(context.currentBranch(), "/working-copy/models/" + ScenarioContext.enc(modelId)),
                ModelSnapshotDto.class);
        final int zeroBased = oneBasedIndex - 1;
        assertTrue(zeroBased >= 0 && zeroBased < snapshot.getRoots().size(),
                "Root index " + oneBasedIndex + " out of range (total roots: " + snapshot.getRoots().size() + ")");
        context.registerNodeAlias(rootAlias, modelId, snapshot.getRoots().get(zeroBased).getTree().getId());
    }

    @Given("root $rootAlias is added to model $modelRef")
    public void addDefaultRootGiven(String rootAlias, String modelRef) {
        final FeatureDto concept = context.resolveDefaultRootConcept();
        addRootByConcept(context.activeUser(), concept, modelRef, "", rootAlias);
    }

    @Given(value = "root $rootAlias of concept $conceptName is added to model $modelRef", priority = 10)
    public void addConceptRootGiven(String rootAlias, String conceptName, String modelRef) {
        addRoot(context.activeUser(), conceptName, modelRef, "", rootAlias);
    }

    @Given("child $nodeAlias of concept $conceptName is added in role $roleName under $parentAlias")
    public void addChildGiven(String nodeAlias, String conceptName, String roleName, String parentAlias) {
        addChild(context.activeUser(), conceptName, roleName, parentAlias, null, nodeAlias);
    }

    @When("user $user creates model $modelName in module $moduleName")
    public void createModel(String user, String modelName, String moduleName) {
        createModelWithAliasAndLanguages(user, modelName, moduleName, modelName, Map.of());
    }

    @When(value = "user $user creates model $modelName in module $moduleName as $modelAlias", priority = 10)
    public void createModelWithAlias(String user, String modelName, String moduleName, String modelAlias) {
        createModelWithAliasAndLanguages(user, modelName, moduleName, modelAlias, Map.of());
    }

    @When(value = "user $user creates model $modelName in module $moduleName with languages: $languagesTable", priority = 10)
    public void createModelWithLanguages(String user, String modelName, String moduleName, ExamplesTable languagesTable) {
        final var langs = new LinkedHashMap<String, Integer>();
        for (final Map<String, String> row : languagesTable.getRows()) {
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

    @When("user $user sets imports on model $modelRef to: $importsTable")
    public void setImports(String user, String modelRef, ExamplesTable importsTable) {
        final UserSession session = context.requireSession(user);
        final String modelId = context.resolveModelId(modelRef);
        final List<String> imports = importsTable.getRows().stream()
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

    @When("user $user resolves target choices for node $nodeAlias reference $refName matching \"$query\"")
    public void resolveTargetChoices(String user, String nodeAlias, String refName, String query) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final String branch = context.requireSession(user).branch();
        final NodeDetailsDto details = context.nodeDetails(branch, node.modelId(), node.nodeId());
        final FeatureDto ref = context.resolveReferenceFeature(details, refName);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(node.modelId())
                + "/nodes/" + ScenarioContext.enc(node.nodeId()) + "/targets?ref=" + ScenarioContext.enc(ref.getId())
                + "&q=" + ScenarioContext.enc(query)));
    }

    @When("user $user adds child concept $conceptName in role $roleName under node $parentAlias in model $modelRef as $nodeAlias")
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

    @When("user $user adds root concept $conceptName in model $modelRef in folder \"$folder\" as $rootAlias")
    public void addRoot(String user, String conceptName, String modelRef, String folder, String rootAlias) {
        final FeatureDto concept = context.resolveRootConcept(conceptName);
        addRootByConcept(user, concept, modelRef, folder, rootAlias);
    }

    private void addRootByConcept(String user, FeatureDto concept, String modelRef, String folder, String rootAlias) {
        final String modelId = context.resolveModelId(modelRef);
        final String newId = context.nextNodeId();
        final var tree = new NodeDto(concept, List.of(), List.of(), List.of()).id(newId);
        final var edit = new EditDto(EditKindDto.ADD)
                .node(newId)
                .folder(folder)
                .tree(tree);
        executeEdit(user, modelId, List.of(edit), false, () -> context.registerNodeAlias(rootAlias, modelId, newId));
    }

    @When("user $user lists root nodes in model $modelRef")
    public void listRootNodes(String user, String modelRef) {
        final String branch = context.requireSession(user).branch();
        final String modelId = context.resolveModelId(modelRef);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(modelId) + "/roots?offset=0&limit=250"));
    }

    @When("user $user lists properties of node $nodeAlias")
    public void listProperties(String user, String nodeAlias) {
        final String branch = context.requireSession(user).branch();
        final NodeRef node = context.resolveNode(nodeAlias);
        context.get(context.branchPath(branch, "/working-copy/models/" + ScenarioContext.enc(node.modelId())
                + "/nodes/" + ScenarioContext.enc(node.nodeId())));
    }

    @When("user $user sets property $propName on node $nodeAlias to \"$value\"")
    public void setProperty(String user, String propName, String nodeAlias, String value) {
        setPropertyInternal(user, propName, nodeAlias, value, false);
    }

    @When(value = "user $user sets property $propName on node $nodeAlias to \"$value\" with rebase", priority = 10)
    public void setPropertyWithRebase(String user, String propName, String nodeAlias, String value) {
        setPropertyInternal(user, propName, nodeAlias, value, true);
    }

    @When("user $user sets properties on node $nodeAlias: $propertiesTable")
    public void setProperties(String user, String nodeAlias, ExamplesTable propertiesTable) {
        setPropertiesInternal(user, nodeAlias, propertiesTable, false);
    }

    @When(value = "user $user sets properties on node $nodeAlias with rebase: $propertiesTable", priority = 10)
    public void setPropertiesWithRebase(String user, String nodeAlias, ExamplesTable propertiesTable) {
        setPropertiesInternal(user, nodeAlias, propertiesTable, true);
    }

    private void setPropertiesInternal(String user, String nodeAlias, ExamplesTable propertiesTable, boolean allowRebase) {
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(session.branch(), node.modelId(), node.nodeId());
        final var edits = propertiesTable.getRows().stream().map(row -> {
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

    @When("user $user sets reference $refName on node $nodeAlias to $targetAlias")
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

    @When("user $user moves node $nodeAlias under parent $parentAlias in role $roleName")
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

    @When("user $user moves node $nodeAlias as root in folder \"$folder\"")
    public void moveAsRoot(String user, String nodeAlias, String folder) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final var edit = new EditDto(EditKindDto.MOVE).node(node.nodeId()).folder(folder);
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user $user moves root $rootAlias to folder \"$folder\"")
    public void moveRootFolder(String user, String rootAlias, String folder) {
        moveRootFolderInternal(user, rootAlias, folder, false);
    }

    @When(value = "user $user moves root $rootAlias to folder \"$folder\" with rebase", priority = 10)
    public void moveRootFolderWithRebase(String user, String rootAlias, String folder) {
        moveRootFolderInternal(user, rootAlias, folder, true);
    }

    private void moveRootFolderInternal(String user, String rootAlias, String folder, boolean allowRebase) {
        final NodeRef root = context.resolveNode(rootAlias);
        final var edit = new EditDto(EditKindDto.FOLDER).node(root.nodeId()).folder(folder);
        executeEdit(user, root.modelId(), List.of(edit), allowRebase, null);
    }

    @When("user $user deletes node $nodeAlias")
    public void deleteNode(String user, String nodeAlias) {
        final NodeRef node = context.resolveNode(nodeAlias);
        final var edit = new EditDto(EditKindDto.REMOVE).node(node.nodeId());
        executeEdit(user, node.modelId(), List.of(edit), false, null);
    }

    @When("user $user submits batch of edits with allowRebase=$rebase: $editTable")
    public void submitBatch(String user, boolean allowRebase, ExamplesTable editTable) {
        final UserSession session = context.requireSession(user);
        final var items = new ArrayList<ModelEditDto>();
        for (final Map<String, String> row : editTable.getRows()) {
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

    @When("user $user retries the last batch with the same batch ID")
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

    @When("user $user reuses the last batch ID with a different folder \"$folder\" on node $nodeAlias")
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
