package org.mps.server.service;

import java.util.List;

import org.mps.server.rest.dto.FeedDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.ModelSnapshotDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.PageRootSummaryDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.ProjectSnapshotDto;
import org.mps.server.rest.dto.RootDto;
import org.mps.server.rest.dto.SnapshotDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.TargetChoiceDto;

public interface ModelViewService {
    List<ModelInfoDto> branchModels(String repo, String branch);

    ModelSnapshotDto branchModel(String repo, String branch, String model);

    PageRootSummaryDto branchRoots(String repo, String branch, String model, int offset, int limit);

    RootDto branchRoot(String repo, String branch, String model, String root);

    NodeDetailsDto branchNode(String repo, String branch, String model, String node);

    List<ModelInfoDto> commitModels(String repo, String commit);

    ModelSnapshotDto commitModel(String repo, String commit, String model);

    PageRootSummaryDto commitRoots(String repo, String commit, String model, int offset, int limit);

    RootDto commitRoot(String repo, String commit, String model, String root);

    NodeDetailsDto commitNode(String repo, String commit, String model, String node);

    StateDto workingCopyStatus(String repo, String branch);

    SnapshotDto workingCopySnapshot(String repo, String branch);

    ProjectSnapshotDto workingCopyProjectSnapshot(String repo, String branch);

    FeedDto workingCopyChanges(String repo, String branch, String epoch, long since);

    ProjectFeedDto workingCopyProjectChanges(String repo, String branch, String epoch, long since);

    List<ModelInfoDto> workingCopyModels(String repo, String branch);

    ModelSnapshotDto workingCopyModel(String repo, String branch, String model);

    PageRootSummaryDto workingCopyRoots(String repo, String branch, String model, int offset, int limit);

    RootDto workingCopyRoot(String repo, String branch, String model, String root);

    NodeDetailsDto workingCopyNode(String repo, String branch, String model, String node);

    List<TargetChoiceDto> workingCopyTargets(String repo, String branch, String model, String node, String ref, String query);
}
