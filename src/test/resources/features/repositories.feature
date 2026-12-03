Feature: Repository and Branch Lifecycle API

  Background:
    * url baseUrl

  Scenario: Health, experiments, repository listing, and branch fork/delete guards
    Given path '/api/health'
    When method GET
    Then status 200
    And match response == { status: 'ready', mps: '2026.1.2' }
    And match header X-Request-ID == '#uuid'
    And match header Cache-Control == 'no-store'
    And match header X-Content-Type-Options == 'nosniff'

    Given path '/api/experiments'
    When method GET
    Then status 200
    And match response.current.backend == 'dolt'
    And match response.items == '#[_ > 0]'

    Given path '/api/repositories'
    When method GET
    Then status 200
    And match response[*].id contains repoId

    Given path '/api/repositories', repoId, 'branches'
    When method GET
    Then status 200
    And match response[*].name contains 'main'

    # Cannot delete main branch
    Given path '/api/repositories', repoId, 'branches', 'main'
    And param head = mainHead
    When method DELETE
    Then status 409
    And match response.error == '#string'

    # Fork branch and delete it cleanly
    Given path '/api/repositories', repoId, 'branches'
    And request { name: 'feature/karate-fork', commit: '#(mainHead)' }
    When method POST
    Then status 200
    And match response == { id: 'feature/karate-fork', name: 'feature/karate-fork', head: '#(mainHead)' }

    Given path '/api/repositories', repoId, 'branches', 'feature/karate-fork'
    And param head = mainHead
    When method DELETE
    Then status 200
    And match response == { deleted: true }

    Given path '/api/repositories', repoId, 'branches', 'feature/karate-fork', 'working-copy'
    When method GET
    Then status 404
