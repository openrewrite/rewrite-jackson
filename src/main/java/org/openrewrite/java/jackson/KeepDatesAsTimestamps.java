/*
 * Copyright 2026 the original author or authors.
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
package org.openrewrite.java.jackson;

import lombok.Getter;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesField;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.TypeUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static java.util.Collections.singleton;

public class KeepDatesAsTimestamps extends Recipe {

    private static final String OBJECT_MAPPER = "com.fasterxml.jackson.databind.ObjectMapper";
    private static final String SERIALIZATION_FEATURE = "com.fasterxml.jackson.databind.SerializationFeature";
    private static final String WRITE_DATES_AS_TIMESTAMPS = "WRITE_DATES_AS_TIMESTAMPS";
    private static final String WRITE_DURATIONS_AS_TIMESTAMPS = "WRITE_DURATIONS_AS_TIMESTAMPS";
    private static final String JAVA_TIME_MODULE = "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule";
    private static final MethodMatcher REGISTER_MODULE = new MethodMatcher(OBJECT_MAPPER + " registerModule(..)");
    private static final MethodMatcher SET_DATE_FORMAT = new MethodMatcher(OBJECT_MAPPER + " setDateFormat(..)");

    @Getter
    final String displayName = "Keep writing dates and durations as timestamps";

    @Getter
    final String description = "Jackson 3 disables `SerializationFeature.WRITE_DATES_AS_TIMESTAMPS` and " +
            "`SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS` by default, so dates and durations are written as " +
            "ISO-8601 strings instead of timestamps. This recipe enables these features on mappers created with a plain " +
            "constructor such as `new ObjectMapper()` that register `JavaTimeModule`, so their JSON output stays the same. " +
            "A feature the file already configures is left alone, and so are dates when the file sets a date format.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.and(new UsesType<>(JAVA_TIME_MODULE, false), new UsesMethod<>(REGISTER_MODULE)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        if (!REGISTER_MODULE.matches(m) || m.getSelect() == null ||
                            m.getArguments().stream().noneMatch(arg -> TypeUtils.isOfClassType(arg.getType(), JAVA_TIME_MODULE)) ||
                            !isCreatedHere(m.getSelect())) {
                            return m;
                        }
                        JavaSourceFile sourceFile = getCursor().firstEnclosingOrThrow(JavaSourceFile.class);
                        List<String> features = new ArrayList<>();
                        if (!configures(sourceFile, WRITE_DATES_AS_TIMESTAMPS, ctx) &&
                            new UsesMethod<>(SET_DATE_FORMAT).visit(sourceFile, ctx) == sourceFile) {
                            features.add(WRITE_DATES_AS_TIMESTAMPS);
                        }
                        if (!configures(sourceFile, WRITE_DURATIONS_AS_TIMESTAMPS, ctx)) {
                            features.add(WRITE_DURATIONS_AS_TIMESTAMPS);
                        }
                        if (features.isEmpty()) {
                            return m;
                        }
                        maybeAddImport(SERIALIZATION_FEATURE);
                        String template = "#{any(" + OBJECT_MAPPER + ")}.enable(SerializationFeature." +
                                          String.join(", SerializationFeature.", features) + ")";
                        return JavaTemplate.builder(template)
                                .imports(SERIALIZATION_FEATURE)
                                .javaParser(JavaParser.fromJavaVersion()
                                        .classpathFromResources(ctx, "jackson-annotations-2", "jackson-core-2", "jackson-databind-2"))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m);
                    }

                    // A mapper that comes from elsewhere, such as Spring Boot's, may already write dates as strings
                    private boolean isCreatedHere(Expression select) {
                        Expression root = select;
                        while (root instanceof J.MethodInvocation && ((J.MethodInvocation) root).getSelect() != null) {
                            root = ((J.MethodInvocation) root).getSelect();
                        }
                        return MigrateMapperSettersToBuilder.createsJacksonMapper(root) ||
                               MigrateMapperSettersToBuilder.holdsJacksonMapper(root, getCursor());
                    }
                });
    }

    private static boolean configures(JavaSourceFile sourceFile, String feature, ExecutionContext ctx) {
        return new UsesField<>(SERIALIZATION_FEATURE, feature).visit(sourceFile, ctx) != sourceFile;
    }
}
