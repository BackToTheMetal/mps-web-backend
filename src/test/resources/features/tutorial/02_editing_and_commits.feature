Feature: MindMap editing and commits
  Tutorial 2: Edit MindMap roots, check properties and root tables, and commit one root at a time.

  Scenario: Edit two roots and commit them separately
    Given the default repository is selected
    And branch tutorial-edits is forked from main
    And user #alice inspects working copy snapshot
    And root firstRoot is added to model default
    And root secondRoot is added to model default

    When user #alice moves root firstRoot to folder "Tutorial/First"
    And user #alice moves root secondRoot to folder "Tutorial/Second"
    And user #alice sets properties on node firstRoot:
      | name | value            |
      | name | Tutorial Map One |

    Then root nodes include:
      | folder          | label            | concept |
      | Tutorial/First  | Tutorial Map One | MindMap |
      | Tutorial/Second | #nonblank        | MindMap |
    And node firstRoot has properties:
      | name | value            |
      | name | Tutorial Map One |

    When user #alice commits root firstRoot with message "Commit first tutorial root" as commit1
    Then the last request succeeded
    And working copy state has changedRoots 1 and pendingEdits > 0
    And commits include:
      | id      | message                    |
      | commit1 | Commit first tutorial root |
    And root firstRoot in commit commit1 has folder "Tutorial/First"
    And root secondRoot has folder "Tutorial/Second"

    When user #alice commits root secondRoot with message "Commit second tutorial root" as commit2
    Then the last request succeeded
    And working copy state has changedRoots 0 and pendingEdits == 0
    And commits include:
      | id      | message                     |
      | commit2 | Commit second tutorial root |
      | commit1 | Commit first tutorial root  |
