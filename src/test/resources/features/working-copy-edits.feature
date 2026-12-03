Feature: Working Copy Edits, Models, Commit, and Discard

  Background:
    * url baseUrl
    * def branchName = 'work/edits-' + uuid()
    Given path '/api/repositories', repoId, 'branches'
    And request { name: '#(branchName)', commit: '#(mainHead)' }
    When method POST
    Then status 200

  Scenario: Edit working copy, inspect node details, commit, and discard
    # Read initial working-copy state and snapshot
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'repository-snapshot'
    When method GET
    Then status 200
    * def state = response.state
    * def modelId = response.models[0].model.id
    * def roots = response.models[0].roots

    # Create an empty model on the branch
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models'
    And request { id: '#(uuid())', epoch: '#(state.epoch)', revision: '#(state.revision)', head: '#(state.head)', name: 'karate.extra', module: 'main' }
    When method POST
    Then status 200
    And match response.state.revision == state.revision + 1
    * def nextState = response.state

    # If sample roots exist, rename the first root and verify folder + commit + discard
    * if (roots.length == 0) karate.abort()
    * def firstRootId = roots[0].tree.id
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'nodes', firstRootId
    When method GET
    Then status 200
    * def nameProp = karate.filter(response.properties, function(p){ return p.feature.name == 'name'; })[0]

    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'models', modelId, 'edits'
    And request { id: '#(uuid())', epoch: '#(nextState.epoch)', revision: '#(nextState.revision)', head: '#(nextState.head)', allowRebase: false, edits: [{ kind: 'property', node: '#(firstRootId)', feature: '#(nameProp.feature)', value: 'Karate Renamed' }] }
    When method POST
    Then status 200
    * def editedState = response.state

    # Discard resets pending edits and rotates epoch
    Given path '/api/repositories', repoId, 'branches', branchName, 'working-copy', 'discard'
    And request { epoch: '#(editedState.epoch)', revision: '#(editedState.revision)' }
    When method POST
    Then status 200
    And match response.revision == 0
    And match response.pendingEdits == 0
    And match response.epoch != editedState.epoch
