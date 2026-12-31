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
import org.openrewrite.*;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.TypeUtils;

import java.util.Set;

import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.*;

public class KeepParameterNamesDetection extends Recipe {

    private static final String MAPPER_FEATURE = "com.fasterxml.jackson.databind.MapperFeature";
    private static final String DETECT_PARAMETER_NAMES = "DETECT_PARAMETER_NAMES";

    private static final MethodMatcher KOTLIN_OBJECT_MAPPER = new MethodMatcher("com.fasterxml.jackson.module.kotlin.ExtensionsKt jacksonObjectMapper(..)");

    // Jackson 2 lacks the feature
    private static final String MAPPER_FEATURE_STUB =
            "package com.fasterxml.jackson.databind; public enum MapperFeature { " + DETECT_PARAMETER_NAMES + " }";

    @Getter
    final String displayName = "Keep detecting constructor parameter names with the Jackson 2 defaults";

    @Getter
    final String description = "Jackson 3 builds in what `ParameterNamesModule` did, as `MapperFeature.DETECT_PARAMETER_NAMES`, but its " +
            "Jackson 2 defaults disable that feature. This recipe enables it where the code registers that module " +
            "on a mapper or builder it creates, or finds its modules with the module on the classpath, so classes are still created " +
            "through their constructors. The feature only exists in Jackson 3, so the code compiles once it is migrated.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                new UsesMethod<>(REGISTER_MODULE),
                new UsesMethod<>(ADD_MODULE),
                new UsesMethod<>(FIND_AND_REGISTER_MODULES),
                new UsesMethod<>(FIND_AND_ADD_MODULES)), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!registersParameterNamesModule(method) || isAlreadyEnabled(m) ||
                    method.getSelect() == null || !isConfiguredHere(method)) {
                    return m;
                }
                String receiver = isOnBuilder(method) ? MAPPER_BUILDER : OBJECT_MAPPER;
                maybeAddImport(MAPPER_FEATURE);
                J.MethodInvocation enabled = JavaTemplate.builder("#{any(" + receiver + ")}.enable(MapperFeature." + DETECT_PARAMETER_NAMES + ")")
                        .imports(MAPPER_FEATURE)
                        .javaParser(templateParser(receiver, false, ctx).dependsOn(MAPPER_FEATURE_STUB))
                        .build()
                        .apply(getCursor(), m.getCoordinates().replace(), m);
                // In a chain spread over several lines, put `enable` on a line of its own
                return withOriginalSelect(enabled, m, m.getPadding().getSelect().getAfter());
            }

            private boolean registersParameterNamesModule(J.MethodInvocation method) {
                if (FIND_AND_REGISTER_MODULES.matches(method) || FIND_AND_ADD_MODULES.matches(method)) {
                    return getCursor().firstEnclosingOrThrow(JavaSourceFile.class).getMarkers().findFirst(JavaSourceSet.class)
                            .filter(sourceSet -> sourceSet.getClasspath().stream()
                                    .anyMatch(type -> TypeUtils.isOfClassType(type, PARAMETER_NAMES_MODULE)))
                            .isPresent();
                }
                return (REGISTER_MODULE.matches(method) || ADD_MODULE.matches(method)) &&
                       method.getArguments().stream().anyMatch(arg -> TypeUtils.isOfClassType(arg.getType(), PARAMETER_NAMES_MODULE));
            }

            private boolean isOnBuilder(J.MethodInvocation method) {
                return ADD_MODULE.matches(method) || FIND_AND_ADD_MODULES.matches(method);
            }

            private boolean isConfiguredHere(J.MethodInvocation method) {
                if (isOnBuilder(method)) {
                    return !isCalledOnParameter(method, getCursor());
                }
                Expression root = rootOf(method.getSelect());
                return isCreatedHere(root, getCursor()) ||
                       root instanceof J.MethodInvocation && KOTLIN_OBJECT_MAPPER.matches((J.MethodInvocation) root);
            }

            private boolean isAlreadyEnabled(J.MethodInvocation m) {
                for (Expression e = m.getSelect(); e instanceof J.MethodInvocation; e = ((J.MethodInvocation) e).getSelect()) {
                    if (enablesDetection(e)) {
                        return true;
                    }
                }
                for (Cursor c = getCursor().getParentTreeCursor(); c.getValue() instanceof J.MethodInvocation; c = c.getParentTreeCursor()) {
                    if (enablesDetection(c.getValue())) {
                        return true;
                    }
                }
                return false;
            }

            private boolean enablesDetection(J call) {
                return "enable".equals(((J.MethodInvocation) call).getSimpleName()) &&
                       ((J.MethodInvocation) call).getArguments().stream()
                               .map(JacksonMappers::variableName)
                               .anyMatch(feature -> feature != null && DETECT_PARAMETER_NAMES.equals(feature.getSimpleName()));
            }
        });
    }
}
