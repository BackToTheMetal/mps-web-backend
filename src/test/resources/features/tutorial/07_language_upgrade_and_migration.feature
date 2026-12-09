@migration
Feature: Language upgrade and migration
  Tutorial 7: Upgrade a repository from MindMap plugin v1 to v2, execute the native MPS migration on a specific model, and verify the migrated AST and release metadata.

  Scenario: Migrate a specific model from MindMap v1 to v2 and verify AST and release changes
    Given the MPS backend is running with language plugin mindmap version v1
    Then language provider mindmap supports releases:
      | version |
      | 0       |

    Given a repository "Migration Tutorial Repo" is provisioned with language mindmap from plugin v1 and model migration.main
    And branch v1-to-v2 is forked from main
    And user #alice inspects working copy snapshot
    Then model migration.main has language mindmap at version 0

    When user #alice creates model plain.notes in module main as plainModel
    Then the last request succeeded

    When user #alice adds root concept MindMap in model migration.main in folder "Migrations/Demo" as mapRoot
    And user #alice sets property name on node mapRoot to "Migration Demo"
    And user #alice adds child concept Thought in role thoughts under node mapRoot in model migration.main as plainThought
    And user #alice sets property name on node plainThought to "Standard Topic"
    And user #alice adds child concept Thought in role thoughts under node mapRoot in model migration.main as clickedThought
    And user #alice sets properties on node clickedThought:
      | name        | value          |
      | name        | Selected Topic |
      | myIsClicked | true           |
    And user #alice adds child concept CoreThrought in role thoughts under node mapRoot in model migration.main as coreThought
    And user #alice sets property name on node coreThought to "Core Topic"
    Then node mapRoot does not have property summary
    And node plainThought does not have property priority

    When user #alice commits working copy with message "Create v1 mindmap model" as v1Commit
    Then the last request succeeded

    When the MPS backend restarts with language plugin version v2
    Then language provider mindmap supports releases:
      | version |
      | 0       |
      | 1       |

    When user #alice refreshes working copy
    Then model migration.main has language mindmap at version 0

    When user #alice previews upgrade of provider mindmap to version 1
    Then the last request succeeded
    And upgrade preview for #alice includes model migration.main and step mindmap 0 -> 1 with changedRoots 1
    And upgrade preview for #alice excludes model plainModel

    When user #alice applies upgrade of provider mindmap to version 1 with message "Migrate mindmap model to v2" as upgradeCommit
    Then the last request succeeded
    And upgrade result for #alice includes model migration.main and step mindmap 0 -> 1
    And upgrade result for #alice excludes model plainModel

    Then model migration.main has language mindmap at version 1
    And model migration.main in commit v1Commit has language mindmap at version 0
    And model migration.main in commit upgradeCommit has language mindmap at version 1
    And node mapRoot has properties:
      | name    | value            |
      | name    | Migration Demo   |
      | summary | Migrated from v1 |
    And node plainThought has properties:
      | name     | value          |
      | name     | Standard Topic |
      | priority | normal         |
    And node clickedThought has properties:
      | name     | value          |
      | name     | Selected Topic |
      | priority | high           |
    And node coreThought has properties:
      | name     | value      |
      | name     | Core Topic |
      | priority | high       |
    And node mapRoot in commit v1Commit does not have property summary
    And node plainThought in commit v1Commit does not have property priority

    When user #alice adds child concept Note in role thoughts under node mapRoot in model migration.main as noteChild
    Then the last request succeeded
    When user #alice sets properties on node noteChild:
      | name     | value          |
      | name     | Follow-up Note |
      | priority | urgent         |
    Then the last request succeeded
    And node noteChild has concept Note
    And node noteChild has properties:
      | name     | value          |
      | name     | Follow-up Note |
      | priority | urgent         |

  Scenario: Reject invalid language upgrade targets on v2 branches
    Given the default repository is selected
    And branch upgrade-errors is forked from main
    And user #alice inspects working copy snapshot
    Then model default has language mindmap at version 1

    When user #alice previews upgrade of provider mindmap to version 0
    Then the last request failed with status 409
    And the last error message contains "Choose a newer mindmap release than 1"

    When user #alice previews upgrade of provider mindmap to version 2
    Then the last request failed with status 409
    And the last error message contains "Install mindmap release 2"
