package org.mps.server.service;

import org.mps.server.model.BranchKey;
import org.mps.server.rest.dto.BatchRequestDto;
import org.mps.server.rest.dto.BatchResultDto;
import org.mps.server.rest.dto.DiscardRequestDto;
import org.mps.server.rest.dto.ImportsRequestDto;
import org.mps.server.rest.dto.ModelBatchRequestDto;
import org.mps.server.rest.dto.NewModelRequestDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectEditsRequestDto;
import org.mps.server.rest.dto.StateDto;

public interface WorkingCopyService {
    BatchResultDto legacyEdit(String repo, String branch, BatchRequestDto request);

    ProjectBatchDto editModel(String repo, String branch, String model, ModelBatchRequestDto request);

    ProjectBatchDto editProject(String repo, String branch, ProjectEditsRequestDto request);

    ProjectBatchDto createModel(String repo, String branch, NewModelRequestDto request);

    ProjectBatchDto setImports(String repo, String branch, String model, ImportsRequestDto request);

    StateDto discard(String repo, String branch, DiscardRequestDto request);

    void invalidateBranch(BranchKey key);
}
