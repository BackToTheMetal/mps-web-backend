package org.mps.server.jbehave.steps;

import java.util.Map;
import java.util.StringJoiner;

import org.jbehave.core.annotations.When;
import org.jbehave.core.model.ExamplesTable;
import org.mps.server.jbehave.ScenarioContext;

/**
 * Low-level HTTP contract steps for invalid pagination, routing errors, and unsupported media type checks.
 */
public final class HttpContractSteps {
    private final ScenarioContext context;

    public HttpContractSteps(ScenarioContext context) {
        this.context = context;
    }

    @When("a client sends GET to \"$path\"")
    public void sendGet(String path) {
        context.get(context.resolvePlaceholders(path));
    }

    @When(value = "a client sends GET to \"$path\" with query: $paramsTable", priority = 10)
    public void sendGetWithQuery(String path, ExamplesTable paramsTable) {
        final String resolvedPath = context.resolvePlaceholders(path);
        final var query = new StringJoiner("&");
        for (final Map<String, String> row : paramsTable.getRows()) {
            query.add(ScenarioContext.enc(row.get("param")) + "=" + ScenarioContext.enc(context.resolvePlaceholders(row.get("value"))));
        }
        context.get(query.length() == 0 ? resolvedPath : resolvedPath + "?" + query);
    }

    @When("a client sends POST to \"$path\" with Content-Type \"$mediaType\" and body \"$rawBody\"")
    public void sendPostRaw(String path, String mediaType, String rawBody) {
        context.request("POST", context.resolvePlaceholders(path), mediaType, context.resolvePlaceholders(rawBody));
    }
}
