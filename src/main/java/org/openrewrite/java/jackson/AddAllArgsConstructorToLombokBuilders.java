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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.AnnotationMatcher;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.service.AnnotationService;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Statement;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static java.util.Collections.singleton;
import static java.util.stream.Collectors.joining;

@Getter
public class AddAllArgsConstructorToLombokBuilders extends Recipe {

    private static final String ACCESS_LEVEL = "lombok.AccessLevel";
    private static final String ALL_ARGS_CONSTRUCTOR = "lombok.AllArgsConstructor";
    private static final String BUILDER = "lombok.Builder";
    private static final String JSON_CREATOR = "com.fasterxml.jackson.annotation.JsonCreator";
    private static final AnnotationMatcher ALL_ARGS_CONSTRUCTOR_MATCHER = new AnnotationMatcher("@" + ALL_ARGS_CONSTRUCTOR);
    private static final AnnotationMatcher BUILDER_MATCHER = new AnnotationMatcher("@" + BUILDER);
    private static final List<AnnotationMatcher> OTHER_CONSTRUCTOR_SOURCES = Arrays.asList(
            new AnnotationMatcher("@lombok.NoArgsConstructor"),
            new AnnotationMatcher("@lombok.RequiredArgsConstructor"),
            new AnnotationMatcher("@lombok.extern.jackson.Jacksonized"));
    private static final List<String> NON_PUBLIC_ACCESS_LEVELS = Arrays.asList("PACKAGE", "PROTECTED", "PRIVATE", "MODULE");

    String displayName = "Add `@AllArgsConstructor` to Lombok `@Builder` classes";

    String description = "Lombok's `@Builder` generates a package-private all-args constructor when a class declares " +
            "no other constructor. Jackson 2 deserialized such classes through that constructor, but Jackson 3 only " +
            "detects public constructors by default, so deserializing them fails at runtime. Adding `@AllArgsConstructor` " +
            "makes Lombok generate the same constructor as public. A non-public `@AllArgsConstructor` keeps its access " +
            "level and gets `onConstructor_ = @JsonCreator` instead.";

    Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(BUILDER, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration cd = super.visitClassDeclaration(classDecl, ctx);
                if (!buildsThroughAllArgsConstructor(getCursor()) ||
                        service(AnnotationService.class).matches(getCursor(), ALL_ARGS_CONSTRUCTOR_MATCHER)) {
                    return cd;
                }
                maybeAddImport(ALL_ARGS_CONSTRUCTOR);
                return JavaTemplate.builder("@AllArgsConstructor")
                        .imports(ALL_ARGS_CONSTRUCTOR)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "lombok"))
                        .build()
                        .apply(updateCursor(cd), cd.getCoordinates().addAnnotation(Comparator.comparing(J.Annotation::getSimpleName)));
            }

            @Override
            public J.Annotation visitAnnotation(J.Annotation annotation, ExecutionContext ctx) {
                J.Annotation a = super.visitAnnotation(annotation, ctx);
                if (!ALL_ARGS_CONSTRUCTOR_MATCHER.matches(a) ||
                        !hasNonPublicAccessWithoutOnConstructor(a) ||
                        !buildsThroughAllArgsConstructor(getCursor().dropParentUntil(J.ClassDeclaration.class::isInstance))) {
                    return a;
                }
                maybeAddImport(JSON_CREATOR);
                String arguments = a.getArguments().stream()
                        .map(argument -> argument.printTrimmed(getCursor()))
                        .collect(joining(", "));
                return JavaTemplate.builder(arguments + ", onConstructor_ = @JsonCreator")
                        .imports(ACCESS_LEVEL, JSON_CREATOR)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "lombok", "jackson-annotations-2"))
                        .build()
                        .apply(getCursor(), a.getCoordinates().replaceArguments());
            }

            private boolean buildsThroughAllArgsConstructor(Cursor classCursor) {
                J.ClassDeclaration cd = classCursor.getValue();
                AnnotationService annotations = service(AnnotationService.class);
                return cd.getKind() == J.ClassDeclaration.Kind.Type.Class &&
                        annotations.matches(classCursor, BUILDER_MATCHER) &&
                        OTHER_CONSTRUCTOR_SOURCES.stream().noneMatch(source -> annotations.matches(classCursor, source)) &&
                        !declaresConstructor(cd);
            }
        });
    }

    private static boolean hasNonPublicAccessWithoutOnConstructor(J.Annotation allArgsConstructor) {
        if (allArgsConstructor.getArguments() == null) {
            return false;
        }
        boolean nonPublic = false;
        for (Expression argument : allArgsConstructor.getArguments()) {
            if (!(argument instanceof J.Assignment) || !(((J.Assignment) argument).getVariable() instanceof J.Identifier)) {
                continue;
            }
            J.Assignment assignment = (J.Assignment) argument;
            String attribute = ((J.Identifier) assignment.getVariable()).getSimpleName();
            if (attribute.startsWith("onConstructor")) {
                return false;
            }
            nonPublic |= "access".equals(attribute) &&
                    assignment.getAssignment() instanceof J.FieldAccess &&
                    NON_PUBLIC_ACCESS_LEVELS.contains(((J.FieldAccess) assignment.getAssignment()).getSimpleName());
        }
        return nonPublic;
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
