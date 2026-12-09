Feature: Node properties
  Tutorial 4: Add child nodes and change single and multiple properties on nodes.

  Scenario: Change single and multiple properties on root and child nodes
    Given the default repository is selected
    And branch tutorial-properties is forked from main
    And user #alice inspects working copy snapshot
    And root mapRoot of concept MindMap is added to model default
    And child thoughtA of concept Thought is added in role thoughts under mapRoot
    And child thoughtB of concept Thought is added in role thoughts under mapRoot

    When user #alice sets property name on node mapRoot to "Product Roadmap"
    And user #alice sets property name on node thoughtA to "Backend API"
    And user #alice sets properties on node thoughtB:
      | name | value       |
      | name | Cucumber UI |
      | x    | 120         |
      | y    | 80          |

    Then node mapRoot has properties:
      | name | value           |
      | name | Product Roadmap |
    And node thoughtA has properties:
      | name | value       |
      | name | Backend API |
    And node thoughtB has properties:
      | name | value       |
      | name | Cucumber UI |
      | x    | 120         |
      | y    | 80          |

    When user #alice commits working copy with message "Save node property changes" as commit1
    Then the last request succeeded
    And node thoughtA in commit commit1 has properties:
      | name | value       |
      | name | Backend API |
    And node thoughtB in commit commit1 has properties:
      | name | value       |
      | name | Cucumber UI |
      | x    | 120         |
      | y    | 80          |
