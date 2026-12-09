@tutorial
Feature: Working copy benchmarks
  Tutorial 5: Measure working-copy edit, node read, and concurrent polling latency and throughput.

  Scenario: Benchmark property edits, node reads, and concurrent change-feed polls
    Given the default repository is selected
    And branch tutorial-benchmark is forked from main
    And user #alice inspects working copy snapshot
    And root benchRoot of concept MindMap is added to model default
    And child thought of concept Thought is added in role thoughts under benchRoot
    And user #bob switches to branch tutorial-benchmark

    When user #alice benchmarks 25 property edits on node thought setting name
    Then the last request succeeded
    And the benchmark completes with 25 successful operations
    And the benchmark average latency is under 100 ms
    And the benchmark p95 latency is under 250 ms
    And the benchmark throughput is at least 10 ops/s

    When user #bob benchmarks 25 reads of node thought
    Then the benchmark completes with 25 successful operations
    And the benchmark average latency is under 50 ms

    When user #bob benchmarks 40 polls across 4 concurrent clients
    Then the benchmark completes with 40 successful operations
    And the benchmark average latency is under 100 ms
    And the benchmark throughput is at least 10 ops/s
