package org.mps.server.model;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;

@AnalyzeClasses(packages = "org.mps.server", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule model_has_no_outer_dependencies = noClasses().that().resideInAPackage("org.mps.server.model..").should().dependOnClassesThat().resideInAnyPackage(
                    "org.mps.server.rest..", "org.mps.server.repository..", "org.mps.server.service..", "org.mps.server.mps..", "org.mps.server.plugins..",
                    "org.mps.server.config..", "org.springframework..", "jetbrains.mps..", "org.jetbrains.mps..");

    @ArchTest
    static final ArchRule controllers_depend_only_on_service_and_api_dtos = noClasses().that().resideInAPackage("org.mps.server.rest.controller..")
            .should().dependOnClassesThat().resideInAnyPackage("org.mps.server.repository..", "org.mps.server.mps..", "org.mps.server.plugins..");

    @ArchTest
    static final ArchRule mps_core_is_isolated_from_controllers_repository_and_plugins = noClasses().that().resideInAPackage("org.mps.server.mps..")
            .should().dependOnClassesThat().resideInAnyPackage("org.mps.server.rest.controller..", "org.mps.server.rest.advice..", "org.mps.server.rest.api..",
                    "org.mps.server.repository..", "org.mps.server.service..", "org.mps.server.plugins..");

    @ArchTest
    static final ArchRule repository_is_isolated_from_rest_service_and_mps = noClasses().that().resideInAPackage("org.mps.server.repository..")
            .should().dependOnClassesThat().resideInAnyPackage("org.mps.server.rest..", "org.mps.server.service..", "org.mps.server.mps..", "org.mps.server.plugins..");

    @ArchTest
    static final ArchRule no_cyclic_package_dependencies = slices().assignedFrom(new SliceAssignment() {
                @Override
                public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
                    final String pkg = javaClass.getPackageName();
                    if (!pkg.startsWith("org.mps.server.")) {
                        return SliceIdentifier.ignore();
                    }
                    final String suffix = pkg.substring("org.mps.server.".length());
                    if (suffix.startsWith("rest.")) {
                        final String restSub = suffix.substring("rest.".length());
                        final int dot = restSub.indexOf('.');
                        return SliceIdentifier.of("rest." + (dot == -1 ? restSub : restSub.substring(0, dot)));
                    }
                    final int dot = suffix.indexOf('.');
                    return SliceIdentifier.of(dot == -1 ? suffix : suffix.substring(0, dot));
                }

                @Override
                public String getDescription() {
                    return "architectural layer packages";
                }
            }).should().beFreeOfCycles();
}
