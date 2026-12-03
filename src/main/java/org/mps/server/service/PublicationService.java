package org.mps.server.service;

import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.MergeRequestDto;
import org.mps.server.rest.dto.MergedDto;
import org.mps.server.rest.dto.PublishedDto;
import org.mps.server.rest.dto.UpgradePreviewDto;
import org.mps.server.rest.dto.UpgradeRequestDto;
import org.mps.server.rest.dto.UpgradeResultDto;

public interface PublicationService {
    PublishedDto commit(String repo, String branch, CommitRequestDto request);

    MergedDto merge(String repo, String branch, MergeRequestDto request);

    UpgradePreviewDto previewUpgrade(String repo, String branch, UpgradeRequestDto request);

    UpgradeResultDto applyUpgrade(String repo, String branch, UpgradeRequestDto request);
}
