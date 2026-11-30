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

import lombok.Getter;
import org.openrewrite.Recipe;

import java.util.Arrays;
import java.util.List;

import static java.util.Collections.emptyList;

/**
 * Adds {@code jackson-datatype-joda} where the Jackson 1 Joda serializers are used, at the version of the Jackson 2
 * artifacts the build already declares or manages, as {@link CodehausDependencyToFasterXML} adds the other Jackson 2
 * artifacts. Decided on the sources as they were before the serializers moved.
 */
public class AddJacksonDatatypeJodaDependency extends Recipe {

    @Getter
    final String displayName = "Add `jackson-datatype-joda` where Jackson Codehaus (legacy) Joda serializers are used";

    @Getter
    final String description = "Adds `com.fasterxml.jackson.datatype:jackson-datatype-joda` to the modules that use " +
                               "the Jackson 1 `JodaSerializers` or `JodaDeserializers`, at the version of the Jackson 2 " +
                               "artifacts the build declares or manages in `dependencyManagement`, or the newest 2.x " +
                               "release when it has none.";

    @Override
    public List<Recipe> getRecipeList() {
        return Arrays.asList(
                new CodehausDependencyToFasterXML.AddJackson2Dependency("com.fasterxml.jackson.datatype", "jackson-datatype-joda",
                        "2.x", "org.codehaus.jackson.map.ext.JodaSerializers$*", emptyList()),
                new CodehausDependencyToFasterXML.AddJackson2Dependency("com.fasterxml.jackson.datatype", "jackson-datatype-joda",
                        "2.x", "org.codehaus.jackson.map.ext.JodaDeserializers$*", emptyList()));
    }
}
