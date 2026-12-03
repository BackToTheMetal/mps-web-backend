package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.BranchesApi;
import org.mps.server.rest.dto.MergeRequestDto;
import org.mps.server.rest.dto.MergedDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PageCommitDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.UpgradePreviewDto;
import org.mps.server.rest.dto.UpgradeRequestDto;
import org.mps.server.rest.dto.UpgradeResultDto;
import org.mps.server.service.ModelViewService;
import org.mps.server.service.PublicationService;
import org.mps.server.service.RepositoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class BranchController implements BranchesApi {
    private final RepositoryService repositories;
    private final ModelViewService views;
    private final PublicationService publications;

    public BranchController(RepositoryService repositories, ModelViewService views, PublicationService publications) {
        this.repositories = repositories;
        this.views = views;
        this.publications = publications;
    }

    @Override
    public ResponseEntity<PageCommitDto> branchCommits(String repo, String branch, Integer offset, Integer limit) {
        return ResponseEntity.ok(repositories.commitHistory(repo, branch, offset, limit));
    }

    @Override
    public ResponseEntity<List<ModelInfoDto>> branchModels(String repo, String branch) {
        return ResponseEntity.ok(views.branchModels(repo, branch));
    }

    @Override
    public ResponseEntity<ModelSnapshotDto> branchModel(String repo, String branch, String model) {
        return ResponseEntity.ok(views.branchModel(repo, branch, model));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> legacyBranchRoots(String repo, String branch, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.branchRoots(repo, branch, null, offset, limit));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> branchRoots(String repo, String branch, String model, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.branchRoots(repo, branch, model, offset, limit));
    }

    @Override
    public ResponseEntity<RootDto> legacyBranchRoot(String repo, String branch, String root) {
        return ResponseEntity.ok(views.branchRoot(repo, branch, null, root));
    }

    @Override
    public ResponseEntity<RootDto> branchRoot(String repo, String branch, String model, String root) {
        return ResponseEntity.ok(views.branchRoot(repo, branch, model, root));
    }

    @Override
    public ResponseEntity<NodeDetailsDto> branchNode(String repo, String branch, String model, String node) {
        return ResponseEntity.ok(views.branchNode(repo, branch, model, node));
    }

    @Override
    public ResponseEntity<MergedDto> mergeBranch(String repo, String branch, MergeRequestDto mergeRequestDto) {
        return ResponseEntity.ok(publications.merge(repo, branch, mergeRequestDto));
    }

    @Override
    public ResponseEntity<UpgradePreviewDto> previewUpgrade(String repo, String branch, UpgradeRequestDto upgradeRequestDto) {
        return ResponseEntity.ok(publications.previewUpgrade(repo, branch, upgradeRequestDto));
    }

    @Override
    public ResponseEntity<UpgradeResultDto> applyUpgrade(String repo, String branch, UpgradeRequestDto upgradeRequestDto) {
        return ResponseEntity.ok(publications.applyUpgrade(repo, branch, upgradeRequestDto));
    }
}
