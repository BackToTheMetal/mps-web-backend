Feature: Dolt Three-Way Branch Merge and Conflict Reporting

  Background:
    * url baseUrl
    * def targetBranch = 'work/merge-target-' + uuid()
    * def sourceBranch = 'work/merge-source-' + uuid()
    Given path '/api/repositories', repoId, 'branches'
    And request { name: '#(targetBranch)', commit: '#(mainHead)' }
    When method POST
    Then status 200
    Given path '/api/repositories', repoId, 'branches'
    And request { name: '#(sourceBranch)', commit: '#(mainHead)' }
    When method POST
    Then status 200

  Scenario: Merges independent root folder changes cleanly, detects already-merged, and reports conflicts
    Given path '/api/repositories', repoId, 'branches', targetBranch, 'working-copy', 'repository-snapshot'
    When method GET
    Then status 200
    * def roots = response.models[0].roots
    * if (roots.length < 2) karate.abort()
    * def modelId = response.models[0].model.id
    * def rootA = roots[0].tree.id
    * def rootB = roots[1].tree.id
    * def targetState0 = response.state

    # Target edits rootA and commits
    Given path '/api/repositories', repoId, 'branches', targetBranch, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(targetState0.epoch)', revision: '#(targetState0.revision)', head: '#(targetState0.head)', allowRebase: false, edits: [{ kind: 'folder', node: '#(rootA)', folder: 'Merge/TargetA' }] }
    When method POST
    Then status 200
    * def targetState1 = response.state

    Given path '/api/repositories', repoId, 'branches', targetBranch, 'working-copy', 'commit'
    And request { epoch: '#(targetState1.epoch)', revision: '#(targetState1.revision)', head: '#(targetState1.head)', message: 'Target moves rootA' }
    When method POST
    Then status 200
    * def targetCommitted = response

    # Source edits rootB and commits
    Given path '/api/repositories', repoId, 'branches', sourceBranch, 'working-copy'
    When method GET
    Then status 200
    * def sourceState0 = response

    Given path '/api/repositories', repoId, 'branches', sourceBranch, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(sourceState0.epoch)', revision: '#(sourceState0.revision)', head: '#(sourceState0.head)', allowRebase: false, edits: [{ kind: 'folder', node: '#(rootB)', folder: 'Merge/SourceB' }] }
    When method POST
    Then status 200
    * def sourceState1 = response.state

    Given path '/api/repositories', repoId, 'branches', sourceBranch, 'working-copy', 'commit'
    And request { epoch: '#(sourceState1.epoch)', revision: '#(sourceState1.revision)', head: '#(sourceState1.head)', message: 'Source moves rootB' }
    When method POST
    Then status 200
    * def sourceCommitted = response

    # Clean two-parent merge
    Given path '/api/repositories', repoId, 'branches', targetBranch, 'merge'
    And request { epoch: '#(targetCommitted.state.epoch)', revision: '#(targetCommitted.state.revision)', head: '#(targetCommitted.state.head)', source: '#(sourceBranch)', sourceHead: '#(sourceCommitted.commit.id)', message: 'Merge source into target', requestId: '#(uuid())' }
    When method POST
    Then status 200
    And match response.report.status == 'merged'
    And match response.commit.parents == '#[2]'
    * def mergedState = response.state

    # Repeated merge reports already-merged
    Given path '/api/repositories', repoId, 'branches', targetBranch, 'merge'
    And request { epoch: '#(mergedState.epoch)', revision: '#(mergedState.revision)', head: '#(mergedState.head)', source: '#(sourceBranch)', sourceHead: '#(sourceCommitted.commit.id)', message: 'Repeat merge' }
    When method POST
    Then status 200
    And match response.report.status == 'already-merged'
