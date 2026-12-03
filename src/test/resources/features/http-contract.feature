Feature: REST Contract, Validation Bounds, and Error Envelopes

  Background:
    * url baseUrl

  Scenario Outline: Invalid pagination or path parameters return 400
    Given path <endpoint>
    And params <query>
    When method GET
    Then status <expectedStatus>
    And match response.error == '#string'

    Examples:
      | endpoint                                                                | query           | expectedStatus |
      | '/api/repositories/' + repoId + '/branches/main/roots'                  | { limit: 251 }  | 400            |
      | '/api/repositories/' + repoId + '/branches/main/roots'                  | { offset: -1 }  | 400            |
      | '/api/repositories/not-a-uuid/branches'                                 | {}              | 400            |

  Scenario: Missing resources return 404 and unsupported media type returns 415
    Given path '/api/repositories', uuid(), 'branches'
    When method GET
    Then status 404
    And match response.error == '#string'

    Given path '/api/nonexistent/route'
    When method GET
    Then status 404
    And match response.error == '#string'

    Given path '/api/repositories', repoId, 'branches'
    And header Content-Type = 'text/plain'
    And request 'invalid'
    When method POST
    Then status 415
    And match response.error == '#string'
