/*
 * Copyright 2025 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.java.jackson.codehaus;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.Option;
import org.openrewrite.Recipe;
import org.openrewrite.java.dependencies.AddDependency;
import org.openrewrite.java.dependencies.ChangeDependency;
import org.openrewrite.java.dependencies.UpgradeDependencyVersion;
import org.openrewrite.java.dependencies.UpgradeTransitiveDependencyVersion;
import org.openrewrite.java.dependencies.search.ModuleHasDependency;

import java.util.ArrayList;
import java.util.List;

@Value
@EqualsAndHashCode(callSuper = false)
public class CodehausDependencyToFasterXML extends Recipe {

    @Option(displayName = "Jackson 2 version",
            description = "The version of the FasterXML Jackson 2 artifacts that replace the Codehaus Jackson ones, " +
                          "and of those added where nothing in the build manages them. Defaults to `2.x`.",
            example = "2.x",
            required = false)
    @Nullable
    String version;

    String displayName = "Migrate dependencies from Jackson Codehaus (legacy) to FasterXML";

    String description = "Replace Codehaus Jackson dependencies, including the `-lgpl` artifacts and the `jackson-jaxrs`, " +
                         "`jackson-xc`, `jackson-smile` and `jackson-mrbean` companion modules, with their FasterXML " +
                         "Jackson 2 counterparts. Where a module uses Jackson 1 types that reach it transitively, or " +
                         "from an artifact other than the one that declares them, adds the Jackson 2 artifact that " +
                         "holds their counterparts, such as `jackson-datatype-joda` where the Jackson 1 Joda " +
                         "serializers are used or Joda types meet a Jackson 1 `ObjectMapper`, at the version of the " +
                         "Jackson 2 artifacts the build already has, if any. Raises Jackson 2 below 2.6 in the modules " +
                         "that use Jackson 1 to 2.6.7, the oldest that has the API the migrated code calls, and aligns " +
                         "the Jackson 2 artifacts of each Maven module with those of the modules it depends on, as " +
                         "Gradle would resolve them. Leaves the version of what a Spring dependency management plugin " +
                         "or a parent manages to it. Carries the swap into the `maven-shade-plugin` and " +
                         "`maven-assembly-plugin` configuration of the modules it changes. Marks a " +
                         "`maven-plugin-plugin` too old to read the Jackson 2 it brings, and a `jackson-datatype-joda` " +
                         "that depends on a newer joda-time than the module resolves, where the build fails on such a " +
                         "conflict of dependency versions.";

    static final String CODEHAUS = "org.codehaus.jackson";

    /**
     * The last 2.6 release that every Jackson 2 artifact has, so that artifacts added at the version of the others resolve.
     */
    private static final String MINIMUM = "2.6.7";

    /**
     * Each Jackson 1 artifact and the Jackson 2 artifact that replaces it.
     */
    static final String[][] ARTIFACTS = {
            {"jackson-core-asl", "com.fasterxml.jackson.core", "jackson-core"},
            {"jackson-core-lgpl", "com.fasterxml.jackson.core", "jackson-core"},
            {"jackson-mapper-asl", "com.fasterxml.jackson.core", "jackson-databind"},
            {"jackson-mapper-lgpl", "com.fasterxml.jackson.core", "jackson-databind"},
            {"jackson-jaxrs", "com.fasterxml.jackson.jaxrs", "jackson-jaxrs-json-provider"},
            {"jackson-xc", "com.fasterxml.jackson.module", "jackson-module-jaxb-annotations"},
            {"jackson-smile", "com.fasterxml.jackson.dataformat", "jackson-dataformat-smile"},
            {"jackson-mrbean", "com.fasterxml.jackson.module", "jackson-module-mrbean"}
    };

    /**
     * Each Jackson 2 artifact, and the Jackson 1 types whose counterparts it holds. {@link AddDependency} checks
     * {@code onlyIfUsing} on the sources as they were before the types moved, so it names the Jackson 1 types.
     * {@code jackson-databind} comes first: it brings {@code jackson-core} and {@code jackson-annotations}, which
     * are then added only where nothing brings them.
     */
    static final String[][] USAGES = {
            {"com.fasterxml.jackson.core", "jackson-databind",
                    "org.codehaus.jackson.map..*",
                    "org.codehaus.jackson.node..*",
                    "org.codehaus.jackson.schema..*",
                    "org.codehaus.jackson.JsonNode",
                    "org.codehaus.jackson.type.JavaType",
                    "org.codehaus.jackson.util.TokenBuffer"},
            {"com.fasterxml.jackson.core", "jackson-core",
                    "org.codehaus.jackson.*",
                    "org.codehaus.jackson.format..*",
                    "org.codehaus.jackson.impl..*",
                    "org.codehaus.jackson.io..*",
                    "org.codehaus.jackson.sym..*",
                    "org.codehaus.jackson.util..*",
                    "org.codehaus.jackson.type.TypeReference"},
            {"com.fasterxml.jackson.core", "jackson-annotations",
                    "org.codehaus.jackson.annotate..*"},
            {"com.fasterxml.jackson.jaxrs", "jackson-jaxrs-json-provider",
                    "org.codehaus.jackson.jaxrs..*"},
            {"com.fasterxml.jackson.module", "jackson-module-jaxb-annotations",
                    "org.codehaus.jackson.xc..*"},
            {"com.fasterxml.jackson.dataformat", "jackson-dataformat-smile",
                    "org.codehaus.jackson.smile..*"},
            {"com.fasterxml.jackson.module", "jackson-module-mrbean",
                    "org.codehaus.jackson.mrbean..*"},
            {"com.fasterxml.jackson.datatype", "jackson-datatype-joda",
                    "org.codehaus.jackson.map.ext.JodaSerializers$*",
                    "org.codehaus.jackson.map.ext.JodaDeserializers$*"}
    };

    @Override
    public List<Recipe> getRecipeList() {
        String newVersion = version == null ? "2.x" : version;
        List<Recipe> recipes = new ArrayList<>();
        // The code the migration produces calls Jackson 2 API that arrived in 2.6, such as ObjectMapper#readerFor
        recipes.add(new InModulesWith(new UpgradeDependencyVersion("com.fasterxml.jackson*", "*", MINIMUM, null, null, null),
                usesJackson1()));
        for (String[] artifact : ARTIFACTS) {
            // Under a parent that stays on Jackson 1, the managed Jackson 1 isn't swapped, so the Jackson 2 artifact
            // gets a version of its own rather than relying on a swapped management that never comes
            recipes.add(new InModulesWith(new ChangeDependency(CODEHAUS, artifact[0], artifact[1], artifact[2], newVersion,
                    null, null, false), new UnderParentKeptOnJackson1()));
            recipes.add(new ChangeDependency(CODEHAUS, artifact[0], artifact[1], artifact[2], newVersion,
                    null, null, null));
        }
        recipes.add(new ChangeJackson1PackagingReferences());
        // Before the adds raise a version property that jackson-annotations shares. From 2.20 on it has no release at
        // the version of the others, so the property is only raised once jackson-annotations no longer uses it
        recipes.add(new InModulesWith(new org.openrewrite.maven.UpgradeDependencyVersion("com.fasterxml.jackson.core",
                "jackson-annotations", newVersion, null, null, null), declaresJackson1()));
        for (String[] usage : USAGES) {
            for (int i = 2; i < usage.length; i++) {
                recipes.add(inModulesNotTakingFromManagementWhatSwapsTo(usage[0], usage[1], new AddDependency(usage[0], usage[1],
                        newVersion, null, usage[i], null, familyPattern(usage[1]), null, null, null, null, null, null, true)));
            }
        }
        // Where Jackson 1 only arrives transitively beside an older jackson-databind, the adds above take that
        // jackson-databind rather than add their own, so it is raised to the minimum instead
        recipes.add(new InModulesWith(new UpgradeTransitiveDependencyVersion("com.fasterxml.jackson*", "*", MINIMUM,
                null, null, null, null, null, null, null, null),
                usesJackson1(), declaresNoJackson1(), databindBelowMinimum()));
        // MigrateJackson1MappersOfJodaModules registers JodaModule on the Jackson 1 mappers of these modules
        recipes.add(new InModulesWith(new AddDependency("com.fasterxml.jackson.datatype", "jackson-datatype-joda",
                newVersion, null, "org.codehaus.jackson.map.ObjectMapper", null, "com.fasterxml.jackson*",
                null, null, null, null, null, null, true),
                new ModuleHasDependency("joda-time", "joda-time", null, null, null, null)));
        // Raises what was added at the version of the older transitive Jackson 2, and the jackson-core that is
        // brought nearer than jackson-databind brings its own, which fails at runtime beside jackson-databind 2.6.7
        recipes.add(new InModulesWith(new UpgradeDependencyVersion("com.fasterxml.jackson*", "*", MINIMUM, null, null, null),
                usesJackson1(), declaresNoJackson1(), databindBelowMinimum()));
        recipes.add(new InModulesWith(new UpgradeTransitiveDependencyVersion("com.fasterxml.jackson.core", "jackson-core",
                MINIMUM, null, null, null, null, null, null, null, null),
                usesJackson1(), declaresNoJackson1(), databindBelowMinimum()));
        recipes.add(new AlignJackson2AcrossMigratedModules(newVersion));
        recipes.add(new LeaveJackson2VersionsToSpringDependencyManagement());
        recipes.add(new MoveAddedDependenciesAheadOfTasks());
        recipes.add(new FindPluginToolsThatCantReadJackson2());
        recipes.add(new FindBytecodeChecksThatRejectJackson2());
        recipes.add(new InModulesWith(new FindJodaTimeOlderThanJacksonDatatypeJodaNeeds(), usesJackson1()));
        return recipes;
    }

    /**
     * Adds a Jackson 2 artifact only in the modules that don't take, outside their tests, a Jackson 1 artifact whose
     * swap brings it from a parent's management. The swap gives those modules the artifact, but the add can't see it.
     */
    private static Recipe inModulesNotTakingFromManagementWhatSwapsTo(String groupId, String artifactId, AddDependency add) {
        List<String> swapsTo = new ArrayList<>();
        for (String[] artifact : ARTIFACTS) {
            if (swapBrings(artifact, groupId, artifactId)) {
                swapsTo.add(artifact[0]);
            }
        }
        return swapsTo.isEmpty() ? add : new InModulesWith(add, new WithoutJackson1FromManagement(swapsTo));
    }

    /**
     * Whether the Jackson 2 counterpart of a Jackson 1 artifact is, or depends on, the given Jackson 2 artifact. Every
     * counterpart but {@code jackson-core}'s and {@code jackson-dataformat-smile}'s builds on {@code jackson-databind},
     * which brings {@code jackson-core} and {@code jackson-annotations}.
     */
    private static boolean swapBrings(String[] artifact, String groupId, String artifactId) {
        if (artifact[1].equals(groupId) && artifact[2].equals(artifactId)) {
            return true;
        }
        if (!"com.fasterxml.jackson.core".equals(groupId) || artifact[0].startsWith("jackson-core-")) {
            return false;
        }
        return "jackson-core".equals(artifactId) || !"jackson-smile".equals(artifact[0]);
    }

    private static ModuleHasDependency usesJackson1() {
        return new ModuleHasDependency(CODEHAUS, "*", null, null, null, null);
    }

    private static ModuleHasDependency declaresNoJackson1() {
        return new ModuleHasDependency(CODEHAUS, "*", null, null, true, true);
    }

    private static ModuleHasDependency declaresJackson1() {
        return new ModuleHasDependency(CODEHAUS, "*", null, null, true, null);
    }

    private static ModuleHasDependency databindBelowMinimum() {
        return new ModuleHasDependency("com.fasterxml.jackson.core", "jackson-databind", null, "(,2.6)", null, null);
    }

    /**
     * Aligns an added artifact with the Jackson 2 artifacts the build already has. From 2.20 on, {@code
     * jackson-annotations} drops the patch number (2.21 beside 2.21.0), so the version of the others doesn't
     * resolve for it, and it takes the newest 2.x of its own.
     */
    private static @Nullable String familyPattern(String artifactId) {
        return "jackson-annotations".equals(artifactId) ? null : "com.fasterxml.jackson*";
    }
}
