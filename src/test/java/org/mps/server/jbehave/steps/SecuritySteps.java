package org.mps.server.jbehave.steps;

import java.util.Arrays;
import java.util.List;

import org.jbehave.core.annotations.Given;
import org.jbehave.core.annotations.Then;
import org.jbehave.core.annotations.When;
import org.jbehave.core.model.ExamplesTable;
import org.mps.server.jbehave.ScenarioContext;
import org.mps.server.jbehave.ScenarioContext.HttpOutcome;
import org.mps.server.jbehave.ScenarioContext.NodeRef;
import org.mps.server.jbehave.TableAssertions;
import org.mps.server.rest.dto.AclEntryDto;
import org.mps.server.rest.dto.AclGrantRequestDto;
import org.mps.server.rest.dto.AclScopeTypeDto;
import org.mps.server.rest.dto.AclSubjectTypeDto;
import org.mps.server.rest.dto.PermissionLevelDto;

import com.fasterxml.jackson.core.type.TypeReference;

/**
 * JBehave steps for JWT sign-in, anonymous access, and hierarchical ACL management.
 */
public final class SecuritySteps {
    private final ScenarioContext context;

    public SecuritySteps(ScenarioContext context) {
        this.context = context;
    }

    @Given("anonymous client")
    public void anonymousClient() {
        context.setAnonymousClient();
    }

    @Given("user $user signs in")
    public void signInWithoutGroups(String user) {
        context.signIn(user, List.of());
    }

    @Given(value = "user $user signs in with groups $groups", priority = 10)
    public void signInWithGroups(String user, String groups) {
        final List<String> parsed = Arrays.stream(groups.split(","))
                .map(String::strip)
                .filter(s -> !s.isBlank())
                .toList();
        context.signIn(user, parsed);
    }

    @When("user $admin grants $permission on repository to user $targetUser")
    public void grantRepoUser(String admin, String permission, String targetUser) {
        grant(admin, new AclGrantRequestDto(
                AclSubjectTypeDto.USER,
                ScenarioContext.principalName(targetUser),
                AclScopeTypeDto.REPOSITORY,
                PermissionLevelDto.valueOf(permission.toUpperCase())));
    }

    @When("user $admin grants $permission on repository to group $groupId")
    public void grantRepoGroup(String admin, String permission, String groupId) {
        grant(admin, new AclGrantRequestDto(
                AclSubjectTypeDto.GROUP,
                groupId,
                AclScopeTypeDto.REPOSITORY,
                PermissionLevelDto.valueOf(permission.toUpperCase())));
    }

    @When("user $admin grants $permission on model $modelRef to user $targetUser")
    public void grantModelUser(String admin, String permission, String modelRef, String targetUser) {
        final String modelId = context.resolveModelId(modelRef);
        grant(admin, new AclGrantRequestDto(
                AclSubjectTypeDto.USER,
                ScenarioContext.principalName(targetUser),
                AclScopeTypeDto.MODEL,
                PermissionLevelDto.valueOf(permission.toUpperCase()))
                .modelId(modelId));
    }

    @When("user $admin grants $permission on folder \"$folder\" in model $modelRef to user $targetUser")
    public void grantFolderUser(String admin, String permission, String folder, String modelRef, String targetUser) {
        final String modelId = context.resolveModelId(modelRef);
        grant(admin, new AclGrantRequestDto(
                AclSubjectTypeDto.USER,
                ScenarioContext.principalName(targetUser),
                AclScopeTypeDto.FOLDER,
                PermissionLevelDto.valueOf(permission.toUpperCase()))
                .modelId(modelId)
                .folderPrefix(folder));
    }

    @When("user $admin grants $permission on root $rootAlias in model $modelRef to user $targetUser")
    public void grantRootUser(String admin, String permission, String rootAlias, String modelRef, String targetUser) {
        final String modelId = context.resolveModelId(modelRef);
        final NodeRef root = context.resolveNode(rootAlias);
        grant(admin, new AclGrantRequestDto(
                AclSubjectTypeDto.USER,
                ScenarioContext.principalName(targetUser),
                AclScopeTypeDto.ROOT,
                PermissionLevelDto.valueOf(permission.toUpperCase()))
                .modelId(modelId)
                .rootId(root.nodeId()));
    }

    @When("user $admin revokes permission $aclAlias")
    public void revokePermission(String admin, String aclAlias) {
        context.session(admin);
        final String aclId = context.resolveAclId(aclAlias);
        context.delete("/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/permissions/" + ScenarioContext.enc(aclId));
    }

    @Then("permissions include: $expectedTable")
    public void assertPermissionsInclude(ExamplesTable expectedTable) {
        final List<AclEntryDto> entries = context.getList(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/permissions",
                new TypeReference<>() {});
        TableAssertions.assertIncludes(expectedTable, entries, (entry, cell) -> switch (cell.getKey()) {
            case "subject" -> TableAssertions.cellEquals(entry.getSubjectId(), cell.getValue(), context);
            case "scope" -> TableAssertions.cellEquals(entry.getScopeType().name(), cell.getValue(), context);
            case "permission" -> TableAssertions.cellEquals(entry.getPermission().name(), cell.getValue(), context);
            case "folder" -> TableAssertions.cellEquals(entry.getFolderPrefix(), cell.getValue(), context);
            default -> throw new IllegalArgumentException("Unsupported permission column: " + cell.getKey());
        }, "Repository permissions");
    }

    private void grant(String admin, AclGrantRequestDto request) {
        context.session(admin);
        final HttpOutcome outcome = context.putJson(
                "/api/repositories/" + ScenarioContext.enc(context.currentRepoId()) + "/permissions",
                request);
        if (outcome.status() == 200) {
            final AclEntryDto saved = ScenarioContext.readJson(outcome.body(), AclEntryDto.class);
            context.registerAclAlias(saved.getSubjectId() + ":" + saved.getScopeType(), saved.getId());
        }
    }
}
