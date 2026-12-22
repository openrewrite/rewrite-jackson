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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

/**
 * Jackson 2 handles Joda types only with {@code JodaModule} registered, which Jackson 1 did without, so this registers
 * it on each Jackson 1 {@code ObjectMapper} created in a file that doesn't already handle Joda. A subclass of
 * {@code ObjectMapper}, which {@code registerModule} would turn into an {@code ObjectMapper}, is marked instead.
 */
@Value
@EqualsAndHashCode(callSuper = false)
public class RegisterJodaModuleOnJackson1Mappers extends Recipe {

    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";
    private static final String JODA_MODULE = "com.fasterxml.jackson.datatype.joda.JodaModule";

    String displayName = "Register `JodaModule` on Jackson Codehaus (legacy) mappers";

    String description = "Jackson 1 handled Joda types by itself, where Jackson 2 needs `JodaModule` of " +
                         "`jackson-datatype-joda` registered on the mapper. Registers it on each Jackson 1 " +
                         "`ObjectMapper` created in a file that registers no `JodaModule` and uses no Jackson 1 Joda " +
                         "serializers, as `new ObjectMapper().registerModule(new JodaModule())`. Marks a subclass of " +
                         "`ObjectMapper` instead.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.and(
                        new UsesType<>(OBJECT_MAPPER, true),
                        Preconditions.not(new UsesType<>(JODA_MODULE, false)),
                        Preconditions.not(new UsesType<>("org.codehaus.jackson.map.ext.JodaSerializers*", false)),
                        Preconditions.not(new UsesType<>("org.codehaus.jackson.map.ext.JodaDeserializers*", false))),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J j = super.visitNewClass(newClass, ctx);
                        if (!(j instanceof J.NewClass)) {
                            return j;
                        }
                        J.NewClass n = (J.NewClass) j;
                        if (n.getBody() != null || !TypeUtils.isAssignableTo(OBJECT_MAPPER, n.getType())) {
                            return n;
                        }
                        if (!TypeUtils.isOfClassType(n.getType(), OBJECT_MAPPER)) {
                            return SearchResult.found(n, "Jackson 1 handled Joda types by itself, where Jackson 2 needs " +
                                                         "com.fasterxml.jackson.datatype.joda.JodaModule of " +
                                                         "com.fasterxml.jackson.datatype:jackson-datatype-joda: register it " +
                                                         "on this mapper with registerModule, if it reads or writes Joda types");
                        }
                        maybeAddImport(JODA_MODULE);
                        // The placeholder's type is Jackson 2's, whose registerModule returns the mapper, as the
                        // call will once the mapper moves to Jackson 2
                        return JavaTemplate.builder("#{any(com.fasterxml.jackson.databind.ObjectMapper)}.registerModule(new JodaModule())")
                                .imports(JODA_MODULE)
                                .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx,
                                        "jackson-datatype-joda", "jackson-databind-2", "jackson-core-2", "jackson-annotations-2"))
                                .build()
                                .apply(getCursor(), n.getCoordinates().replace(), n.withPrefix(n.getPrefix().withWhitespace("")))
                                .withPrefix(n.getPrefix());
                    }
                });
    }
}
