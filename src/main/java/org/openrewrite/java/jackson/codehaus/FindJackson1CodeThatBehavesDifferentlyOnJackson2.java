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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.List;

/**
 * Code that compiles the same against Jackson 2 after the migration, but whose tests or behaviour change with it.
 */
public class FindJackson1CodeThatBehavesDifferentlyOnJackson2 extends Recipe {

    private static final List<String> FINAL_IN_JACKSON_2 = Arrays.asList(
            "org.codehaus.jackson.map.SerializationConfig",
            "org.codehaus.jackson.map.DeserializationConfig");

    private static final List<MethodMatcher> MOCKS = Arrays.asList(
            new MethodMatcher("org.mockito.Mockito mock(..)"),
            new MethodMatcher("org.mockito.Mockito spy(java.lang.Class)"),
            new MethodMatcher("org.easymock.EasyMock create*Mock(..)"),
            new MethodMatcher("org.easymock.EasyMock *Mock(java.lang.Class)"));

    private static final String PARSER_DELEGATE = "org.codehaus.jackson.util.JsonParserDelegate";
    private static final String PARSE_EXCEPTION = "org.codehaus.jackson.JsonParseException";

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) code that behaves differently on Jackson 2";

    @Getter
    final String description = "Marks code that the migration to Jackson 2 moves without a compile error but whose " +
                               "behaviour changes: overrides of `JsonParserDelegate` methods, which Jackson 2's " +
                               "deserializers may no longer call; mocks of `SerializationConfig` and " +
                               "`DeserializationConfig`, which Jackson 2 makes final; and expectations of a " +
                               "`JsonParseException`, which Jackson 2 throws for less malformed input, such as truncated " +
                               "JSON, that it reports with a `JsonMappingException`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("org.codehaus.jackson..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration m = super.visitMethodDeclaration(method, ctx);
                Object owner = getCursor().dropParentUntil(t -> t instanceof J.ClassDeclaration ||
                        t instanceof J.NewClass || t == Cursor.ROOT_VALUE).getValue();
                JavaType ownerType = owner instanceof J.ClassDeclaration ? ((J.ClassDeclaration) owner).getType() :
                        owner instanceof J.NewClass ? ((J.NewClass) owner).getType() : null;
                if (ownerType != null && m.getMethodType() != null && !m.isConstructor() &&
                    TypeUtils.isAssignableTo(PARSER_DELEGATE, ownerType) &&
                    TypeUtils.findOverriddenMethod(m.getMethodType()).isPresent()) {
                    return m.withName(SearchResult.found(m.getName(), "Jackson 2's deserializers read values " +
                            "through other parser methods than Jackson 1's, such as getValueAsString() and " +
                            "getIntValue(), so this override may no longer see every value it checks or changes"));
                }
                return m;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                for (MethodMatcher mock : MOCKS) {
                    if (mock.matches(m) && !m.getArguments().isEmpty()) {
                        String finalType = finalInJackson2(classLiteral(m.getArguments().get(0)));
                        if (finalType != null) {
                            return SearchResult.found(m, mockMessage(finalType));
                        }
                    }
                }
                return m;
            }

            @Override
            public J.VariableDeclarations visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                J.VariableDeclarations v = super.visitVariableDeclarations(multiVariable, ctx);
                String finalType = finalInJackson2(v.getType());
                if (finalType != null) {
                    for (J.Annotation annotation : v.getLeadingAnnotations()) {
                        if (TypeUtils.isOfClassType(annotation.getType(), "org.mockito.Mock") ||
                            TypeUtils.isOfClassType(annotation.getType(), "org.mockito.Spy") ||
                            TypeUtils.isOfClassType(annotation.getType(), "org.easymock.Mock")) {
                            return SearchResult.found(v, mockMessage(finalType));
                        }
                    }
                }
                return v;
            }

            @Override
            public J.FieldAccess visitFieldAccess(J.FieldAccess fieldAccess, ExecutionContext ctx) {
                J.FieldAccess f = super.visitFieldAccess(fieldAccess, ctx);
                if ("class".equals(f.getSimpleName()) && TypeUtils.isOfClassType(f.getTarget().getType(), PARSE_EXCEPTION) &&
                    !(getCursor().getParentTreeCursor().getValue() instanceof J.MethodInvocation &&
                      isMock(getCursor().getParentTreeCursor().getValue()))) {
                    return SearchResult.found(f, "Jackson 2 reports some input that Jackson 1 rejected with a " +
                            "JsonParseException, such as truncated JSON, with a JsonMappingException such as " +
                            "MismatchedInputException instead");
                }
                return f;
            }
        });
    }

    private static boolean isMock(J.MethodInvocation m) {
        for (MethodMatcher mock : MOCKS) {
            if (mock.matches(m)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable JavaType classLiteral(Expression e) {
        if (e instanceof J.FieldAccess && "class".equals(((J.FieldAccess) e).getSimpleName())) {
            return ((J.FieldAccess) e).getTarget().getType();
        }
        return null;
    }

    private static @Nullable String finalInJackson2(@Nullable JavaType type) {
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
        return fq != null && FINAL_IN_JACKSON_2.contains(fq.getFullyQualifiedName()) ? fq.getClassName() : null;
    }

    private static String mockMessage(String type) {
        return "Jackson 2's " + type + " is final, which Mockito's and EasyMock's default mock makers can't mock: " +
               "use a real instance, or Mockito's inline mock maker";
    }
}
