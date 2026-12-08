package org.mps.server.jbehave.steps;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.jbehave.core.annotations.Then;
import org.jbehave.core.annotations.When;
import org.mps.server.jbehave.ScenarioContext;
import org.mps.server.jbehave.ScenarioContext.BenchmarkResult;
import org.mps.server.jbehave.ScenarioContext.HttpOutcome;
import org.mps.server.jbehave.ScenarioContext.NodeRef;
import org.mps.server.jbehave.ScenarioContext.UserSession;
import org.mps.server.rest.dto.EditDto;
import org.mps.server.rest.dto.EditKindDto;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.NodeDetailsDto;

/**
 * JBehave steps for measuring working-copy edit, read, and polling latency and throughput.
 */
public final class BenchmarkSteps {
    private final ScenarioContext context;

    public BenchmarkSteps(ScenarioContext context) {
        this.context = context;
    }

    @When("user $user benchmarks $iterations property edits on node $nodeAlias setting $propName")
    public void benchmarkPropertyEdits(String user, int iterations, String nodeAlias, String propName) {
        assertTrue(iterations > 0, "iterations must be > 0");
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final NodeDetailsDto details = context.nodeDetails(session.branch(), node.modelId(), node.nodeId());
        final FeatureDto feature = context.resolvePropertyFeature(details, propName);

        final long[] latencies = new long[iterations];
        final long wallStart = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            final long opStart = System.nanoTime();
            final var edit = new EditDto(EditKindDto.PROPERTY)
                    .node(node.nodeId())
                    .feature(feature)
                    .value("bench-" + i);
            context.sendEdit(user, node.modelId(), List.of(edit), false);
            latencies[i] = System.nanoTime() - opStart;
        }
        record("property-edits(" + propName + ")", latencies, System.nanoTime() - wallStart);
    }

    @When("user $user benchmarks $iterations reads of node $nodeAlias")
    public void benchmarkNodeReads(String user, int iterations, String nodeAlias) {
        assertTrue(iterations > 0, "iterations must be > 0");
        final UserSession session = context.requireSession(user);
        final NodeRef node = context.resolveNode(nodeAlias);
        final String path = context.branchPath(session.branch(),
                "/working-copy/models/" + ScenarioContext.enc(node.modelId()) + "/nodes/" + ScenarioContext.enc(node.nodeId()));

        final long[] latencies = new long[iterations];
        final long wallStart = System.nanoTime();
        for (int i = 0; i < iterations; i++) {
            final long opStart = System.nanoTime();
            final HttpOutcome outcome = context.get(path);
            ScenarioContext.assertStatus(200, outcome);
            latencies[i] = System.nanoTime() - opStart;
        }
        record("node-reads(" + nodeAlias + ")", latencies, System.nanoTime() - wallStart);
    }

    @When("user $user benchmarks $iterations polls on working copy")
    public void benchmarkSequentialPolls(String user, int iterations) {
        benchmarkConcurrentPolls(user, iterations, 1);
    }

    @When("user $user benchmarks $iterations polls across $concurrency concurrent clients")
    public void benchmarkConcurrentPolls(String user, int iterations, int concurrency) {
        assertTrue(iterations > 0, "iterations must be > 0");
        assertTrue(concurrency > 0, "concurrency must be > 0");
        final UserSession session = context.requireSession(user);
        final String path = context.branchPath(session.branch(),
                "/working-copy/repository-changes?epoch=" + ScenarioContext.enc(session.epoch()) + "&since=" + session.revision());

        final long[] latencies = new long[iterations];
        final HttpOutcome[] outcomes = new HttpOutcome[iterations];
        final AtomicInteger nextIndex = new AtomicInteger();
        final CountDownLatch ready = new CountDownLatch(concurrency);
        final CountDownLatch startGate = new CountDownLatch(1);

        final long wallStart;
        try (final var executor = Executors.newFixedThreadPool(concurrency)) {
            final var tasks = new ArrayList<Future<?>>(concurrency);
            for (int w = 0; w < concurrency; w++) {
                tasks.add(executor.submit(() -> {
                    ready.countDown();
                    startGate.await();
                    while (true) {
                        final int idx = nextIndex.getAndIncrement();
                        if (idx >= iterations) {
                            return null;
                        }
                        final long opStart = System.nanoTime();
                        final HttpOutcome outcome = context.sendStatelessGet(path);
                        latencies[idx] = System.nanoTime() - opStart;
                        outcomes[idx] = outcome;
                        ScenarioContext.assertStatus(200, outcome);
                    }
                }));
            }
            ready.await();
            wallStart = System.nanoTime();
            startGate.countDown();
            for (final Future<?> future : tasks) {
                future.get();
            }
        } catch (Exception failure) {
            throw new AssertionError("Concurrent poll benchmark failed: " + failure.getMessage(), failure);
        }
        final long totalWall = System.nanoTime() - wallStart;
        if (outcomes.length > 0 && outcomes[outcomes.length - 1] != null) {
            context.setLastOutcome(outcomes[outcomes.length - 1]);
        }
        record("polls(c=" + concurrency + ")", latencies, totalWall);
    }

    @Then("the benchmark completes with $count successful operations")
    public void assertBenchmarkCount(int count) {
        final BenchmarkResult result = requireBenchmark();
        assertEquals(count, result.successCount(), "Benchmark operation count mismatch for " + result.label());
    }

    @Then("the benchmark average latency is under $maxMs ms")
    public void assertAverageLatencyUnder(double maxMs) {
        final BenchmarkResult result = requireBenchmark();
        assertTrue(result.avgMs() < maxMs,
                String.format(Locale.ROOT, "Expected avg latency < %.2f ms for %s, was %.2f ms", maxMs, result.label(), result.avgMs()));
    }

    @Then("the benchmark p95 latency is under $maxMs ms")
    public void assertP95LatencyUnder(double maxMs) {
        final BenchmarkResult result = requireBenchmark();
        assertTrue(result.p95Ms() < maxMs,
                String.format(Locale.ROOT, "Expected p95 latency < %.2f ms for %s, was %.2f ms", maxMs, result.label(), result.p95Ms()));
    }

    @Then("the benchmark throughput is at least $minOps ops/s")
    public void assertThroughputAtLeast(double minOps) {
        final BenchmarkResult result = requireBenchmark();
        assertTrue(result.opsPerSecond() >= minOps,
                String.format(Locale.ROOT, "Expected throughput >= %.2f ops/s for %s, was %.2f ops/s", minOps, result.label(), result.opsPerSecond()));
    }

    private BenchmarkResult requireBenchmark() {
        final BenchmarkResult result = context.lastBenchmark();
        assertNotNull(result, "No benchmark has been executed in this scenario yet.");
        return result;
    }

    private void record(String label, long[] latenciesNanos, long totalWallNanos) {
        final int n = latenciesNanos.length;
        final long[] sorted = Arrays.copyOf(latenciesNanos, n);
        Arrays.sort(sorted);
        long sum = 0;
        for (final long v : sorted) {
            sum += v;
        }
        final double avgMs = (sum / (double) n) / 1_000_000.0;
        final int p95Index = Math.min(n - 1, Math.max(0, (int) Math.ceil(0.95 * n) - 1));
        final double p95Ms = sorted[p95Index] / 1_000_000.0;
        final double maxMs = sorted[n - 1] / 1_000_000.0;
        final double wallSeconds = Math.max(totalWallNanos, 1L) / 1_000_000_000.0;
        final double opsPerSecond = n / wallSeconds;
        final var result = new BenchmarkResult(label, n, totalWallNanos, avgMs, p95Ms, maxMs, opsPerSecond);
        context.setLastBenchmark(result);
        System.out.printf(Locale.ROOT,
                "[BENCHMARK] %s count=%d total=%.2f ms avg=%.2f ms p95=%.2f ms max=%.2f ms rate=%.1f ops/s%n",
                label, n, totalWallNanos / 1_000_000.0, avgMs, p95Ms, maxMs, opsPerSecond);
    }
}
