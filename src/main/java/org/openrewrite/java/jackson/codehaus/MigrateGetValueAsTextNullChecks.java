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
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.SemanticallyEqual;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.marker.SearchResult;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Jackson 1's {@code JsonNode.getValueAsText()} returns {@code null} for an object or array node, where Jackson 2's
 * {@code asText()}, which replaces it, returns {@code ""}. For every other node the two return the same.
 */
public class MigrateGetValueAsTextNullChecks extends Recipe {

    private static final String JSON_NODE = "org.codehaus.jackson.JsonNode";
    private static final MethodMatcher GET_VALUE_AS_TEXT = new MethodMatcher(JSON_NODE + " getValueAsText()", true);
    private static final MethodMatcher IS_NULL = new MethodMatcher("java.util.Objects isNull(Object)");
    private static final MethodMatcher NON_NULL = new MethodMatcher("java.util.Objects nonNull(Object)");

    @Getter
    final String displayName = "Keep the `null` that Jackson Codehaus (legacy) `getValueAsText()` returns where code checks for it";

    @Getter
    final String description = "Jackson 1's `JsonNode.getValueAsText()` returns `null` for an object or array node, " +
                               "where Jackson 2's `asText()` returns `\"\"`. Rewrites `node.getValueAsText() == null` " +
                               "to `node.isContainerNode()`, and a `getValueAsText()` assigned to a local variable " +
                               "that is checked for `null` to `node.isContainerNode() ? null : node.asText()`. Marks " +
                               "such an assignment where evaluating the node twice could change what it does, and a " +
                               "`getValueAsText()` that is returned or assigned to a field, whose users may check it " +
                               "for `null`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesMethod<>(GET_VALUE_AS_TEXT), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitBinary(J.Binary binary, ExecutionContext ctx) {
                J.Binary b = (J.Binary) super.visitBinary(binary, ctx);
                if (b.getOperator() != J.Binary.Type.Equal && b.getOperator() != J.Binary.Type.NotEqual) {
                    return b;
                }
                Expression node = null;
                if (isNull(b.getRight())) {
                    node = selectOfGetValueAsText(b.getLeft());
                } else if (isNull(b.getLeft())) {
                    node = selectOfGetValueAsText(b.getRight());
                }
                if (node == null) {
                    return b;
                }
                String negation = b.getOperator() == J.Binary.Type.Equal ? "" : "!";
                return template(negation + "#{any(" + JSON_NODE + ")}.isContainerNode()", ctx)
                        .apply(getCursor(), b.getCoordinates().replace(), node)
                        .withPrefix(b.getPrefix());
            }

            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = (J.MethodInvocation) super.visitMethodInvocation(method, ctx);
                if (!GET_VALUE_AS_TEXT.matches(m) || m.getSelect() == null) {
                    return m;
                }
                if (escapes(getCursor()) && !containerCheckedBefore(m.getSelect())) {
                    return SearchResult.found(m, "Jackson 2's `asText()` returns \"\" where `getValueAsText()` " +
                                                 "returned null for an object or array node, and this value is " +
                                                 "returned or kept in a field, where other code may check it for null");
                }
                JavaType.Variable variable = assignedLocal(getCursor());
                if (variable == null || !checkedForNull(variable)) {
                    return m;
                }
                if (!evaluatesTheSameTwice(m.getSelect())) {
                    return SearchResult.found(m, "Jackson 2's `asText()` returns \"\" where `getValueAsText()` " +
                                                 "returned null for an object or array node, which the null check " +
                                                 "of this variable relies on");
                }
                return template("#{any(" + JSON_NODE + ")}.isContainerNode() ? null : #{any(" + JSON_NODE + ")}.asText()", ctx)
                        .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), m.getSelect())
                        .withPrefix(m.getPrefix());
            }

            /**
             * Whether the method already checks the node for null text, or for being a container, so that the
             * text it goes on to use is never that of an object or array node.
             */
            private boolean containerCheckedBefore(Expression node) {
                Cursor scope = getCursor().dropParentUntil(t -> t instanceof J.MethodDeclaration ||
                                                                t instanceof J.Lambda ||
                                                                t instanceof J.ClassDeclaration);
                AtomicBoolean checked = new AtomicBoolean();
                new JavaIsoVisitor<AtomicBoolean>() {
                    @Override
                    public J.Binary visitBinary(J.Binary binary, AtomicBoolean found) {
                        Expression checkedNode = isNull(binary.getRight()) ? selectOfGetValueAsText(binary.getLeft()) :
                                isNull(binary.getLeft()) ? selectOfGetValueAsText(binary.getRight()) : null;
                        if (checkedNode != null && SemanticallyEqual.areEqual(checkedNode, node)) {
                            found.set(true);
                        }
                        return super.visitBinary(binary, found);
                    }

                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicBoolean found) {
                        if ("isContainerNode".equals(method.getSimpleName()) && method.getSelect() != null &&
                            SemanticallyEqual.areEqual(method.getSelect(), node)) {
                            found.set(true);
                        }
                        return super.visitMethodInvocation(method, found);
                    }
                }.visit(scope.getValue(), checked, scope.getParentOrThrow());
                return checked.get();
            }

            private boolean checkedForNull(JavaType.Variable variable) {
                Cursor scope = getCursor().dropParentUntil(t -> t instanceof J.MethodDeclaration ||
                                                                t instanceof J.Lambda ||
                                                                t instanceof J.ClassDeclaration);
                AtomicBoolean checked = new AtomicBoolean();
                new JavaIsoVisitor<AtomicBoolean>() {
                    @Override
                    public J.Binary visitBinary(J.Binary binary, AtomicBoolean found) {
                        if ((binary.getOperator() == J.Binary.Type.Equal || binary.getOperator() == J.Binary.Type.NotEqual) &&
                            (isNull(binary.getRight()) && isVariable(binary.getLeft(), variable) ||
                             isNull(binary.getLeft()) && isVariable(binary.getRight(), variable))) {
                            found.set(true);
                        }
                        return super.visitBinary(binary, found);
                    }

                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicBoolean found) {
                        if ((IS_NULL.matches(method) || NON_NULL.matches(method)) &&
                            isVariable(method.getArguments().get(0), variable)) {
                            found.set(true);
                        }
                        return super.visitMethodInvocation(method, found);
                    }
                }.visit(scope.getValue(), checked, scope.getParentOrThrow());
                return checked.get();
            }
        });
    }

    private static JavaTemplate template(String code, ExecutionContext ctx) {
        return JavaTemplate.builder(code)
                .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-asl"))
                .build();
    }

    private static @Nullable Expression selectOfGetValueAsText(Expression e) {
        e = e.unwrap();
        if (e instanceof J.MethodInvocation && GET_VALUE_AS_TEXT.matches(e)) {
            return ((J.MethodInvocation) e).getSelect();
        }
        return null;
    }

    /**
     * The local variable that the invocation at the cursor initializes or is assigned to, if any.
     */
    private static JavaType.@Nullable Variable assignedLocal(Cursor cursor) {
        Object parent = cursor.getParentTreeCursor().getValue();
        JavaType.Variable variable = null;
        if (parent instanceof J.VariableDeclarations.NamedVariable) {
            variable = ((J.VariableDeclarations.NamedVariable) parent).getVariableType();
        } else if (parent instanceof J.Assignment && ((J.Assignment) parent).getVariable() instanceof J.Identifier) {
            variable = ((J.Identifier) ((J.Assignment) parent).getVariable()).getFieldType();
        }
        // A field is owned by its class, and may be checked for null anywhere
        return variable != null && variable.getOwner() instanceof JavaType.Method ? variable : null;
    }

    /**
     * Whether the invocation at the cursor is returned, or assigned to a field, where code this recipe doesn't see
     * may check it for null.
     */
    private static boolean escapes(Cursor cursor) {
        Object parent = cursor.getParentTreeCursor().getValue();
        if (parent instanceof J.Return) {
            return true;
        }
        JavaType.Variable variable = null;
        if (parent instanceof J.VariableDeclarations.NamedVariable) {
            variable = ((J.VariableDeclarations.NamedVariable) parent).getVariableType();
        } else if (parent instanceof J.Assignment) {
            Expression assigned = ((J.Assignment) parent).getVariable().unwrap();
            if (assigned instanceof J.FieldAccess) {
                return true;
            }
            if (assigned instanceof J.Identifier) {
                variable = ((J.Identifier) assigned).getFieldType();
            }
        }
        return variable != null && !(variable.getOwner() instanceof JavaType.Method);
    }

    private static boolean isVariable(Expression e, JavaType.Variable variable) {
        e = e.unwrap();
        return e instanceof J.Identifier && variable.equals(((J.Identifier) e).getFieldType());
    }

    private static boolean isNull(Expression e) {
        e = e.unwrap();
        return e instanceof J.Literal && ((J.Literal) e).getValue() == null &&
               "null".equals(((J.Literal) e).getValueSource());
    }

    private static boolean evaluatesTheSameTwice(@Nullable Expression e) {
        if (e == null) {
            return false;
        }
        e = e.unwrap();
        if (e instanceof J.Identifier) {
            return true;
        }
        if (e instanceof J.FieldAccess) {
            return evaluatesTheSameTwice(((J.FieldAccess) e).getTarget());
        }
        return false;
    }
}
