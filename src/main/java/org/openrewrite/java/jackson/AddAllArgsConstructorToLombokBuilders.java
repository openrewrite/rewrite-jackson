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
import org.openrewrite.java.AnnotationMatcher;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Statement;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static java.util.Collections.singleton;

@Getter
public class AddAllArgsConstructorToLombokBuilders extends Recipe {

    private static final String ALL_ARGS_CONSTRUCTOR = "lombok.AllArgsConstructor";
    private static final String BUILDER = "lombok.Builder";
    private static final AnnotationMatcher BUILDER_MATCHER = new AnnotationMatcher("@" + BUILDER);
    private static final List<AnnotationMatcher> CONSTRUCTOR_SOURCES = Arrays.asList(
            new AnnotationMatcher("@" + ALL_ARGS_CONSTRUCTOR),
            new AnnotationMatcher("@lombok.NoArgsConstructor"),
            new AnnotationMatcher("@lombok.RequiredArgsConstructor"),
            new AnnotationMatcher("@lombok.extern.jackson.Jacksonized"));

    String displayName = "Add `@AllArgsConstructor` to Lombok `@Builder` classes";

    String description = "Lombok's `@Builder` generates a package-private all-args constructor when a class declares " +
            "no other constructor. Jackson 2 deserialized such classes through that constructor, but Jackson 3 only " +
            "detects public constructors, so deserializing them fails at runtime. Adding `@AllArgsConstructor` makes " +
            "Lombok generate the same constructor as public.";

    Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(BUILDER, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration cd = super.visitClassDeclaration(classDecl, ctx);
                if (cd.getKind() != J.ClassDeclaration.Kind.Type.Class ||
                        !hasBuilderWithoutLombokConstructor(cd) ||
                        declaresConstructor(cd)) {
                    return cd;
                }
                maybeAddImport(ALL_ARGS_CONSTRUCTOR);
                return JavaTemplate.builder("@AllArgsConstructor")
                        .imports(ALL_ARGS_CONSTRUCTOR)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "lombok"))
                        .build()
                        .apply(updateCursor(cd), cd.getCoordinates().addAnnotation(Comparator.comparing(J.Annotation::getSimpleName)));
            }
        });
    }

    private static boolean hasBuilderWithoutLombokConstructor(J.ClassDeclaration cd) {
        boolean builder = false;
        for (J.Annotation annotation : cd.getLeadingAnnotations()) {
            for (AnnotationMatcher constructorSource : CONSTRUCTOR_SOURCES) {
                if (constructorSource.matches(annotation)) {
                    return false;
                }
            }
            builder |= BUILDER_MATCHER.matches(annotation);
        }
        return builder;
    }

    private static boolean declaresConstructor(J.ClassDeclaration cd) {
        for (Statement statement : cd.getBody().getStatements()) {
            if (statement instanceof J.MethodDeclaration && ((J.MethodDeclaration) statement).isConstructor()) {
                return true;
            }
        }
        return false;
    }
}
