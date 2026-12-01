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
import org.openrewrite.*;

import java.util.*;

import static java.util.Collections.emptyList;

@Value
@EqualsAndHashCode(callSuper = false)
public class CodehausDependencyToFasterXML extends Recipe {

    @Option(displayName = "Codehaus Jackson version",
            description = "The version of Codehaus Jackson to replace.",
            example = "2.x",
            required = false)
    @Nullable
    String version;

    String displayName = "Migrate dependencies from Jackson Codehaus (legacy) to FasterXML";

    String description = "Replace Codehaus Jackson dependencies, including the `-lgpl` artifacts and the `jackson-jaxrs`, " +
                         "`jackson-xc`, `jackson-smile` and `jackson-mrbean` companion modules, with their FasterXML " +
                         "Jackson 2 counterparts. Where a module uses Jackson 1 types that reach it transitively, or " +
                         "from an artifact other than the one that declares them, adds the Jackson 2 artifact that " +
                         "holds their counterparts, in the scope the types are used in and at the version of the " +
                         "Jackson 2 artifacts the build already has, if any, such as `jackson-datatype-joda` where the " +
                         "Jackson 1 Joda serializers are used. Upgrades Jackson 2 artifacts below 2.6 to " +
                         "2.6.7, the oldest release with the API the migrated code uses. Carries the swap into the `maven-shade-plugin` " +
                         "and `maven-assembly-plugin` configuration of the modules it changes.";

    static final String CODEHAUS = "org.codehaus.jackson";

    /**
     * The oldest Jackson 2 the migrated code compiles against: it calls {@code ObjectMapper.readerFor}, which Jackson 2
     * has from 2.6.
     */
    static final String MINIMUM_JACKSON_2 = "2.6";

    /**
     * The Jackson 2 version a build below {@link #MINIMUM_JACKSON_2} is upgraded to: the last 2.6 release, which every
     * Jackson 2 artifact the migration adds or swaps to has.
     */
    static final String MINIMUM_JACKSON_2_RELEASE = "2.6.7";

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
     * Each Jackson 2 artifact, and the types whose use calls for it: the Jackson 1 types whose counterparts it holds,
     * since the dependency is decided on the sources as they were before the types moved, and the Jackson 2 types.
     */
    private static final String[][] USAGES = {
            {"com.fasterxml.jackson.core", "jackson-databind",
                    "org.codehaus.jackson.map..*",
                    "org.codehaus.jackson.node..*",
                    "org.codehaus.jackson.schema..*",
                    "org.codehaus.jackson.JsonNode",
                    "org.codehaus.jackson.type.JavaType",
                    "org.codehaus.jackson.util.TokenBuffer",
                    "com.fasterxml.jackson.databind..*"},
            {"com.fasterxml.jackson.core", "jackson-core",
                    "org.codehaus.jackson.*",
                    "org.codehaus.jackson.format..*",
                    "org.codehaus.jackson.impl..*",
                    "org.codehaus.jackson.io..*",
                    "org.codehaus.jackson.sym..*",
                    "org.codehaus.jackson.util..*",
                    "org.codehaus.jackson.type.TypeReference",
                    "com.fasterxml.jackson.core..*"},
            {"com.fasterxml.jackson.core", "jackson-annotations",
                    "org.codehaus.jackson.annotate..*",
                    "com.fasterxml.jackson.annotation..*"},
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
        List<Recipe> recipes = new ArrayList<>();
        recipes.add(new UpgradeJackson2ToMinimumVersion());
        recipes.add(new RemoveJackson1WhereJackson2Declared());
        String newVersion = version == null ? "2.x" : version;
        for (String[] artifact : ARTIFACTS) {
            recipes.add(new ChangeJackson1Dependency(artifact[0], artifact[1], artifact[2], newVersion));
        }
        recipes.add(new ChangeJackson1PackagingReferences());
        // jackson-databind brings jackson-core and jackson-annotations, so a module that needs it needs neither added.
        // They are added before it: once a POM of a multi-module build is given jackson-databind in the test scope,
        // AddDependency no longer adds jackson-annotations to its compile scope.
        List<String> databind = Arrays.asList(USAGES[0]).subList(2, USAGES[0].length);
        List<String[]> usages = new ArrayList<>(Arrays.asList(USAGES).subList(1, USAGES.length));
        usages.add(2, USAGES[0]);
        for (String[] usage : usages) {
            boolean broughtByDatabind = "jackson-core".equals(usage[1]) || "jackson-annotations".equals(usage[1]);
            for (int i = 2; i < usage.length; i++) {
                recipes.add(new AddJackson2Dependency(usage[0], usage[1], newVersion, usage[i],
                        broughtByDatabind ? databind : emptyList()));
            }
        }
        recipes.add(new AlignJacksonCoreAndAnnotationsWithDatabind());
        return recipes;
    }
}
