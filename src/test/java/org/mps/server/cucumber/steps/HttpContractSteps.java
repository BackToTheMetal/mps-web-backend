package org.mps.server.cucumber.steps;

import java.util.Map;
import java.util.StringJoiner;

import io.cucumber.java.en.When;
import io.cucumber.datatable.DataTable;
import org.mps.server.cucumber.ScenarioContext;
import org.mps.server.cucumber.TableAssertions;

/**
 * Low-level HTTP contract steps for invalid pagination, routing errors, and unsupported media type checks.
 */
public final class HttpContractSteps {
    private final ScenarioContext context;

    public HttpContractSteps(ScenarioContext context) {
        this.context = context;
    }

    @When("a client sends GET to {string}")
    public void sendGet(String path) {
        context.get(context.resolvePlaceholders(path));
    }

    @When("a client sends GET to {string} with query:")
    public void sendGetWithQuery(String path, DataTable paramsTable) {
        final String resolvedPath = context.resolvePlaceholders(path);
        final var query = new StringJoiner("&");
        for (final Map<String, String> row : TableAssertions.rows(paramsTable)) {
            query.add(ScenarioContext.enc(row.get("param")) + "=" + ScenarioContext.enc(context.resolvePlaceholders(row.get("value"))));
        }
        context.get(query.length() == 0 ? resolvedPath : resolvedPath + "?" + query);
    }

    @When("^a client sends POST to \"([^\"]*)\" with Content-Type \"([^\"]*)\" and body \"(.*)\"$")
    public void sendPostRaw(String path, String mediaType, String rawBody) {
        context.request("POST", context.resolvePlaceholders(path), mediaType, context.resolvePlaceholders(rawBody));
    }
}
