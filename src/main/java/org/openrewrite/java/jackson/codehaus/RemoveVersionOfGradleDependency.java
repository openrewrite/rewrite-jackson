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

import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;

/**
 * Removes the version from a dependency declaration of the artifact, in the {@code "group:artifact:version"} string
 * notation or in the map notation, {@code group: 'g', name: 'a', version: 'v'} in Groovy and
 * {@code group = "g", name = "a", version = "v"} in Kotlin.
 */
class RemoveVersionOfGradleDependency extends JavaIsoVisitor<ExecutionContext> {
    private final String coordinates;

    RemoveVersionOfGradleDependency(String coordinates) {
        this.coordinates = coordinates;
    }

    @Override
    public J.Literal visitLiteral(J.Literal literal, ExecutionContext ctx) {
        J.Literal l = super.visitLiteral(literal, ctx);
        if (l.getValue() instanceof String && l.getValueSource() != null) {
            String value = (String) l.getValue();
            if (value.startsWith(coordinates + ":") && value.indexOf(':', coordinates.length() + 1) < 0) {
                return l.withValue(coordinates)
                        .withValueSource(l.getValueSource().replace(value, coordinates));
            }
        }
        return l;
    }

    @Override
    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
        String group = null;
        String name = null;
        Expression version = null;
        for (Expression argument : m.getArguments()) {
            String key = mapKey(argument);
            if ("group".equals(key)) {
                group = mapValue(argument);
            } else if ("name".equals(key)) {
                name = mapValue(argument);
            } else if ("version".equals(key)) {
                version = argument;
            }
        }
        if (version == null || !coordinates.equals(group + ":" + name)) {
            return m;
        }
        Expression removed = version;
        return m.withArguments(ListUtils.map(m.getArguments(), a -> a == removed ? null : a));
    }

    private static @Nullable String mapKey(Expression argument) {
        Expression key = null;
        if (argument instanceof G.MapEntry) {
            key = ((G.MapEntry) argument).getKey();
        } else if (argument instanceof J.Assignment) {
            key = ((J.Assignment) argument).getVariable();
        }
        if (key instanceof J.Literal && ((J.Literal) key).getValue() instanceof String) {
            return (String) ((J.Literal) key).getValue();
        }
        return key instanceof J.Identifier ? ((J.Identifier) key).getSimpleName() : null;
    }

    private static @Nullable String mapValue(Expression argument) {
        Expression value = argument instanceof G.MapEntry ? ((G.MapEntry) argument).getValue() :
                argument instanceof J.Assignment ? ((J.Assignment) argument).getAssignment() : null;
        return value instanceof J.Literal && ((J.Literal) value).getValue() instanceof String ?
                (String) ((J.Literal) value).getValue() : null;
    }
}
