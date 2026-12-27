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
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Flag;
import org.openrewrite.java.tree.J;
import org.openrewrite.marker.SearchResult;

import java.util.HashMap;
import java.util.Map;

/**
 * Jackson 1.8 deprecated the static methods of {@code TypeFactory}, such as {@code collectionType}, in favour of the
 * methods of its instance, and Jackson 2 removed them. Rewrites each to the instance method of
 * {@code TypeFactory.defaultInstance()} that Jackson 1.8+ and Jackson 2 both have, and marks those whose counterpart
 * Jackson 2 deprecated or dropped. Runs before the types move to Jackson 2, while the calls still resolve to the
 * Jackson 1 types.
 */
public class MigrateStaticTypeFactoryMethods extends Recipe {

    private static final String TYPE_FACTORY = "org.codehaus.jackson.map.type.TypeFactory";
    private static final MethodMatcher ANY_METHOD = new MethodMatcher(TYPE_FACTORY + " *(..)");

    /**
     * Each removed static method, and the instance method of the same parameters that takes its place.
     */
    private static final Map<String, String> INSTANCE_METHODS = new HashMap<>();

    static {
        INSTANCE_METHODS.put("type", "constructType");
        INSTANCE_METHODS.put("fromClass", "constructType");
        INSTANCE_METHODS.put("fromType", "constructType");
        INSTANCE_METHODS.put("fromTypeReference", "constructType");
        INSTANCE_METHODS.put("arrayType", "constructArrayType");
        INSTANCE_METHODS.put("collectionType", "constructCollectionType");
        INSTANCE_METHODS.put("mapType", "constructMapType");
        INSTANCE_METHODS.put("parametricType", "constructParametricType");
        INSTANCE_METHODS.put("specialize", "constructSpecializedType");
        INSTANCE_METHODS.put("fromCanonical", "constructFromCanonical");
    }

    @Getter
    final String displayName = "Migrate the static methods of Jackson Codehaus (legacy) `TypeFactory`";

    @Getter
    final String description = "Jackson 2 removed the static methods of `TypeFactory` that Jackson 1.8 deprecated. " +
                               "Rewrites `TypeFactory.collectionType(List.class, Foo.class)` to " +
                               "`TypeFactory.defaultInstance().constructCollectionType(List.class, Foo.class)`, and the same " +
                               "for `type`, `fromClass`, `fromType`, `fromTypeReference`, `arrayType`, `mapType`, " +
                               "`parametricType`, `specialize` and `fromCanonical`. Marks `fastSimpleType`, " +
                               "`findParameterTypes` and the two-argument `type`, which have no counterpart in Jackson 2 " +
                               "that isn't deprecated.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(TYPE_FACTORY, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!ANY_METHOD.matches(m) || m.getMethodType() == null || !m.getMethodType().hasFlags(Flag.Static)) {
                    return m;
                }
                String name = m.getSimpleName();
                String instanceMethod = INSTANCE_METHODS.get(name);
                if (instanceMethod == null || "type".equals(name) && m.getArguments().size() != 1) {
                    if ("fastSimpleType".equals(name) || "findParameterTypes".equals(name) || "type".equals(name)) {
                        return SearchResult.found(m, "Jackson 2 has no static `TypeFactory." + name + "` method. Build the " +
                                                     "type with `constructType` or `constructParametricType` on `TypeFactory.defaultInstance()`.");
                    }
                    return m;
                }
                StringBuilder template = new StringBuilder("TypeFactory.defaultInstance().").append(instanceMethod).append('(');
                for (int i = 0; i < m.getArguments().size(); i++) {
                    template.append(i == 0 ? "" : ", ").append("#{any()}");
                }
                template.append(')');
                if (m.getSelect() == null) {
                    maybeRemoveImport(TYPE_FACTORY + "." + name);
                }
                maybeAddImport(TYPE_FACTORY);
                J.MethodInvocation instance = JavaTemplate.builder(template.toString())
                        .imports(TYPE_FACTORY)
                        .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl"))
                        .build()
                        .apply(getCursor(), m.getCoordinates().replace(), m.getArguments().toArray());
                // The template reformats the arguments, such as the body of an anonymous TypeReference
                return instance
                        .withArguments(ListUtils.map(instance.getArguments(),
                                (i, argument) -> m.getArguments().get(i).withPrefix(argument.getPrefix())))
                        .withPrefix(m.getPrefix());
            }
        });
    }
}
