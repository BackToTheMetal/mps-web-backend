@tutorial
Feature: Permissions and authentication
  Tutorial 6: Verify JWT authentication (401/200) and hierarchical READ/WRITE/DENY permissions across repository, folder, and root node scopes.

  Scenario: Anonymous requests return 401 while /api/health remains public
    Given anonymous client
    When a client requests server health
    Then the last request succeeded
    When a client lists repositories
    Then the last request failed with status 401

  Scenario: Hierarchical READ, WRITE, and DENY permissions across repository, folder, and root
    Given the default repository is selected
    And branch tutorial-acl is forked from main
    And user #admin signs in with groups mps-admins
    And user #admin inspects working copy snapshot
    And root aliceRoot is added to model default
    And root bobRoot is added to model default
    And root lockedRoot is added to model default

    When user #admin moves root aliceRoot to folder "Team/Alice"
    And user #admin moves root bobRoot to folder "Team/Bob"
    And user #admin moves root lockedRoot to folder "Team/Alice"
    And user #admin grants READ on repository to user #alice
    And user #admin grants WRITE on folder "Team/Alice" in model default to user #alice
    And user #admin grants DENY on root lockedRoot in model default to user #alice
    Then the last request succeeded

    Given user #alice signs in
    And user #alice inspects working copy snapshot
    When user #alice sets property name on node aliceRoot to "Alice Allowed"
    Then the last request succeeded

    When user #alice sets property name on node bobRoot to "Alice Forbidden"
    Then the last request failed with status 403

    When user #alice lists properties of node lockedRoot
    Then the last request failed with status 403
