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
package org.openrewrite.java.jackson;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.JavaType.FullyQualified;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.properties.ChangePropertyValue;
import org.openrewrite.properties.DeleteProperty;

import java.util.Set;

import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.*;

@Value
@EqualsAndHashCode(callSuper = false)
public class RemoveRedundantFeatureFlags extends Recipe {

    @Option(displayName = "Feature name",
            description = "The fully qualified feature flag name that has a new default in Jackson 3. " +
                    "Format: `ClassName.FEATURE_NAME` (e.g., `MapperFeature.SORT_PROPERTIES_ALPHABETICALLY`).",
            example = "MapperFeature.SORT_PROPERTIES_ALPHABETICALLY")
    String featureName;

    @Option(displayName = "New default value",
            description = "The new default boolean value for this feature flag in Jackson 3.",
            example = "true")
    Boolean newDefaultValue;

    String displayName = "Remove redundant Jackson 3 feature flag configurations";

    @Override
    public String getInstanceNameSuffix() {
        return featureName == null ? "" : String.format("for `%s`", featureName);
    }

    String description = "Remove `ObjectMapper` feature flag configurations that set values to their new Jackson 3 defaults. " +
                "For example, `disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)` and " +
                "`configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)` are redundant since this is " +
                "now disabled by default in Jackson 3. Flags set on a mapper or builder received as a parameter are kept, " +
                "since the caller may have configured it differently.";

    Set<String> tags = singleton( "jackson-3" );

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public Tree preVisit(Tree tree, ExecutionContext ctx) {
                stopAfterPreVisit();

                if (tree instanceof SourceFile) {
                    SourceFile sourceFile = (SourceFile) tree;

                    TreeVisitor<?, ExecutionContext> javaVisitor = javaVisitor();
                    if (javaVisitor.isAcceptable(sourceFile, ctx)) {
                        return javaVisitor.visitNonNull(tree, ctx);
                    }

                    TreeVisitor<?, ExecutionContext> propertiesVisitor = propertiesVisitor();
                    if (propertiesVisitor.isAcceptable(sourceFile, ctx)) {
                        return propertiesVisitor.visitNonNull(tree, ctx);
                    }

                    TreeVisitor<?, ExecutionContext> yamlVisitor = yamlVisitor();
                    if (yamlVisitor.isAcceptable(sourceFile, ctx)) {
                        return yamlVisitor.visitNonNull(tree, ctx);
                    }
                }

                return tree;
            }
        };
    }

    private TreeVisitor<?, ExecutionContext> javaVisitor() {
        return Preconditions.check(
                Preconditions.or(
                        new UsesMethod<>(ENABLE),
                        new UsesMethod<>(BUILDER_ENABLE),
                        new UsesMethod<>(DISABLE),
                        new UsesMethod<>(BUILDER_DISABLE),
                        new UsesMethod<>(CONFIGURE),
                        new UsesMethod<>(BUILDER_CONFIGURE)
                ),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public @Nullable J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        if (setsSeveralFlags(method) && !isCalledOnParameter(method, getCursor())) {
                            J.MethodInvocation m = (J.MethodInvocation) super.visitMethodInvocation(method, ctx);
                            Space prefix = m.getArguments().get(0).getPrefix();
                            return withOverloadForArguments(m.withArguments(ListUtils.mapFirst(ListUtils.filter(m.getArguments(), arg -> {
                                if (featureName.equals(getFeatureNameFromArg(arg))) {
                                    maybeRemoveFeatureImport(arg);
                                    return false;
                                }
                                return true;
                            }), first -> first.withPrefix(prefix))));
                        }
                        if (shouldRemove(method) && !isCalledOnParameter(method, getCursor())) {
                            maybeRemoveFeatureImport(method.getArguments().get(0));
                            // If it's part of a chain (method call or new X(), possibly parenthesized),
                            // return the select; otherwise remove the statement
                            Expression select = Expression.unwrap(method.getSelect());
                            if (select instanceof J.MethodInvocation || select instanceof J.NewClass) {
                                J visited = visit(select, ctx);
                                return visited != null ? visited.withPrefix(method.getPrefix()) : null;
                            }
                            return isStatement(getCursor()) ? null : method.getSelect().withPrefix(method.getPrefix());
                        }
                        return super.visitMethodInvocation(method, ctx);
                    }

                    /**
                     * Whether nothing uses the mapper that the call returns, or that the removed calls after it return.
                     */
                    private boolean isStatement(Cursor call) {
                        Cursor parent = call.getParentTreeCursor();
                        while (parent.getValue() instanceof J.MethodInvocation && shouldRemove(parent.getValue())) {
                            parent = parent.getParentTreeCursor();
                        }
                        return parent.getValue() instanceof J.Block || parent.getValue() instanceof J.Case;
                    }

                    private void maybeRemoveFeatureImport(Expression arg) {
                        if (arg instanceof J.FieldAccess && ((J.FieldAccess) arg).getTarget().getType() instanceof FullyQualified) {
                            maybeRemoveImport((FullyQualified) ((J.FieldAccess) arg).getTarget().getType());
                        } else if (arg instanceof J.Identifier) {
                            J.Identifier identifier = (J.Identifier) arg;
                            if (identifier.getFieldType() != null && identifier.getFieldType().getOwner() instanceof FullyQualified) {
                                maybeRemoveImport((FullyQualified) identifier.getFieldType().getOwner());
                            }
                        }
                    }

                    /**
                     * Whether `enable(..)` or `disable(..)` sets the feature together with others, which have to stay.
                     */
                    private boolean setsSeveralFlags(J.MethodInvocation mi) {
                        return (newDefaultValue ?
                                ENABLE.matches(mi) || BUILDER_ENABLE.matches(mi) :
                                DISABLE.matches(mi) || BUILDER_DISABLE.matches(mi)) &&
                               mi.getArguments().stream().anyMatch(arg -> !featureName.equals(getFeatureNameFromArg(arg)));
                    }

                    /**
                     * `enable(first, others..)` with a single feature left is the overload that takes one.
                     */
                    private J.MethodInvocation withOverloadForArguments(J.MethodInvocation mi) {
                        JavaType.Method type = mi.getMethodType();
                        if (type == null || mi.getArguments().size() != 1 || type.getParameterTypes().size() != 2) {
                            return mi;
                        }
                        for (JavaType.Method overload : type.getDeclaringType().getMethods()) {
                            if (overload.getName().equals(type.getName()) && overload.getParameterTypes().size() == 1 &&
                                TypeUtils.isOfType(overload.getParameterTypes().get(0), type.getParameterTypes().get(0))) {
                                return mi.withMethodType(overload).withName(mi.getName().withType(overload));
                            }
                        }
                        return mi;
                    }

                    private boolean shouldRemove(J.MethodInvocation mi) {
                        if (ENABLE.matches(mi) || BUILDER_ENABLE.matches(mi)) {
                            // Remove enable() if the new default is true
                            return newDefaultValue && featureName.equals(getFeatureNameFromArg(mi.getArguments().get(0)));
                        }
                        if (DISABLE.matches(mi) || BUILDER_DISABLE.matches(mi)) {
                            // Remove disable() if the new default is false
                            return !newDefaultValue && featureName.equals(getFeatureNameFromArg(mi.getArguments().get(0)));
                        }
                        if (CONFIGURE.matches(mi) || BUILDER_CONFIGURE.matches(mi)) {
                            // configure() takes two arguments: feature and boolean value
                            return mi.getArguments().size() == 2 &&
                                    J.Literal.isLiteralValue(mi.getArguments().get(1), newDefaultValue) &&
                                    featureName.equals(getFeatureNameFromArg(mi.getArguments().get(0)));
                        }
                        return false;
                    }

                    private @Nullable String getFeatureNameFromArg(Expression arg) {
                        if (arg instanceof J.FieldAccess) {
                            J.FieldAccess fieldAccess = (J.FieldAccess) arg;
                            if (fieldAccess.getTarget() instanceof J.Identifier) {
                                String className = ((J.Identifier) fieldAccess.getTarget()).getSimpleName();
                                String fieldName = fieldAccess.getName().getSimpleName();
                                return className + "." + fieldName;
                            } else if (fieldAccess.getTarget() instanceof J.FieldAccess) {
                                // Handle fully-qualified access like com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS
                                String className = ((J.FieldAccess) fieldAccess.getTarget()).getName().getSimpleName();
                                String fieldName = fieldAccess.getName().getSimpleName();
                                return className + "." + fieldName;
                            }
                        } else if (arg instanceof J.Identifier) {
                            // Handle static imports
                            J.Identifier identifier = (J.Identifier) arg;
                            if (identifier.getFieldType() != null && identifier.getFieldType().getOwner() instanceof FullyQualified) {
                                FullyQualified owner = (FullyQualified) identifier.getFieldType().getOwner();
                                // Extract the simple class name from the fully qualified name
                                String fullyQualifiedName = owner.getFullyQualifiedName();
                                String className = fullyQualifiedName.substring(fullyQualifiedName.lastIndexOf('.') + 1);
                                String fieldName = identifier.getSimpleName();
                                return className + "." + fieldName;
                            }
                        }
                        return null;
                    }
                });
    }

    private TreeVisitor<?, ExecutionContext> propertiesVisitor() {
        String propertyKey = "spring.jackson.mapper." + featureName.split("\\.")[1];
        return Preconditions.check(
                // Only change if it does not already have the new default value
                new ChangePropertyValue(propertyKey, String.valueOf(!newDefaultValue), null, false, false),
                new DeleteProperty(propertyKey, false).getVisitor());
    }

    private TreeVisitor<?, ExecutionContext> yamlVisitor() {
        String propertyKey = "spring.jackson.mapper." + featureName.split("\\.")[1];
        return Preconditions.check(
                // Only change if it does not already have the new default value
                new org.openrewrite.yaml.ChangePropertyValue(propertyKey, String.valueOf(!newDefaultValue), null, false, false, null),
                new org.openrewrite.yaml.DeleteProperty(propertyKey, false, null, null).getVisitor());
    }
}
