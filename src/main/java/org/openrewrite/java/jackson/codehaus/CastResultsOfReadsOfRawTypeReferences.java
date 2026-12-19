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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * Jackson 1 declares {@code <T> T readValue(String, TypeReference)} with a raw {@code TypeReference}, so its result
 * takes its type from where it goes, whatever the type reference is. Jackson 2 declares
 * {@code <T> T readValue(String, TypeReference<T>)}, and a raw or wildcard type reference erases its result to
 * {@code Object}, so that {@code return mapper.readValue(json, typeRef)} in a method returning {@code T} no longer
 * compiles. Casts such a call to the type Jackson 1 inferred for it. Runs before the types move to Jackson 2.
 */
public class CastResultsOfReadsOfRawTypeReferences extends Recipe {

    private static final String TYPE_REFERENCE = "org.codehaus.jackson.type.TypeReference";

    private static final MethodMatcher[] READS = {
            new MethodMatcher("org.codehaus.jackson.map.ObjectMapper readValue(.., " + TYPE_REFERENCE + ")", true),
            new MethodMatcher("org.codehaus.jackson.map.ObjectMapper convertValue(Object, " + TYPE_REFERENCE + ")", true),
            new MethodMatcher("org.codehaus.jackson.ObjectCodec readValue(org.codehaus.jackson.JsonParser, " + TYPE_REFERENCE + ")", true)
    };

    @Getter
    final String displayName = "Cast the results of Jackson Codehaus (legacy) reads of a raw `TypeReference`";

    @Getter
    final String description = "Jackson 2's `readValue` and `convertValue` take a `TypeReference<T>` and return its `T`, where " +
                               "Jackson 1's take a raw `TypeReference` and return whatever the caller expects. So " +
                               "`return mapper.readValue(json, typeRef)` with a raw or wildcard `typeRef` in a method " +
                               "returning `T` no longer compiles after the migration. Casts such a call to the type it has " +
                               "in Jackson 1, such as `(T) mapper.readValue(json, typeRef)`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                new UsesMethod<>(READS[0]), new UsesMethod<>(READS[1]), new UsesMethod<>(READS[2])),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if (!isRead(m) || m.getPadding().getTypeParameters() != null ||
                            getCursor().getParentTreeCursor().getValue() instanceof J.TypeCast ||
                            !isRawOrWildcard(m.getArguments().get(m.getArguments().size() - 1).getType())) {
                            return m;
                        }
                        JavaType result = m.getType();
                        if (result == null || result instanceof JavaType.Unknown || TypeUtils.isObject(result)) {
                            return m;
                        }
                        Set<String> imports = new TreeSet<>();
                        String cast = source(result, imports);
                        if (cast == null) {
                            return m;
                        }
                        for (String i : imports) {
                            maybeAddImport(i, false);
                        }
                        // Inside the cast the call has no target type to take its result type from
                        J.MethodInvocation read = m.withPrefix(m.getPrefix().withWhitespace(""));
                        if (read.getMethodType() != null) {
                            JavaType.Method methodType = read.getMethodType().withReturnType(JavaType.ShallowClass.build("java.lang.Object"));
                            read = read.withMethodType(methodType).withName(read.getName().withType(methodType));
                        }
                        // context sensitive, for the type variables of the method or class around the call
                        return JavaTemplate.builder("(" + cast + ") #{any()}")
                                .contextSensitive()
                                .imports(imports.toArray(new String[0]))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), read)
                                .withPrefix(m.getPrefix());
                    }
                });
    }

    private static boolean isRead(J.MethodInvocation m) {
        for (MethodMatcher read : READS) {
            if (read.matches(m)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a type reference argument is a raw {@code TypeReference}, or one of a wildcard, which in Jackson 2 gives
     * the read no result type.
     */
    private static boolean isRawOrWildcard(@Nullable JavaType type) {
        Set<String> seen = new HashSet<>();
        JavaType next = type;
        while (next instanceof JavaType.FullyQualified && seen.add(((JavaType.FullyQualified) next).getFullyQualifiedName())) {
            JavaType.FullyQualified fq = (JavaType.FullyQualified) next;
            if (TYPE_REFERENCE.equals(fq.getFullyQualifiedName())) {
                if (!(fq instanceof JavaType.Parameterized)) {
                    return true;
                }
                for (JavaType parameter : ((JavaType.Parameterized) fq).getTypeParameters()) {
                    if (parameter instanceof JavaType.GenericTypeVariable &&
                        "?".equals(((JavaType.GenericTypeVariable) parameter).getName())) {
                        return true;
                    }
                }
                return false;
            }
            next = fq.getSupertype();
        }
        return false;
    }

    /**
     * The source of a type to cast to, adding the classes it names to the imports, or null for a type it can't write.
     */
    private static @Nullable String source(JavaType type, Set<String> imports) {
        if (type instanceof JavaType.GenericTypeVariable) {
            String name = ((JavaType.GenericTypeVariable) type).getName();
            return "?".equals(name) ? null : name;
        }
        if (type instanceof JavaType.Array) {
            String element = source(((JavaType.Array) type).getElemType(), imports);
            return element == null ? null : element + "[]";
        }
        if (type instanceof JavaType.Primitive) {
            return ((JavaType.Primitive) type).getKeyword();
        }
        if (type instanceof JavaType.Parameterized) {
            JavaType.Parameterized parameterized = (JavaType.Parameterized) type;
            String raw = source(parameterized.getType(), imports);
            if (raw == null) {
                return null;
            }
            StringBuilder s = new StringBuilder(raw).append('<');
            for (int i = 0; i < parameterized.getTypeParameters().size(); i++) {
                String parameter = source(parameterized.getTypeParameters().get(i), imports);
                if (parameter == null) {
                    return null;
                }
                s.append(i == 0 ? "" : ", ").append(parameter);
            }
            return s.append('>').toString();
        }
        if (type instanceof JavaType.Class) {
            JavaType.Class c = (JavaType.Class) type;
            if (c.getFullyQualifiedName().startsWith("org.codehaus.jackson.")) {
                // moves to Jackson 2 with the rest of the code, under a name of its own
                return null;
            }
            JavaType.FullyQualified outermost = c;
            while (outermost.getOwningClass() != null) {
                outermost = outermost.getOwningClass();
            }
            if (!outermost.getPackageName().isEmpty()) {
                imports.add(outermost.getFullyQualifiedName());
            }
            return c.getClassName();
        }
        return null;
    }
}
