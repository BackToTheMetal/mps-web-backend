@smoke
Feature: MindMap backend smoke tests
  In order to verify the Cucumber step definitions and MindMap test plugin
  As a backend developer
  I want concise smoke scenarios covering repository lifecycle, MindMap edits, selective commits, and concurrency

  Scenario: Health, MindMap language concepts, and branch lifecycle
    Given the MPS backend is running with language plugin mindmap
    When a client requests server health
    Then the last request succeeded
    And response headers match:
      | header                 | value     |
      | X-Request-ID           | #nonblank |
      | Cache-Control          | no-store  |
      | X-Content-Type-Options | nosniff   |
    Then language provider mindmap is available with concepts:
      | concept |
      | MindMap |
    Given the default repository is selected
    Then repositories include the default repository
    And repositories include:
      | id      | name               |
      | default | Cucumber Test Repo |
    Given branch fork-smoke is forked from main
    Then branches include fork-smoke
    And branches include:
      | name       |
      | main       |
      | fork-smoke |
    When user #alice deletes branch fork-smoke with discard false
    Then the last request succeeded
    Then branch fork-smoke does not exist

  Scenario: MindMap editing, selective root commit, and discard
    Given the default repository is selected
    And branch edits-smoke is forked from main
    And user #alice inspects working copy snapshot
    And root rootA is the 1-th root in model default
    And root rootB is the 2-th root in model default
    When user #alice moves root rootA to folder "Smoke/FolderA"
    And user #alice moves root rootB to folder "Smoke/FolderB"
    And user #alice sets properties on node rootA:
      | name | value           |
      | name | Renamed MindMap |
    Then root nodes include:
      | folder        | label           | concept |
      | Smoke/FolderA | Renamed MindMap | MindMap |
      | Smoke/FolderB | #nonblank       | MindMap |
    And node rootA has properties:
      | name | value           |
      | name | Renamed MindMap |
    When user #alice commits root rootA with message "Commit only rootA" as commit1
    Then the last request succeeded
    And working copy state has revision 4, changedRoots 1, and pendingEdits > 0
    And commits include:
      | id      | message           | edits |
      | commit1 | Commit only rootA | 1     |
    And root rootA in commit commit1 has folder "Smoke/FolderA"
    And node rootA in commit commit1 has properties:
      | name | value           |
      | name | Renamed MindMap |
    And root rootB has folder "Smoke/FolderB"
    When user #alice discards working copy changes
    Then the last request succeeded
    And user #alice epoch changed
    And working copy state has revision 0, changedRoots 0, and pendingEdits == 0

  Scenario: Concurrent user sessions rebase on separate roots and reject same-root conflict
    Given the default repository is selected
    And branch rebase-smoke is forked from main
    And user #alice inspects working copy snapshot
    And user #bob switches to branch rebase-smoke
    And root rootA is the 1-th root in model default
    And root rootB is the 2-th root in model default
    When user #alice moves root rootA to folder "Rebase/A" with rebase
    Then the last request succeeded
    When user #bob moves root rootB to folder "Rebase/B" with rebase
    Then the last request succeeded
    When user #bob retries the last batch with the same batch ID
    Then the last request succeeded
    When user #bob reuses the last batch ID with a different folder "Rebase/Other" on node rootB
    Then the last request failed with status 409
    When a client sends GET to "/api/repositories/${repoId}/branches/main/roots" with query:
      | param | value |
      | limit | 251   |
    Then the last request failed with status 400
