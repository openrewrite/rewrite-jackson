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
                         "serializers are used, at the version of the Jackson 2 artifacts the build already has, if any. " +
                         "Carries the swap into the `maven-shade-plugin` and `maven-assembly-plugin` configuration of " +
                         "the modules it changes.";

    static final String CODEHAUS = "org.codehaus.jackson";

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
    private static final String[][] USAGES = {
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
        for (String[] artifact : ARTIFACTS) {
            recipes.add(new ChangeDependency(CODEHAUS, artifact[0], artifact[1], artifact[2], newVersion,
                    null, null, null));
        }
        recipes.add(new ChangeJackson1PackagingReferences());
        for (String[] usage : USAGES) {
            for (int i = 2; i < usage.length; i++) {
                recipes.add(new AddDependency(usage[0], usage[1], newVersion, null, usage[i],
                        null, familyPattern(usage[1]), null, null, null, null, null, null, true));
            }
        }
        return recipes;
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
