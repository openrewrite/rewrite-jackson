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
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

/**
 * Jackson 2.8 added overloads that take a {@code DataInput} or {@code DataOutput} beside those that take an
 * {@code InputStream} or {@code OutputStream}, such as {@code ObjectMapper.readValue(DataInput, Class)} and
 * {@code JsonFactory.createGenerator(DataOutput)}. A Jackson 1 call given a {@code DataInputStream}, which is both, picks
 * the stream overload, and the same call on Jackson 2 is ambiguous. Casts such an argument of a Jackson 1 method to
 * {@code InputStream} or {@code OutputStream}, which keeps the overload it had. Runs before the types move to Jackson 2.
 */
public class CastDataStreamArgumentsOfJackson1Calls extends Recipe {

    @Getter
    final String displayName = "Cast data stream arguments of Jackson Codehaus (legacy) calls to their stream type";

    @Getter
    final String description = "Jackson 2.8 added `DataInput` and `DataOutput` overloads beside the `InputStream` and " +
                               "`OutputStream` ones, so a call such as `mapper.readValue(new DataInputStream(in), Foo.class)` " +
                               "is ambiguous after the migration. Casts an argument of a Jackson 1 method that is both an " +
                               "`InputStream` and a `DataInput`, or an `OutputStream` and a `DataOutput`, to its stream type.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("org.codehaus.jackson..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                JavaType.Method type = m.getMethodType();
                if (type == null || !(packageOf(type).equals("org.codehaus.jackson") ||
                                      packageOf(type).startsWith("org.codehaus.jackson."))) {
                    return m;
                }
                return m.withArguments(ListUtils.map(m.getArguments(), argument -> {
                    String stream = streamType(argument.getType());
                    if (stream == null) {
                        return argument;
                    }
                    maybeAddImport(stream);
                    return JavaTemplate.builder("(" + stream.substring("java.io.".length()) + ") #{any()}")
                            .imports(stream)
                            .build()
                            .apply(new Cursor(getCursor(), argument), argument.getCoordinates().replace(),
                                    argument.withPrefix(argument.getPrefix().withWhitespace("")))
                            .withPrefix(argument.getPrefix());
                }));
            }
        });
    }

    private static String packageOf(JavaType.Method method) {
        JavaType.FullyQualified owner = TypeUtils.asFullyQualified(method.getDeclaringType());
        return owner == null ? "" : owner.getPackageName();
    }

    /**
     * The stream type to cast an expression of the type to, or null where it isn't also a data input or output.
     */
    private static @Nullable String streamType(@Nullable JavaType type) {
        if (TypeUtils.isAssignableTo("java.io.InputStream", type) && TypeUtils.isAssignableTo("java.io.DataInput", type)) {
            return "java.io.InputStream";
        }
        if (TypeUtils.isAssignableTo("java.io.OutputStream", type) && TypeUtils.isAssignableTo("java.io.DataOutput", type)) {
            return "java.io.OutputStream";
        }
        return null;
    }
}
