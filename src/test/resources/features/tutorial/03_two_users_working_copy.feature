Feature: Concurrent working copies
  Tutorial 3: Two users edit the same branch concurrently, demonstrating root-level rebase and same-root conflict handling.

  Scenario: Alice and Bob edit separate roots without manually fetching a commit
    Given the default repository is selected
    And branch tutorial-collab is forked from main
    And user #alice inspects working copy snapshot
    And root firstRoot is added to model default
    And root secondRoot is added to model default
    And user #bob switches to branch tutorial-collab

    When user #alice moves root firstRoot to folder "Team/Alice" with rebase
    Then the last request succeeded

    When user #bob moves root secondRoot to folder "Team/Bob" with rebase
    Then the last request succeeded

    Then root firstRoot has folder "Team/Alice"
    And root secondRoot has folder "Team/Bob"

  Scenario: Concurrent edits on the same root collide with 409 until refreshed
    Given the default repository is selected
    And branch tutorial-conflict is forked from main
    And user #alice inspects working copy snapshot
    And root sharedRoot is added to model default
    And root otherRoot is added to model default
    And user #bob switches to branch tutorial-conflict

    When user #alice sets property name on node sharedRoot to "Alice Title"
    Then the last request succeeded

    When user #bob sets property name on node sharedRoot to "Bob Stale"
    Then the last request failed with status 409

    When user #bob sets property name on node sharedRoot to "Bob Rebased" with rebase
    Then the last request failed with status 409

    When user #bob refreshes working copy
    And user #bob sets property name on node sharedRoot to "Bob After Refresh"
    Then the last request succeeded
    And node sharedRoot has properties:
      | name | value             |
      | name | Bob After Refresh |

  Scenario: Concurrent edit setting a reference while deleting the relationship fails with 409 until refreshed
    Given the default repository is selected
    And branch tutorial-ref-conflict is forked from main
    And user #alice inspects working copy snapshot
    And root mapRoot of concept MindMap is added to model default
    And child thoughtA of concept Thought is added in role thoughts under mapRoot
    And child thoughtB of concept Thought is added in role thoughts under mapRoot
    And child rel of concept Relationship is added in role relationships under mapRoot
    And user #bob switches to branch tutorial-ref-conflict

    When user #alice sets reference target on node rel to thoughtA
    Then the last request succeeded
    And node rel has references:
      | name   | target   |
      | target | thoughtA |

    When user #bob deletes node rel
    Then the last request failed with status 409

    When user #bob refreshes working copy
    And user #bob deletes node rel
    Then the last request succeeded
