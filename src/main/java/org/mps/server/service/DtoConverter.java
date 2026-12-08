package org.mps.server.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.mps.server.model.AstNode;
import org.mps.server.model.AstRoot;
import org.mps.server.model.BranchInfo;
import org.mps.server.model.CommitInfo;
import org.mps.server.model.EditCommand;
import org.mps.server.model.EditKind;
import org.mps.server.model.Feature;
import org.mps.server.model.LanguageVersion;
import org.mps.server.model.MergeField;
import org.mps.server.model.MergeNode;
import org.mps.server.model.MergeReport;
import org.mps.server.model.ModelEdit;
import org.mps.server.model.ModelInfo;
import org.mps.server.model.PageResult;
import org.mps.server.model.ProjectBatch;
import org.mps.server.model.ProjectFeed;
import org.mps.server.model.PropertyValue;
import org.mps.server.model.RepositoryInfo;
import org.mps.server.model.RootKey;
import org.mps.server.model.RootSummary;
import org.mps.server.model.TargetRef;
import org.mps.server.model.WorkingCopyState;
import org.mps.server.rest.dto.AssociationDto;
import org.mps.server.rest.dto.BatchResultDto;
import org.mps.server.rest.dto.BranchDto;
import org.mps.server.rest.dto.ChildDto;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.EditDto;
import org.mps.server.rest.dto.EditKindDto;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.FeedDto;
import org.mps.server.rest.dto.LanguageVersionDto;
import org.mps.server.rest.dto.MergeChangeKindDto;
import org.mps.server.rest.dto.MergeConflictDto;
import org.mps.server.rest.dto.MergeFieldDto;
import org.mps.server.rest.dto.MergeFieldKindDto;
import org.mps.server.rest.dto.MergeModelChangeDto;
import org.mps.server.rest.dto.MergeNodeDto;
import org.mps.server.rest.dto.MergeNodeKindDto;
import org.mps.server.rest.dto.MergeReportDto;
import org.mps.server.rest.dto.MergeRootChangeDto;
import org.mps.server.rest.dto.MergeStatusDto;
import org.mps.server.rest.dto.ModelEditDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.NodeDto;
import org.mps.server.rest.dto.PageCommitDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.PropertyDto;
import org.mps.server.rest.dto.RepositoryDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.RootKeyDto;
import org.mps.server.rest.dto.RootSummaryDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.TargetDto;

final class DtoConverter {
    private DtoConverter() {
    }

    static RepositoryDto toDto(RepositoryInfo repo) {
        return new RepositoryDto(repo.id(), repo.name(), repo.defaultModelRef());
    }

    static BranchDto toDto(BranchInfo branch) {
        return new BranchDto(branch.id(), branch.name(), branch.head());
    }

    static CommitDto toDto(CommitInfo commit) {
        return new CommitDto(commit.id(), commit.message(), commit.time(), commit.edits(), commit.parents()).parent(commit.parent());
    }

    static PageCommitDto toCommitPageDto(PageResult<CommitInfo> page) {
        return new PageCommitDto(page.items().stream().map(DtoConverter::toDto).toList(), page.offset(), page.limit(), page.more());
    }

    static StateDto toDto(WorkingCopyState state) {
        return new StateDto(state.epoch(), state.revision(), state.head(), state.pendingEdits(), state.changedRoots(), state.busy());
    }

    static RootSummaryDto toDto(RootSummary summary) {
        return new RootSummaryDto(summary.id(), summary.folder(), summary.label(), summary.concept());
    }

    static PageRootSummaryDto toRootPageDto(PageResult<RootSummary> page) {
        return new PageRootSummaryDto(page.items().stream().map(DtoConverter::toDto).toList(), page.offset(), page.limit(), page.more());
    }

    static ModelInfoDto toDto(ModelInfo model) {
        final var languages = new TreeMap<String, LanguageVersionDto>();
        model.languages().forEach((k, v) -> languages.put(k, new LanguageVersionDto(v.version(), v.dependencies())));
        return new ModelInfoDto(model.id(), model.reference(), model.module(), model.name(), model.imports(), languages);
    }

    static FeatureDto toDto(Feature feature) {
        return feature == null ? null : new FeatureDto(feature.id()).name(feature.name());
    }

    static Feature fromDto(FeatureDto dto) {
        return dto == null ? null : new Feature(dto.getId(), dto.getName());
    }

    static TargetDto toDto(TargetRef target) {
        return target == null ? null : new TargetDto().model(target.model()).node(target.node()).hint(target.hint());
    }

    static TargetRef fromDto(TargetDto dto) {
        return dto == null ? null : new TargetRef(dto.getModel(), dto.getNode(), dto.getHint());
    }

    static NodeDto toDto(AstNode node) {
        final var props = node.properties().stream().map(p -> new PropertyDto(toDto(p.feature())).value(p.value())).toList();
        final var refs = node.references().stream().map(r -> new AssociationDto(toDto(r.feature())).target(toDto(r.target()))).toList();
        final var children = node.children().stream().map(c -> new ChildDto(toDto(c.role()), toDto(c.node()))).toList();
        return new NodeDto(toDto(node.concept()), props, refs, children).id(node.id());
    }

    static AstNode fromDto(NodeDto dto) {
        if (dto == null) {
            return null;
        }
        final var props = dto.getProperties() == null ? List.<PropertyValue>of()
                : dto.getProperties().stream().map(p -> new PropertyValue(fromDto(p.getFeature()), p.getValue())).toList();
        final var refs = dto.getReferences() == null ? List.<org.mps.server.model.Association>of()
                : dto.getReferences().stream().map(r -> new org.mps.server.model.Association(fromDto(r.getFeature()), fromDto(r.getTarget()))).toList();
        final var children = dto.getChildren() == null ? List.<org.mps.server.model.ChildNode>of()
                : dto.getChildren().stream().map(c -> new org.mps.server.model.ChildNode(fromDto(c.getRole()), fromDto(c.getNode()))).toList();
        return new AstNode(dto.getId(), fromDto(dto.getConcept()), props, refs, children);
    }

    static RootDto toDto(AstRoot root) {
        return new RootDto(root.folder(), toDto(root.tree()));
    }

    static EditDto toDto(EditCommand edit) {
        return new EditDto(EditKindDto.fromValue(edit.kind().wire())).node(edit.node()).parent(edit.parent()).feature(toDto(edit.feature()))
                .before(edit.before()).value(edit.value()).target(toDto(edit.target()))
                .tree(edit.tree() == null ? null : toDto(edit.tree())).folder(edit.folder());
    }

    static EditCommand fromDto(EditDto dto) {
        return new EditCommand(dto.getKind() == null ? null : EditKind.fromWire(dto.getKind().getValue()), dto.getNode(), dto.getParent(),
                fromDto(dto.getFeature()), dto.getBefore(), dto.getValue(), fromDto(dto.getTarget()),
                fromDto(dto.getTree()), dto.getFolder());
    }

    static ProjectBatchDto toDto(ProjectBatch batch) {
        final var changes = batch.changes().stream().map(e -> new ModelEditDto(e.model(), toDto(e.edit()))).toList();
        final var roots = batch.roots().stream().map(r -> new RootKeyDto(r.model(), r.node())).toList();
        final var models = batch.models().stream().map(DtoConverter::toDto).toList();
        return new ProjectBatchDto(toDto(batch.state()), changes, roots, models).id(batch.id());
    }

    static BatchResultDto toLegacyBatchDto(ProjectBatch batch, String modelId) {
        final var changes = batch.changes().stream().filter(e -> e.model().equals(modelId)).map(e -> toDto(e.edit())).toList();
        final var roots = batch.roots().stream().filter(r -> r.model().equals(modelId)).map(RootKey::node).toList();
        return new BatchResultDto(batch.id(), toDto(batch.state()), changes, roots);
    }

    static ProjectFeedDto toDto(ProjectFeed feed) {
        return new ProjectFeedDto(toDto(feed.state()), feed.batches().stream().map(DtoConverter::toDto).toList(), feed.reload());
    }

    static FeedDto toLegacyFeedDto(ProjectFeed feed, String modelId) {
        return new FeedDto(toDto(feed.state()), feed.batches().stream().map(b -> toLegacyBatchDto(b, modelId)).toList(), feed.reload());
    }

    static MergeReportDto toDto(MergeReport report) {
        if (report == null) {
            return null;
        }
        final boolean multi = report.models() != null && report.models().size() > 1;
        final var roots = report.roots().stream()
                .map(r -> new MergeRootChangeDto(toDto(r.root()))
                        .kind(r.kind() == null ? null : MergeChangeKindDto.fromValue(r.kind().wire()))
                        .model(multi ? r.model() : r.model()))
                .toList();
        final var conflicts = report.conflicts().stream().map(c -> new MergeConflictDto(c.message()).root(c.root()).node(c.node()).model(c.model())).toList();
        final var models = report.models().stream()
                .map(m -> new MergeModelChangeDto(m.model(), m.name(), MergeChangeKindDto.fromValue(m.kind().wire())))
                .toList();
        return new MergeReportDto(MergeStatusDto.fromValue(report.status().wire()), report.before(), report.after(), roots, conflicts)
                .target(report.target()).models(models.isEmpty() ? null : models);
    }

    static MergeNodeDto toDto(MergeNode node) {
        final var fields = node.fields().stream()
                .map(f -> new MergeFieldDto(MergeFieldKindDto.fromValue(f.kind().wire()), f.name())
                        .before(f.before()).target(f.target()).after(f.after()))
                .toList();
        return new MergeNodeDto(node.id(), node.label(), node.concept(), node.depth(), MergeNodeKindDto.fromValue(node.kind().wire()), fields);
    }
}
