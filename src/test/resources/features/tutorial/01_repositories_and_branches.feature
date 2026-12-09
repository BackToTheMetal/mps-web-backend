Feature: Repositories and branches
  Tutorial 1: Inspect server health, MindMap concepts, repositories, and branches.

  Scenario: Check server, repositories, and branches
    Given the MPS backend is running with language plugin mindmap
    When a client requests server health
    Then the last request succeeded
    And language provider mindmap is available with concepts:
      | concept |
      | MindMap |

    Given the default repository is selected
    Then repositories include:
      | name               |
      | Cucumber Test Repo |

    Given branch tutorial-fork is forked from main
    Then branches include:
      | name          |
      | main          |
      | tutorial-fork |

    When user #alice deletes branch tutorial-fork with discard false
    Then the last request succeeded
    Then branch tutorial-fork does not exist
