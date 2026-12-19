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
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;

import static java.util.Collections.singletonList;

/**
 * Jackson 1's {@code ObjectMapper.readValue(JsonNode, JavaType)} has no counterpart of that shape in Jackson 2 before
 * 2.13, which added {@code treeToValue(TreeNode, JavaType)}. Reading the tree through an {@code ObjectReader} for the
 * type works on every Jackson 2 version from 2.6, and throws the same {@code IOException}. The same goes for
 * {@code readValue(JsonNode, TypeReference)}, whose nearest Jackson 2 counterpart, {@code convertValue}, wraps a failure
 * in an unchecked {@code IllegalArgumentException}, so that a {@code catch (IOException e)} around it no longer compiles.
 */
public class MigrateReadValueOfTreeAsJavaType extends Recipe {

    private static final MethodMatcher READ_VALUE_AS_JAVA_TYPE = new MethodMatcher(
            "org.codehaus.jackson.map.ObjectMapper readValue(org.codehaus.jackson.JsonNode, org.codehaus.jackson.type.JavaType)", true);
    private static final MethodMatcher READ_VALUE_AS_TYPE_REFERENCE = new MethodMatcher(
            "org.codehaus.jackson.map.ObjectMapper readValue(org.codehaus.jackson.JsonNode, org.codehaus.jackson.type.TypeReference)", true);

    @Getter
    final String displayName = "Read a Jackson Codehaus (legacy) tree as a `JavaType` or `TypeReference` through an `ObjectReader`";

    @Getter
    final String description = "Rewrites `mapper.readValue(node, javaType)` to `mapper.reader(javaType).readValue(node)`, " +
                               "which becomes `readerFor(javaType)` in Jackson 2, rather than `treeToValue(node, javaType)`, " +
                               "which Jackson 2 only has from 2.13. Rewrites `mapper.readValue(node, typeReference)` the " +
                               "same way rather than to `convertValue(node, typeReference)`, which throws no `IOException`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(new UsesMethod<>(READ_VALUE_AS_JAVA_TYPE), new UsesMethod<>(READ_VALUE_AS_TYPE_REFERENCE)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        String type;
                        if (READ_VALUE_AS_JAVA_TYPE.matches(m)) {
                            type = "org.codehaus.jackson.type.JavaType";
                        } else if (READ_VALUE_AS_TYPE_REFERENCE.matches(m)) {
                            type = "org.codehaus.jackson.type.TypeReference";
                        } else {
                            return m;
                        }
                        // Both readValue(JsonNode, ...) and ObjectReader.readValue(JsonNode) take their result type
                        // from where the result goes, which only a context-sensitive template sees
                        JavaParser.Builder<?, ?> parser = JavaParser.fromJavaVersion()
                                .classpathFromResources(ctx, "jackson-core-asl", "jackson-mapper-asl");
                        Expression node = m.getArguments().get(0);
                        Expression valueType = m.getArguments().get(1);
                        if (m.getSelect() == null) {
                            J.MethodInvocation read = JavaTemplate.builder("reader(#{any(" + type + ")}).readValue(#{any(org.codehaus.jackson.JsonNode)})")
                                    .contextSensitive()
                                    .javaParser(parser)
                                    .build()
                                    .apply(getCursor(), m.getCoordinates().replace(), valueType, node);
                            // The template reformats the arguments, such as the body of an anonymous TypeReference
                            J.MethodInvocation reader = (J.MethodInvocation) read.getSelect();
                            return keepTypeArguments(m, read
                                    .withSelect(reader.withArguments(singletonList(valueType.withPrefix(Space.EMPTY))))
                                    .withArguments(singletonList(node.withPrefix(Space.EMPTY))));
                        }
                        J.MethodInvocation read = JavaTemplate.builder("#{any(org.codehaus.jackson.map.ObjectMapper)}.reader(#{any(" + type + ")}).readValue(#{any(org.codehaus.jackson.JsonNode)})")
                                .contextSensitive()
                                .javaParser(parser)
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), valueType, node);
                        // The template reformats the arguments, such as the body of an anonymous TypeReference
                        J.MethodInvocation reader = (J.MethodInvocation) read.getSelect();
                        return keepTypeArguments(m, read
                                .withSelect(reader.withArguments(singletonList(valueType.withPrefix(Space.EMPTY))))
                                .withArguments(singletonList(node.withPrefix(Space.EMPTY))));
                    }
                });
    }

    /**
     * Moves explicit type arguments, as in {@code mapper.<List<String>>readValue(node, type)}, to the
     * {@code readValue} of the reader, whose result type they give where nothing else does, as in a chained call.
     */
    private static J.MethodInvocation keepTypeArguments(J.MethodInvocation original, J.MethodInvocation read) {
        if (original.getPadding().getTypeParameters() == null) {
            return read;
        }
        J.MethodInvocation typed = read.getPadding().withTypeParameters(original.getPadding().getTypeParameters());
        if (typed.getMethodType() != null && original.getMethodType() != null) {
            JavaType.Method methodType = typed.getMethodType().withReturnType(original.getMethodType().getReturnType());
            typed = typed.withMethodType(methodType).withName(typed.getName().withType(methodType));
        }
        return typed;
    }
}
