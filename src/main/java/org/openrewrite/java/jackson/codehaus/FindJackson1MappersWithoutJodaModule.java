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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

/**
 * Jackson 1 serialized and deserialized Joda types by itself, wherever Joda was on the classpath. Jackson 2 needs
 * {@code JodaModule} of {@code jackson-datatype-joda} registered on the mapper, and without it writes a Joda
 * {@code DateTime} as a bean and fails to read one. Marks each Jackson 1 {@code ObjectMapper} created in a file that
 * neither registers {@code JodaModule} nor uses the Jackson 1 Joda serializers, which
 * {@link MigrateJodaModuleRegistration} handles. Meant to run in the modules that depend on Joda, as
 * {@code FindJackson1MappersOfJodaModules} does.
 */
public class FindJackson1MappersWithoutJodaModule extends Recipe {

    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) mappers that Jackson 2 needs `JodaModule` for";

    @Getter
    final String description = "Jackson 1 handled Joda types by itself, where Jackson 2 needs `JodaModule` of " +
                               "`jackson-datatype-joda` registered on the mapper. Marks each Jackson 1 `ObjectMapper` " +
                               "created in a file that registers no `JodaModule` and uses no Jackson 1 Joda serializers.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.and(
                        new UsesType<>(OBJECT_MAPPER, true),
                        Preconditions.not(new UsesType<>("com.fasterxml.jackson.datatype.joda.JodaModule", false)),
                        Preconditions.not(new UsesType<>("org.codehaus.jackson.map.ext.JodaSerializers*", false)),
                        Preconditions.not(new UsesType<>("org.codehaus.jackson.map.ext.JodaDeserializers*", false))),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J.NewClass n = super.visitNewClass(newClass, ctx);
                        if (n.getBody() == null && TypeUtils.isAssignableTo(OBJECT_MAPPER, n.getType())) {
                            return SearchResult.found(n, "Jackson 1 handled Joda types by itself, where Jackson 2 needs " +
                                                         "com.fasterxml.jackson.datatype.joda.JodaModule of " +
                                                         "com.fasterxml.jackson.datatype:jackson-datatype-joda: register it " +
                                                         "on this mapper with registerModule, if it reads or writes Joda types");
                        }
                        return n;
                    }
                });
    }
}
