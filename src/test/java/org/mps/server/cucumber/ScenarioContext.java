package org.mps.server.cucumber;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import io.cucumber.java.After;
import io.cucumber.java.Before;
import org.mps.server.model.JsonCodec;
import org.mps.server.rest.dto.BatchRequestDto;
import org.mps.server.rest.dto.CommitDto;
import org.mps.server.rest.dto.CommitRequestDto;
import org.mps.server.rest.dto.ContainmentDto;
import org.mps.server.rest.dto.EditDto;
import org.mps.server.rest.dto.FeatureDto;
import org.mps.server.rest.dto.LanguageReleaseDto;
import org.mps.server.rest.dto.MergedDto;
import org.mps.server.rest.dto.ModelInfoDto;
import org.mps.server.rest.dto.NodeDetailsDto;
import org.mps.server.rest.dto.ProjectBatchDto;
import org.mps.server.rest.dto.ProjectFeedDto;
import org.mps.server.rest.dto.PropertyFieldDto;
import org.mps.server.rest.dto.PublishedDto;
import org.mps.server.rest.dto.ReferenceFieldDto;
import org.mps.server.rest.dto.StateDto;
import org.mps.server.rest.dto.UpgradePreviewDto;
import org.mps.server.rest.dto.UpgradeResultDto;

/**
 * Per-scenario HTTP client, multi-user session state, alias registry, and dynamic MPS schema resolver.
 */
public final class ScenarioContext {
    private static final AtomicLong NODE_SEQUENCE = new AtomicLong(System.currentTimeMillis() * 1000L);

    public record HttpOutcome(
            int status,
            HttpHeaders headers,
            String body,
            JsonNode json) {
    }

    public static final class UserSession {
        private final String user;
        private String branch;
        private String epoch;
        private long revision;
        private String head;
        private String initialEpoch;
        private StateDto lastState;
        private String lastBatchModel;
        private BatchRequestDto lastBatchRequest;
        private ProjectBatchDto lastBatchResult;
        private CommitRequestDto lastCommitRequest;
        private PublishedDto lastCommitResult;
        private ProjectFeedDto lastFeed;
        private UpgradePreviewDto lastUpgradePreview;
        private UpgradeResultDto lastUpgradeResult;
        private String bearerToken;
        private boolean anonymous;

        UserSession(String user) {
            this.user = user;
        }

        public String user() {
            return user;
        }

        public String branch() {
            return branch;
        }

        public String epoch() {
            return epoch;
        }

        public long revision() {
            return revision;
        }

        public String head() {
            return head;
        }

        public String initialEpoch() {
            return initialEpoch;
        }

        public StateDto lastState() {
            return lastState;
        }

        public void updateState(String branch, StateDto state) {
            this.branch = branch;
            if (this.initialEpoch == null && state.getEpoch() != null) {
                this.initialEpoch = state.getEpoch();
            }
            this.epoch = state.getEpoch();
            this.revision = state.getRevision();
            this.head = state.getHead();
            this.lastState = state;
        }

        public void recordBatch(String modelId, BatchRequestDto request, ProjectBatchDto result) {
            this.lastBatchModel = modelId;
            this.lastBatchRequest = request;
            this.lastBatchResult = result;
        }

        public String lastBatchModel() {
            return lastBatchModel;
        }

        public BatchRequestDto lastBatchRequest() {
            return lastBatchRequest;
        }

        public ProjectBatchDto lastBatchResult() {
            return lastBatchResult;
        }

        public void recordCommit(CommitRequestDto request, PublishedDto result) {
            this.lastCommitRequest = request;
            this.lastCommitResult = result;
        }

        public CommitRequestDto lastCommitRequest() {
            return lastCommitRequest;
        }

        public PublishedDto lastCommitResult() {
            return lastCommitResult;
        }

        public ProjectFeedDto lastFeed() {
            return lastFeed;
        }

        public void setLastFeed(ProjectFeedDto lastFeed) {
            this.lastFeed = lastFeed;
        }

        public UpgradePreviewDto lastUpgradePreview() {
            return lastUpgradePreview;
        }

        public void setLastUpgradePreview(UpgradePreviewDto lastUpgradePreview) {
            this.lastUpgradePreview = lastUpgradePreview;
        }

        public UpgradeResultDto lastUpgradeResult() {
            return lastUpgradeResult;
        }

        public void setLastUpgradeResult(UpgradeResultDto lastUpgradeResult) {
            this.lastUpgradeResult = lastUpgradeResult;
        }

        public String bearerToken() {
            return bearerToken;
        }

        public void setBearerToken(String bearerToken) {
            this.bearerToken = bearerToken;
        }

        public boolean isAnonymous() {
            return anonymous;
        }

        public void setAnonymous(boolean anonymous) {
            this.anonymous = anonymous;
        }
    }

    public record NodeRef(
            String modelId,
            String nodeId) {
    }

    public record ProvisionedRepository(
            String repoId,
            String mainHead) {
    }

    public interface BackendControl {
        ProvisionedRepository provisionRepository(String repositoryName, String modelName, String languageProvider, boolean samples, String pluginVersion)
                throws Exception;

        String restartWithPluginVersion(String pluginVersion) throws Exception;

        String defaultPluginVersion();

        String activePluginVersion();
    }

    public record BenchmarkResult(
            String label,
            int successCount,
            long totalWallNanos,
            double avgMs,
            double p95Ms,
            double maxMs,
            double opsPerSecond) {
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String defaultRepoId;
    private final String mainHead;
    private final TestJwtIssuer jwtIssuer;
    private final BackendControl backend;

    private String baseUrl;
    private String currentRepoId;
    private String activeMainHead;
    private String currentBranch;
    private String defaultModelId;
    private String activeUser = "#system";
    private String defaultAdminToken;
    private boolean autoSuffixBranches = true;
    private HttpOutcome lastOutcome;
    private BenchmarkResult lastBenchmark;
    private List<LanguageReleaseDto> cachedLanguages;

    private final Map<String, UserSession> sessions = new HashMap<>();
    private final Map<String, String> branchAliases = new HashMap<>();
    private final Map<String, ModelInfoDto> modelAliases = new HashMap<>();
    private final Map<String, NodeRef> nodeAliases = new HashMap<>();
    private final Map<String, PublishedDto> commitAliases = new HashMap<>();
    private final Map<String, MergedDto> mergeAliases = new HashMap<>();
    private final Map<String, String> aclAliases = new HashMap<>();

    public ScenarioContext(String baseUrl, String defaultRepoId, String mainHead) {
        this(baseUrl, defaultRepoId, mainHead, null, null);
    }

    public ScenarioContext(String baseUrl, String defaultRepoId, String mainHead, TestJwtIssuer jwtIssuer) {
        this(baseUrl, defaultRepoId, mainHead, jwtIssuer, null);
    }

    public ScenarioContext(String baseUrl, String defaultRepoId, String mainHead, TestJwtIssuer jwtIssuer, BackendControl backend) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.defaultRepoId = defaultRepoId;
        this.mainHead = mainHead;
        this.jwtIssuer = jwtIssuer;
        this.backend = backend;
        resetScenario();
    }

    @Before
    public void resetScenario() {
        currentRepoId = defaultRepoId;
        activeMainHead = mainHead;
        currentBranch = "main";
        defaultModelId = null;
        activeUser = "#system";
        defaultAdminToken = jwtIssuer == null ? null : jwtIssuer.mintToken("system", List.of("mps-admins"));
        lastOutcome = null;
        lastBenchmark = null;
        cachedLanguages = null;
        sessions.clear();
        branchAliases.clear();
        branchAliases.put("main", "main");
        modelAliases.clear();
        nodeAliases.clear();
        commitAliases.clear();
        mergeAliases.clear();
        aclAliases.clear();
    }

    @After
    public void restoreDefaultBackendPlugin() throws Exception {
        if (backend != null && backend.defaultPluginVersion() != null
                && !backend.defaultPluginVersion().equals(backend.activePluginVersion())) {
            restartBackendWithPluginVersion(backend.defaultPluginVersion());
        }
    }

    public ProvisionedRepository provisionRepository(String repositoryName, String modelName, String languageProvider, boolean samples, String pluginVersion)
            throws Exception {
        if (backend == null) {
            throw new IllegalStateException("Repository provisioning during a story requires a managed DoltTestHarness backend.");
        }
        return backend.provisionRepository(repositoryName, modelName, languageProvider, samples, pluginVersion);
    }

    public void selectProvisionedRepository(ProvisionedRepository repo) {
        this.currentRepoId = repo.repoId();
        this.activeMainHead = repo.mainHead();
        this.currentBranch = "main";
        this.defaultModelId = null;
        this.modelAliases.clear();
        this.nodeAliases.clear();
        this.commitAliases.clear();
        this.mergeAliases.clear();
        this.branchAliases.clear();
        this.branchAliases.put("main", "main");
        this.sessions.clear();
    }

    public void restartBackendWithPluginVersion(String pluginVersion) throws Exception {
        if (backend == null) {
            throw new IllegalStateException("Restarting the backend with a different plugin version requires a managed DoltTestHarness backend.");
        }
        final String updatedUrl = backend.restartWithPluginVersion(pluginVersion);
        this.baseUrl = updatedUrl.endsWith("/") ? updatedUrl.substring(0, updatedUrl.length() - 1) : updatedUrl;
        this.cachedLanguages = null;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String defaultRepoId() {
        return defaultRepoId;
    }

    public String mainHead() {
        return activeMainHead;
    }

    public String currentRepoId() {
        return currentRepoId;
    }

    public void setCurrentRepoId(String repoId) {
        this.currentRepoId = repoId;
    }

    public String currentBranch() {
        return currentBranch;
    }

    public void setCurrentBranch(String branchAliasOrName) {
        this.currentBranch = resolveBranch(branchAliasOrName);
    }

    public String defaultModelId() {
        return defaultModelId;
    }

    public void setDefaultModelId(String defaultModelId) {
        this.defaultModelId = defaultModelId;
    }

    public String allocateUniqueBranch(String alias) {
        final String resolved = autoSuffixBranches && !"main".equals(alias)
                ? "work/" + alias + "-" + UUID.randomUUID().toString().substring(0, 8)
                : alias;
        branchAliases.put(alias, resolved);
        currentBranch = resolved;
        return resolved;
    }

    public void registerBranchAlias(String alias, String actualName) {
        branchAliases.put(alias, actualName);
        currentBranch = actualName;
    }

    public String resolveBranch(String aliasOrName) {
        if (aliasOrName == null || aliasOrName.isBlank()) {
            return currentBranch;
        }
        return branchAliases.getOrDefault(aliasOrName, aliasOrName);
    }

    public String activeUser() {
        return activeUser;
    }

    public UserSession session(String user) {
        if (!"#system".equals(user)) {
            this.activeUser = user;
        }
        return sessions.computeIfAbsent(user, key -> {
            final var created = new UserSession(key);
            created.setBearerToken(defaultAdminToken);
            return created;
        });
    }

    public void signIn(String user, List<String> groups) {
        this.activeUser = user;
        final UserSession session = sessions.computeIfAbsent(user, UserSession::new);
        session.setAnonymous(false);
        session.setBearerToken(jwtIssuer == null ? null : jwtIssuer.mintToken(principalName(user), groups));
    }

    public void setAnonymousClient() {
        this.activeUser = "#anonymous";
        final UserSession session = sessions.computeIfAbsent("#anonymous", UserSession::new);
        session.setAnonymous(true);
        session.setBearerToken(null);
    }

    public static String principalName(String userAlias) {
        return userAlias != null && userAlias.startsWith("#") ? userAlias.substring(1) : userAlias;
    }

    public void registerAclAlias(String alias, String aclId) {
        aclAliases.put(alias, aclId);
    }

    public String resolveAclId(String aliasOrId) {
        return aclAliases.getOrDefault(aliasOrId, aliasOrId);
    }

    public UserSession requireSession(String user) {
        final UserSession session = session(user);
        if (session.epoch() == null) {
            final String branch = session.branch() != null ? session.branch() : currentBranch;
            refreshSession(user, branch);
        }
        return session;
    }

    public UserSession refreshSession(String user, String branchAliasOrName) {
        final String branch = resolveBranch(branchAliasOrName);
        final UserSession session = session(user);
        final StateDto state = getJson(branchPath(branch, "/working-copy"), StateDto.class);
        session.updateState(branch, state);
        currentBranch = branch;
        return session;
    }

    public void registerModelAlias(String alias, ModelInfoDto model) {
        modelAliases.put(alias, model);
    }

    public String resolveModelId(String aliasOrIdOrRef) {
        if (aliasOrIdOrRef == null || aliasOrIdOrRef.isBlank() || "default".equalsIgnoreCase(aliasOrIdOrRef)) {
            if (defaultModelId != null) {
                return defaultModelId;
            }
            final List<ModelInfoDto> models = getList(branchPath(currentBranch, "/working-copy/models"),
                    new TypeReference<>() {});
            assertFalse(models.isEmpty(), "No models exist in working copy.");
            defaultModelId = models.getFirst().getId();
            return defaultModelId;
        }
        final ModelInfoDto aliased = modelAliases.get(aliasOrIdOrRef);
        if (aliased != null) {
            return aliased.getId();
        }
        final List<ModelInfoDto> models = getList(branchPath(currentBranch, "/working-copy/models"),
                new TypeReference<>() {});
        return models.stream()
                .filter(m -> aliasOrIdOrRef.equals(m.getId()) || aliasOrIdOrRef.equals(m.getName()) || aliasOrIdOrRef.equals(m.getReference()))
                .map(ModelInfoDto::getId)
                .findFirst()
                .orElse(aliasOrIdOrRef);
    }

    public void registerNodeAlias(String alias, String modelId, String nodeId) {
        nodeAliases.put(alias, new NodeRef(modelId, nodeId));
    }

    public NodeRef resolveNode(String aliasOrId) {
        final NodeRef ref = nodeAliases.get(aliasOrId);
        return ref != null ? ref : new NodeRef(resolveModelId("default"), aliasOrId);
    }

    public void registerCommitAlias(String alias, PublishedDto published) {
        commitAliases.put(alias, published);
    }

    public String resolveCommitId(String aliasOrId) {
        if ("mainHead".equals(aliasOrId)) {
            return mainHead;
        }
        final PublishedDto published = commitAliases.get(aliasOrId);
        if (published != null) {
            return published.getCommit().getId();
        }
        final MergedDto merged = mergeAliases.get(aliasOrId);
        if (merged != null) {
            return merged.getCommit().getId();
        }
        return aliasOrId;
    }

    public CommitDto commitDto(String alias) {
        final PublishedDto published = commitAliases.get(alias);
        if (published != null) {
            return published.getCommit();
        }
        final MergedDto merged = mergeAliases.get(alias);
        if (merged != null) {
            return merged.getCommit();
        }
        return getJson("/api/repositories/" + enc(currentRepoId) + "/commits/" + enc(resolveCommitId(alias)), CommitDto.class);
    }

    public void registerMergeAlias(String alias, MergedDto merged) {
        mergeAliases.put(alias, merged);
    }

    public MergedDto mergeResult(String alias) {
        final MergedDto merged = mergeAliases.get(alias);
        assertNotNull(merged, "Unknown merge alias: " + alias);
        return merged;
    }

    public HttpOutcome lastOutcome() {
        assertNotNull(lastOutcome, "No HTTP request has been executed yet.");
        return lastOutcome;
    }

    public String nextNodeId() {
        return Long.toString(NODE_SEQUENCE.incrementAndGet());
    }

    public List<LanguageReleaseDto> languages() {
        if (cachedLanguages == null) {
            cachedLanguages = getList("/api/languages", new TypeReference<>() {});
        }
        return cachedLanguages;
    }

    public FeatureDto resolveRootConcept(String conceptName) {
        for (final LanguageReleaseDto release : languages()) {
            for (final FeatureDto root : release.getRoots()) {
                if (matchesFeature(root.getName(), conceptName)) {
                    return root;
                }
            }
        }
        throw new AssertionError("Root concept not found in /api/languages: " + conceptName);
    }

    public ModelInfoDto workingModel(String branch, String modelRef) {
        final List<ModelInfoDto> models = getList(branchPath(branch, "/working-copy/models"), new TypeReference<>() {});
        if (modelRef == null || modelRef.isBlank() || "default".equalsIgnoreCase(modelRef)) {
            assertFalse(models.isEmpty(), "No models exist in the working copy of " + branch);
            return models.stream().filter(model -> model.getId().equals(defaultModelId)).findFirst().orElseGet(models::getFirst);
        }
        final ModelInfoDto aliased = modelAliases.get(modelRef);
        final String target = aliased == null ? modelRef : aliased.getId();
        return models.stream()
                .filter(model -> target.equals(model.getId()) || target.equals(model.getName()) || target.equals(model.getReference()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Model " + modelRef + " was not found on " + branch));
    }

    public FeatureDto resolveDefaultRootConcept(ModelInfoDto model) {
        for (final LanguageReleaseDto release : languages()) {
            if (release.getVersion().equals(model.getLanguages().get(release.getProvider())) && !release.getRoots().isEmpty()) {
                return release.getRoots().getFirst();
            }
        }
        throw new AssertionError("No root concepts are available for the languages used by model " + model.getName());
    }

    public NodeDetailsDto nodeDetails(String branch, String modelId, String nodeId) {
        return getJson(branchPath(branch, "/working-copy/models/" + enc(modelId) + "/nodes/" + enc(nodeId)), NodeDetailsDto.class);
    }

    public ContainmentDto resolveContainment(NodeDetailsDto parentDetails, String roleName) {
        return parentDetails.getChildren().stream()
                .filter(c -> matchesFeature(c.getRole().getName(), roleName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Containment role not found on parent: " + roleName));
    }

    public FeatureDto resolveChildConcept(ContainmentDto containment, String conceptName) {
        return containment.getConcepts().stream()
                .filter(c -> matchesFeature(c.getName(), conceptName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Child concept " + conceptName + " not allowed in role " + containment.getRole().getName()));
    }

    public FeatureDto resolvePropertyFeature(NodeDetailsDto nodeDetails, String propName) {
        return nodeDetails.getProperties().stream()
                .map(PropertyFieldDto::getFeature)
                .filter(f -> matchesFeature(f.getName(), propName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Property not found on node " + nodeDetails.getId() + ": " + propName));
    }

    public FeatureDto resolveReferenceFeature(NodeDetailsDto nodeDetails, String refName) {
        return nodeDetails.getReferences().stream()
                .map(ReferenceFieldDto::getFeature)
                .filter(f -> matchesFeature(f.getName(), refName))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Reference not found on node " + nodeDetails.getId() + ": " + refName));
    }

    public static boolean matchesFeature(String qualifiedOrShort, String wanted) {
        if (qualifiedOrShort == null || wanted == null) {
            return false;
        }
        if (qualifiedOrShort.equals(wanted)) {
            return true;
        }
        final int dot = qualifiedOrShort.lastIndexOf('.');
        return dot >= 0 && qualifiedOrShort.substring(dot + 1).equals(wanted);
    }

    public String branchPath(String branch, String suffix) {
        return "/api/repositories/" + enc(currentRepoId) + "/branches/" + enc(branch) + (suffix == null ? "" : suffix);
    }

    public String resolvePlaceholders(String input) {
        if (input == null) {
            return null;
        }
        String out = input.replace("${repoId}", defaultRepoId)
                .replace("${currentRepoId}", currentRepoId)
                .replace("${mainHead}", mainHead)
                .replace("${currentBranch}", enc(currentBranch));
        for (final var entry : commitAliases.entrySet()) {
            out = out.replace("${" + entry.getKey() + "}", entry.getValue().getCommit().getId());
        }
        for (final var entry : branchAliases.entrySet()) {
            out = out.replace("${" + entry.getKey() + "}", enc(entry.getValue()));
        }
        return out;
    }

    public HttpOutcome request(String method, String pathAndQuery, String contentType, String rawBody) {
        final HttpOutcome outcome = executeRequest(method, pathAndQuery, contentType, rawBody);
        lastOutcome = outcome;
        return outcome;
    }

    public HttpOutcome sendStatelessGet(String pathAndQuery) {
        return executeRequest("GET", pathAndQuery, null, null);
    }

    public void setLastOutcome(HttpOutcome outcome) {
        this.lastOutcome = outcome;
    }

    public BenchmarkResult lastBenchmark() {
        return lastBenchmark;
    }

    public void setLastBenchmark(BenchmarkResult lastBenchmark) {
        this.lastBenchmark = lastBenchmark;
    }

    private HttpOutcome executeRequest(String method, String pathAndQuery, String contentType, String rawBody) {
        final String url = baseUrl + (pathAndQuery.startsWith("/") ? pathAndQuery : "/" + pathAndQuery);
        final var builder = HttpRequest.newBuilder(URI.create(url)).header("Accept", "application/json");
        final UserSession activeSession = sessions.get(activeUser);
        if (activeSession == null || !activeSession.isAnonymous()) {
            final String token = activeSession != null && activeSession.bearerToken() != null
                    ? activeSession.bearerToken()
                    : defaultAdminToken;
            if (token != null && !token.isBlank()) {
                builder.header("Authorization", "Bearer " + token);
            }
        }
        if (contentType != null && !contentType.isBlank()) {
            builder.header("Content-Type", contentType);
        }
        final HttpRequest.BodyPublisher publisher = rawBody == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(rawBody, StandardCharsets.UTF_8);
        builder.method(method, publisher);
        try {
            final HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            JsonNode parsed = null;
            if (response.body() != null && !response.body().isBlank()) {
                try {
                    parsed = JsonCodec.MAPPER.readTree(response.body());
                } catch (Exception ignored) {
                }
            }
            return new HttpOutcome(response.statusCode(), response.headers(), response.body(), parsed);
        } catch (IOException | InterruptedException failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("HTTP " + method + " " + url + " failed", failure);
        }
    }

    public HttpOutcome get(String pathAndQuery) {
        return request("GET", pathAndQuery, null, null);
    }

    public HttpOutcome postJson(String path, Object body) {
        return request("POST", path, "application/json", JsonCodec.write(body));
    }

    public HttpOutcome putJson(String path, Object body) {
        return request("PUT", path, "application/json", JsonCodec.write(body));
    }

    public HttpOutcome delete(String pathAndQuery) {
        return request("DELETE", pathAndQuery, null, null);
    }

    public <T> T getJson(String path, Class<T> type) {
        final HttpOutcome outcome = get(path);
        assertStatus(200, outcome);
        return readJson(outcome.body(), type);
    }

    public <T> List<T> getList(String path, TypeReference<List<T>> type) {
        final HttpOutcome outcome = get(path);
        assertStatus(200, outcome);
        return JsonCodec.read(outcome.body(), type);
    }

    public <T> T postForDto(String path, Object body, Class<T> type) {
        final HttpOutcome outcome = postJson(path, body);
        assertStatus(200, outcome);
        return readJson(outcome.body(), type);
    }

    public <T> T putForDto(String path, Object body, Class<T> type) {
        final HttpOutcome outcome = putJson(path, body);
        assertStatus(200, outcome);
        return readJson(outcome.body(), type);
    }

    public static <T> T readJson(String json, Class<T> type) {
        return JsonCodec.read(json, type);
    }

    public static void assertStatus(int expected, HttpOutcome outcome) {
        if (outcome.status() != expected) {
            throw new AssertionError("Expected HTTP " + expected + " but got " + outcome.status() + ": " + outcome.body());
        }
    }

    public static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public ProjectBatchDto sendEdit(String user, String modelId, List<EditDto> edits, boolean allowRebase) {
        final UserSession session = requireSession(user);
        final String batchId = UUID.randomUUID().toString();
        final var request = new BatchRequestDto(batchId, session.epoch(), session.revision(), edits)
                .head(session.head())
                .allowRebase(allowRebase);
        final HttpOutcome outcome = postJson(branchPath(session.branch(), "/working-copy/models/" + enc(modelId) + "/edits"), request);
        session.recordBatch(modelId, request, null);
        if (outcome.status() != 200) {
            throw new LastRequestFailedException(outcome);
        }
        final ProjectBatchDto batch = readJson(outcome.body(), ProjectBatchDto.class);
        session.recordBatch(modelId, request, batch);
        session.updateState(session.branch(), batch.getState());
        return batch;
    }

    /**
     * Marker exception used internally when a step checks or allows failed HTTP responses to be asserted by Subsequent Then steps.
     */
    public static final class LastRequestFailedException extends RuntimeException {
        private final HttpOutcome outcome;

        public LastRequestFailedException(HttpOutcome outcome) {
            super("HTTP " + outcome.status() + ": " + outcome.body());
            this.outcome = outcome;
        }

        public HttpOutcome outcome() {
            return outcome;
        }
    }
}
