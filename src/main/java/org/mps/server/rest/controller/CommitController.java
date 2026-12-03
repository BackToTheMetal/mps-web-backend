package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.CommitsApi;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.service.ModelViewService;
import org.mps.server.service.RepositoryService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public final class CommitController implements CommitsApi {
    private final RepositoryService repositories;
    private final ModelViewService views;

    public CommitController(RepositoryService repositories, ModelViewService views) {
        this.repositories = repositories;
        this.views = views;
    }

    @Override
    public ResponseEntity<CommitDto> getCommit(String repo, String commit) {
        return ResponseEntity.ok(repositories.getCommit(repo, commit));
    }

    @Override
    public ResponseEntity<List<ModelInfoDto>> commitModels(String repo, String commit) {
        return ResponseEntity.ok(views.commitModels(repo, commit));
    }

    @Override
    public ResponseEntity<ModelSnapshotDto> commitModel(String repo, String commit, String model) {
        return ResponseEntity.ok(views.commitModel(repo, commit, model));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> legacyCommitRoots(String repo, String commit, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.commitRoots(repo, commit, null, offset, limit));
    }

    @Override
    public ResponseEntity<PageRootSummaryDto> commitRoots(String repo, String commit, String model, Integer offset, Integer limit) {
        return ResponseEntity.ok(views.commitRoots(repo, commit, model, offset, limit));
    }

    @Override
    public ResponseEntity<RootDto> legacyCommitRoot(String repo, String commit, String root) {
        return ResponseEntity.ok(views.commitRoot(repo, commit, null, root));
    }

    @Override
    public ResponseEntity<RootDto> commitRoot(String repo, String commit, String model, String root) {
        return ResponseEntity.ok(views.commitRoot(repo, commit, model, root));
    }

    @Override
    public ResponseEntity<NodeDetailsDto> legacyCommitNode(String repo, String commit, String node) {
        return ResponseEntity.ok(views.commitNode(repo, commit, null, node));
    }

    @Override
    public ResponseEntity<NodeDetailsDto> commitNode(String repo, String commit, String model, String node) {
        return ResponseEntity.ok(views.commitNode(repo, commit, model, node));
    }
}
