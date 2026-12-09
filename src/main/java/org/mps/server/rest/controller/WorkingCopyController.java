package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.WorkingCopyApi;
import org.mps.server.rest.dto.BatchRequestDto;
import org.mps.server.rest.dto.BatchResultDto;
import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.DiscardRequestDto;
import org.mps.server.rest.dto.FeedDto;
import org.mps.server.rest.dto.ImportsRequestDto;
import org.mps.server.rest.dto.ModelBatchRequestDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NewModelRequestDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectEditsRequestDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.ProjectSnapshotDto;
import org.mps.server.rest.dto.PublishedDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.SnapshotDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.TargetChoiceDto;
import org.mps.server.service.ModelViewService;
import org.mps.server.service.PublicationService;
import org.mps.server.service.WorkingCopyService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class WorkingCopyController implements WorkingCopyApi {
    private final ModelViewService views;
    private final WorkingCopyService workingCopies;
    private final PublicationService publications;

    public WorkingCopyController(ModelViewService views, WorkingCopyService workingCopies, PublicationService publications) {
        this.views = views;
        this.workingCopies = workingCopies;
        this.publications = publications;
    }

    @Override
    public ResponseEntity<StateDto> workingCopyStatus(String repo, String branch) {
        return ResponseEntity.ok(views.workingCopyStatus(repo, branch));
    }

    @Override
    public ResponseEntity<SnapshotDto> legacyWorkingCopySnapshot(String repo, String branch) {
        return ResponseEntity.ok(views.workingCopySnapshot(repo, branch));
    }

    @Override
    public ResponseEntity<ProjectSnapshotDto> workingCopyProjectSnapshot(String repo, String branch) {
        return ResponseEntity.ok(views.workingCopyProjectSnapshot(repo, branch));
    }

    @Override
    public ResponseEntity<FeedDto> legacyWorkingCopyChanges(String repo, String branch, String epoch, Long since) {
        return ResponseEntity.ok(views.workingCopyChanges(repo, branch, epoch, since));
    }

    @Override
    public ResponseEntity<ProjectFeedDto> workingCopyProjectChanges(String repo, String branch, String epoch, Long since) {
        return ResponseEntity.ok(views.workingCopyProjectChanges(repo, branch, epoch, since));
    }

    @Override
    public ResponseEntity<List<ModelInfoDto>> workingCopyModels(String repo, String branch) {
        return ResponseEntity.ok(views.workingCopyModels(repo, branch));
    }

    @Override
    public ResponseEntity<ModelSnapshotDto> workingCopyModel(String repo, String branch, String model) {
        return ResponseEntity.ok(views.workingCopyModel(repo, branch, model));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> legacyWorkingCopyRoots(String repo, String branch, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.workingCopyRoots(repo, branch, null, offset, limit));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> workingCopyRoots(String repo, String branch, String model, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.workingCopyRoots(repo, branch, model, offset, limit));
    }

    @Override
    public ResponseEntity<RootDto> legacyWorkingCopyRoot(String repo, String branch, String root) {
        return ResponseEntity.ok(views.workingCopyRoot(repo, branch, null, root));
    }

    @Override
    public ResponseEntity<RootDto> workingCopyRoot(String repo, String branch, String model, String root) {
        return ResponseEntity.ok(views.workingCopyRoot(repo, branch, model, root));
    }

    @Override
    public ResponseEntity<NodeDetailsDto> legacyWorkingCopyNode(String repo, String branch, String node) {
        return ResponseEntity.ok(views.workingCopyNode(repo, branch, null, node));
    }

    @Override
    public ResponseEntity<NodeDetailsDto> workingCopyNode(String repo, String branch, String model, String node) {
        return ResponseEntity.ok(views.workingCopyNode(repo, branch, model, node));
    }

    @Override
    public ResponseEntity<List<TargetChoiceDto>> legacyWorkingCopyTargets(String repo, String branch, String node, String ref, String q) {
        return ResponseEntity.ok(views.workingCopyTargets(repo, branch, null, node, ref, q));
    }

    @Override
    public ResponseEntity<List<TargetChoiceDto>> workingCopyTargets(String repo, String branch, String model, String node, String ref, String q) {
        return ResponseEntity.ok(views.workingCopyTargets(repo, branch, model, node, ref, q));
    }

    @Override
    public ResponseEntity<ProjectBatchDto> createWorkingCopyModel(String repo, String branch, NewModelRequestDto newModelRequestDto) {
        return ResponseEntity.ok(workingCopies.createModel(repo, branch, newModelRequestDto));
    }

    @Override
    public ResponseEntity<ProjectBatchDto> updateWorkingCopyModelImports(String repo, String branch, String model, ImportsRequestDto importsRequestDto) {
        return ResponseEntity.ok(workingCopies.setImports(repo, branch, model, importsRequestDto));
    }

    @Override
    public ResponseEntity<BatchResultDto> legacyEditWorkingCopy(String repo, String branch, BatchRequestDto batchRequestDto) {
        return ResponseEntity.ok(workingCopies.legacyEdit(repo, branch, batchRequestDto));
    }

    @Override
    public ResponseEntity<ProjectBatchDto> editWorkingCopyModel(String repo, String branch, String model, ModelBatchRequestDto batchRequestDto) {
        return ResponseEntity.ok(workingCopies.editModel(repo, branch, model, batchRequestDto));
    }

    @Override
    public ResponseEntity<ProjectBatchDto> editWorkingCopyProject(String repo, String branch, ProjectEditsRequestDto projectEditsRequestDto) {
        return ResponseEntity.ok(workingCopies.editProject(repo, branch, projectEditsRequestDto));
    }

    @Override
    public ResponseEntity<PublishedDto> commitWorkingCopy(String repo, String branch, CommitRequestDto commitRequestDto) {
        return ResponseEntity.ok(publications.commit(repo, branch, commitRequestDto));
    }

    @Override
    public ResponseEntity<StateDto> discardWorkingCopy(String repo, String branch, DiscardRequestDto discardRequestDto) {
        return ResponseEntity.ok(workingCopies.discard(repo, branch, discardRequestDto));
    }
}
