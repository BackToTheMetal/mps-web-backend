Feature: Concurrent Rebase Eligibility and Root Conflict Guards

  Background:
    * url baseUrl
    * def branchName = 'work/rebase-' + uuid()
    Given path '/api/repositories', repoId, 'branches'
    And request { name: '#(branchName)', commit: '#(mainHead)' }
    When method POST
    Then status 200

  Scenario: Allows property/folder rebase on untouched roots and rejects competing edits to the same root
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'repository-snapshot'
    When method GET
    Then status 200
    * def roots = response.models[0].roots
    * if (roots.length < 2) karate.abort()
    * def baseState = response.state
    * def modelId = response.models[0].model.id
    * def rootA = roots[0].tree.id
    * def rootB = roots[1].tree.id

    # Edit rootA at baseState.revision
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(baseState.epoch)', revision: '#(baseState.revision)', head: '#(baseState.head)', allowRebase: true, edits: [{ kind: 'folder', node: '#(rootA)', folder: 'Karate/A' }] }
    When method POST
    Then status 200
    And match response.state.revision == 1

    # Rebase edit on untouched rootB submitted at stale baseState.revision succeeds
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(baseState.epoch)', revision: '#(baseState.revision)', head: '#(baseState.head)', allowRebase: true, edits: [{ kind: 'folder', node: '#(rootB)', folder: 'Karate/B' }] }
    When method POST
    Then status 200
    And match response.state.revision == 2

    # Competing stale edit on already-modified rootA is rejected with 409
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(baseState.epoch)', revision: '#(baseState.revision)', head: '#(baseState.head)', allowRebase: true, edits: [{ kind: 'folder', node: '#(rootA)', folder: 'Karate/Conflict' }] }
    When method POST
    Then status 409
