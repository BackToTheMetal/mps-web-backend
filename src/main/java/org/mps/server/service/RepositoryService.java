package org.mps.server.service;

import java.util.List;

import org.mps.server.rest.dto.BranchDto;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.ForkRequestDto;
import org.mps.server.rest.dto.MergeNodeDto;
import org.mps.server.rest.dto.PageCommitDto;
import org.mps.server.rest.dto.RepositoryDto;

public interface RepositoryService {
    record Provisioned(
            String repository,
            BranchDto branch) {
    }

    List<RepositoryDto> listRepositories();

    RepositoryDto createRepository(String name, String model);

    List<BranchDto> listBranches(String repo);

    BranchDto forkBranch(String repo, ForkRequestDto request);

    void deleteBranch(String repo, String branch, String head, String discard, String epoch, Long revision);

    PageCommitDto commitHistory(String repo, String branch, int offset, int limit);

    CommitDto getCommit(String repo, String commit);

    List<MergeNodeDto> mergeDetails(String repo, String model, String root, String before, String after, String target);

    Provisioned provision(String repositoryName, String modelName, String languageProviderId, boolean samples);
}
