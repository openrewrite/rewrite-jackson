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
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.Set;

import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;

public class MigrateRegisterKotlinModule extends Recipe {

    private static final String KOTLIN_PACKAGE = "com.fasterxml.jackson.module.kotlin";
    private static final MethodMatcher REGISTER_KOTLIN_MODULE =
            new MethodMatcher(KOTLIN_PACKAGE + ".ExtensionsKt registerKotlinModule(..)");
    private static final MethodMatcher JACKSON_OBJECT_MAPPER =
            new MethodMatcher(KOTLIN_PACKAGE + ".ExtensionsKt jacksonObjectMapper()");
    private static final String OBJECT_MAPPER = "com.fasterxml.jackson.databind.ObjectMapper";

    @Getter
    final String displayName = "Register the Kotlin module with `registerModule(kotlinModule())`";

    @Getter
    final String description = "Jackson 3 has no `registerKotlinModule()` extension, as its mappers are immutable. " +
            "This recipe rewrites it to the `registerModule(kotlinModule())` it stands for, which " +
            "`MigrateMapperSettersToBuilder` then moves to the mapper's builder.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesMethod<>(REGISTER_KOTLIN_MODULE), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation mi = super.visitMethodInvocation(method, ctx);
                JavaType.Method type = mi.getMethodType();
                // From Java the receiver is an argument of `ExtensionsKt`, which Jackson 3 users don't call
                if (!REGISTER_KOTLIN_MODULE.matches(mi) || type == null || mi.getSelect() == null ||
                        !TypeUtils.isAssignableTo(OBJECT_MAPPER, mi.getSelect().getType())) {
                    return mi;
                }
                // `jacksonObjectMapper()` already registers it, and a second registration of a module is ignored
                if (JACKSON_OBJECT_MAPPER.matches(mi.getSelect()) && mi.getArguments().get(0) instanceof J.Empty) {
                    maybeRemoveImport(KOTLIN_PACKAGE + ".registerKotlinModule");
                    return ((J.MethodInvocation) mi.getSelect()).withPrefix(mi.getPrefix());
                }

                JavaType initializerType = type.getParameterTypes().size() > 1 ?
                        type.getParameterTypes().get(1) : JavaType.ShallowClass.build("kotlin.jvm.functions.Function1");
                JavaType.Method kotlinModuleType = type
                        .withName("kotlinModule")
                        .withReturnType(JavaType.ShallowClass.build(KOTLIN_PACKAGE + ".KotlinModule"))
                        .withParameterNames(singletonList("initializer"))
                        .withParameterTypes(singletonList(initializerType));
                J.MethodInvocation kotlinModule = new J.MethodInvocation(
                        Tree.randomId(),
                        Space.EMPTY,
                        Markers.EMPTY,
                        null,
                        null,
                        mi.getName().withId(Tree.randomId()).withPrefix(Space.EMPTY)
                                .withSimpleName("kotlinModule").withType(kotlinModuleType),
                        mi.getPadding().getArguments(),
                        kotlinModuleType);

                JavaType.Method registerModuleType = registerModuleType(type);
                maybeRemoveImport(KOTLIN_PACKAGE + ".registerKotlinModule");
                maybeAddImport(KOTLIN_PACKAGE + ".kotlinModule", false);
                return mi
                        .withName(mi.getName().withSimpleName("registerModule").withType(registerModuleType))
                        .withMethodType(registerModuleType)
                        .getPadding().withArguments(JContainer.build(Space.EMPTY,
                                singletonList(JRightPadded.build((Expression) kotlinModule)), Markers.EMPTY));
            }
        });
    }

    private static JavaType.Method registerModuleType(JavaType.Method registerKotlinModule) {
        JavaType.FullyQualified objectMapper = TypeUtils.asFullyQualified(registerKotlinModule.getParameterTypes().get(0));
        if (objectMapper != null) {
            for (JavaType.Method m : objectMapper.getMethods()) {
                if ("registerModule".equals(m.getName()) && m.getParameterTypes().size() == 1) {
                    return m;
                }
            }
        }
        return registerKotlinModule
                .withName("registerModule")
                .withDeclaringType(JavaType.ShallowClass.build(OBJECT_MAPPER))
                .withParameterNames(singletonList("module"))
                .withParameterTypes(singletonList(JavaType.ShallowClass.build("com.fasterxml.jackson.databind.Module")));
    }
}
