Feature: Idempotent Retry Receipts and Change Feed Cursor Checks

  Background:
    * url baseUrl
    * def branchName = 'work/receipts-' + uuid()
    Given path '/api/repositories', repoId, 'branches'
    And request { name: '#(branchName)', commit: '#(mainHead)' }
    When method POST
    Then status 200

  Scenario: Replays identical batch receipts and rejects mismatched payloads reusing the same batch ID
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'repository-snapshot'
    When method GET
    Then status 200
    * def roots = response.models[0].roots
    * if (roots.length == 0) karate.abort()
    * def baseState = response.state
    * def modelId = response.models[0].model.id
    * def rootId = roots[0].tree.id
    * def batchId = uuid()
    * def body = { id: '#(batchId)', epoch: '#(baseState.epoch)', revision: '#(baseState.revision)', head: '#(baseState.head)', allowRebase: false, edits: [{ kind: 'folder', node: '#(rootId)', folder: 'Receipts/Folder' }] }

    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request body
    When method POST
    Then status 200
    * def firstResponse = response

    # Exact retry returns identical response
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request body
    When method POST
    Then status 200
    And match response == firstResponse

    # Reusing batchId with different payload returns 409
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(batchId)', epoch: '#(baseState.epoch)', revision: '#(baseState.revision)', head: '#(baseState.head)', allowRebase: false, edits: [{ kind: 'folder', node: '#(rootId)', folder: 'Receipts/Different' }] }
    When method POST
    Then status 409

    # Outdated epoch in feed returns reload: true
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'repository-changes'
    And param epoch = 'stale-epoch'
    And param since = 0
    When method GET
    Then status 200
    And match response.reload == true
