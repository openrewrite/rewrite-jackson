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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Option;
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
 * Jackson 1 serialized and deserialized Joda types by itself, wherever Joda was on the classpath. Jackson 2 needs
 * {@code JodaModule} of {@code jackson-datatype-joda} registered on the mapper, and without it writes a Joda
 * {@code DateTime} as a bean and fails to read one. Registering it on a mapper that never meets a Joda type changes
 * nothing, so this registers it on each Jackson 1 {@code ObjectMapper} created in a file that neither registers
 * {@code JodaModule} nor uses the Jackson 1 Joda serializers, which {@link MigrateJodaModuleRegistration} handles:
 * {@code new ObjectMapper()} becomes {@code new ObjectMapper().registerModule(new JodaModule())}, which returns the
 * mapper in Jackson 2. A subclass of {@code ObjectMapper}, which that call would turn into an {@code ObjectMapper}, is
 * marked instead, and so is every mapper when {@code onlyMark} is set. Meant to run in the modules that depend on Joda,
 * as {@code MigrateJackson1MappersOfJodaModules} does, before the types move to Jackson 2, with
 * {@code AddJodaModuleToJackson1ModulesOfJoda} adding {@code jackson-datatype-joda}.
 */
@Value
@EqualsAndHashCode(callSuper = false)
public class RegisterJodaModuleOnJackson1Mappers extends Recipe {

    private static final String OBJECT_MAPPER = "org.codehaus.jackson.map.ObjectMapper";
    private static final String JODA_MODULE = "com.fasterxml.jackson.datatype.joda.JodaModule";

    @Option(displayName = "Only mark",
            description = "Mark each mapper rather than register `JodaModule` on it. Defaults to `false`.",
            required = false)
    @Nullable
    Boolean onlyMark;

    String displayName = "Register `JodaModule` on Jackson Codehaus (legacy) mappers";

    String description = "Jackson 1 handled Joda types by itself, where Jackson 2 needs `JodaModule` of " +
                         "`jackson-datatype-joda` registered on the mapper. Registers it on each Jackson 1 " +
                         "`ObjectMapper` created in a file that registers no `JodaModule` and uses no Jackson 1 Joda " +
                         "serializers, as `new ObjectMapper().registerModule(new JodaModule())`. Marks a subclass of " +
                         "`ObjectMapper` instead, and every mapper when `onlyMark` is set.";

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
                        if (Boolean.TRUE.equals(onlyMark) || !TypeUtils.isOfClassType(n.getType(), OBJECT_MAPPER)) {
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
