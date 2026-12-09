package org.mps.server.rest.controller;

import java.util.List;

import org.mps.server.rest.api.RepositoriesApi;
import org.mps.server.rest.dto.BranchDto;
import org.mps.server.rest.dto.CreateRepositoryRequestDto;
import org.mps.server.rest.dto.DeleteBranchResponseDto;
import org.mps.server.rest.dto.ForkRequestDto;
import org.mps.server.rest.dto.MergeNodeDto;
import org.mps.server.rest.dto.RepositoryDto;
import org.mps.server.service.RepositoryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class RepositoryController implements RepositoriesApi {
    private final RepositoryService repositories;

    public RepositoryController(RepositoryService repositories) {
        this.repositories = repositories;
    }

    @Override
    public ResponseEntity<List<RepositoryDto>> listRepositories() {
        return ResponseEntity.ok(repositories.listRepositories());
    }

    @Override
    public ResponseEntity<RepositoryDto> createRepository(CreateRepositoryRequestDto request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(repositories.createRepository(request.getName(), request.getModel()));
    }

    @Override
    public ResponseEntity<List<BranchDto>> listBranches(String repo) {
        return ResponseEntity.ok(repositories.listBranches(repo));
    }

    @Override
    public ResponseEntity<BranchDto> forkBranch(String repo, ForkRequestDto forkRequestDto) {
        return ResponseEntity.ok(repositories.forkBranch(repo, forkRequestDto));
    }

    @Override
    public ResponseEntity<DeleteBranchResponseDto> deleteBranch(String repo, String branch, String head, String discard, String epoch, Long revision) {
        repositories.deleteBranch(repo, branch, head, discard, epoch, revision);
        return ResponseEntity.ok(new DeleteBranchResponseDto(true));
    }

    @Override
    public ResponseEntity<List<MergeNodeDto>> legacyMergeDetails(String repo, String root, String before, String after, String target) {
        return ResponseEntity.ok(repositories.mergeDetails(repo, null, root, before, after, target));
    }

    @Override
    public ResponseEntity<List<MergeNodeDto>> mergeDetails(String repo, String model, String root, String before, String after, String target) {
        return ResponseEntity.ok(repositories.mergeDetails(repo, model, root, before, after, target));
    }
}
