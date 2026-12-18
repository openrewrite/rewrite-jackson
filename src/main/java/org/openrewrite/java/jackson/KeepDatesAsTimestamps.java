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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JRightPadded;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Collections.disjoint;
import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.*;

public class KeepDatesAsTimestamps extends Recipe {

    private static final String SERIALIZATION_FEATURE = "com.fasterxml.jackson.databind.SerializationFeature";
    private static final String WRITE_DATES_AS_TIMESTAMPS = "WRITE_DATES_AS_TIMESTAMPS";
    private static final String WRITE_DURATIONS_AS_TIMESTAMPS = "WRITE_DURATIONS_AS_TIMESTAMPS";
    private static final MethodMatcher SET_DATE_FORMAT = new MethodMatcher(OBJECT_MAPPER + " setDateFormat(..)");
    private static final MethodMatcher DEFAULT_DATE_FORMAT = new MethodMatcher(MAPPER_BUILDER + " defaultDateFormat(..)");
    private static final String HANDLED_MAPPERS = "HANDLED_MAPPERS";

    @Getter
    final String displayName = "Keep writing dates and durations as timestamps";

    @Getter
    final String description = "Jackson 3 disables `SerializationFeature.WRITE_DATES_AS_TIMESTAMPS` and " +
            "`SerializationFeature.WRITE_DURATIONS_AS_TIMESTAMPS` by default, so dates and durations are written as " +
            "ISO-8601 strings instead of timestamps. This recipe enables these features where a mapper created in the " +
            "same file, such as `new ObjectMapper()` or `JsonMapper.builder()`, registers `JavaTimeModule` or finds its " +
            "modules, so its JSON output stays the same. A feature the mapper already configures is left alone, and so " +
            "are dates when it sets a date format.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(
                        new UsesMethod<>(REGISTER_MODULE),
                        new UsesMethod<>(FIND_AND_REGISTER_MODULES),
                        new UsesMethod<>(ADD_MODULE),
                        new UsesMethod<>(FIND_AND_ADD_MODULES)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        if (!registersTimeModule(method) || method.getSelect() == null ||
                            !isCreatedHere(rootOf(method.getSelect()), getCursor())) {
                            return m;
                        }
                        Cursor sourceFileCursor = getCursor().dropParentUntil(JavaSourceFile.class::isInstance);
                        JavaSourceFile sourceFile = sourceFileCursor.getValue();
                        Set<Object> mapper = mapperKeys(getCursor());
                        Set<Object> handled = sourceFileCursor.computeMessageIfAbsent(HANDLED_MAPPERS, k -> new HashSet<>());
                        if (!disjoint(handled, mapper)) {
                            return m;
                        }
                        handled.addAll(mapper);
                        boolean escapes = escapes(sourceFile, mapper);
                        List<String> features = new ArrayList<>();
                        for (String feature : Arrays.asList(WRITE_DATES_AS_TIMESTAMPS, WRITE_DURATIONS_AS_TIMESTAMPS)) {
                            if (!configures(sourceFile, mapper, escapes, feature)) {
                                features.add(feature);
                            }
                        }
                        if (features.isEmpty()) {
                            return m;
                        }
                        for (String feature : features) {
                            maybeAddImport(SERIALIZATION_FEATURE, feature, false);
                        }
                        String receiver = OBJECT_MAPPER;
                        if (ADD_MODULE.matches(method) || FIND_AND_ADD_MODULES.matches(method)) {
                            JavaType.FullyQualified builderType = TypeUtils.asFullyQualified(method.getType());
                            String builderFqn = builderType == null ? null : builderType.getFullyQualifiedName().replace('$', '.');
                            receiver = builderFqn != null && hasTemplateClasspath(builderFqn) ? builderFqn : MAPPER_BUILDER;
                        }
                        J.MethodInvocation enabled = JavaTemplate.builder("#{any(" + receiver + ")}.enable(" + String.join(", ", features) + ")")
                                .staticImports(features.stream().map(f -> SERIALIZATION_FEATURE + "." + f).toArray(String[]::new))
                                .javaParser(templateParser(receiver, false, ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m);
                        // Keep the registration as it was, and in a chain spread over several lines put `enable` on a line of its own
                        JRightPadded<Expression> select = enabled.getPadding().getSelect();
                        return enabled.getPadding().withSelect(select
                                .withElement(m.withPrefix(select.getElement().getPrefix()))
                                .withAfter(m.getPadding().getSelect().getAfter()));
                    }
                });
    }

    // Whether the file configures the feature on the given mapper, or where it cannot rule out that this is the mapper:
    // outside a mapper call, or on a mapper from elsewhere when the given mapper is handed on
    private static boolean configures(JavaSourceFile sourceFile, Set<Object> mapper, boolean escapes, String feature) {
        boolean dates = WRITE_DATES_AS_TIMESTAMPS.equals(feature);
        return new JavaIsoVisitor<AtomicBoolean>() {
            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, AtomicBoolean found) {
                JavaType.Variable field = identifier.getFieldType();
                if (field != null && feature.equals(field.getName()) &&
                    TypeUtils.isOfClassType(field.getOwner(), SERIALIZATION_FEATURE)) {
                    Cursor call = getCursor();
                    while (call != null && !(call.getValue() instanceof J.MethodInvocation)) {
                        call = call.getParent();
                    }
                    if (call == null) {
                        found.set(true);
                    } else {
                        check(call, found);
                    }
                }
                return identifier;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicBoolean found) {
                if (dates && (SET_DATE_FORMAT.matches(method) || DEFAULT_DATE_FORMAT.matches(method))) {
                    check(getCursor(), found);
                }
                return super.visitMethodInvocation(method, found);
            }

            private void check(Cursor call, AtomicBoolean found) {
                J.MethodInvocation mi = call.getValue();
                if (mi.getSelect() == null ||
                    !TypeUtils.isAssignableTo(OBJECT_MAPPER, mi.getSelect().getType()) &&
                    !TypeUtils.isAssignableTo(MAPPER_BUILDER, mi.getSelect().getType()) ||
                    !disjoint(mapperKeys(call), mapper) ||
                    escapes && !isCreatedHere(rootOf(mi.getSelect()), call)) {
                    found.set(true);
                }
            }
        }.reduce(sourceFile, new AtomicBoolean()).get();
    }

    // Whether the mapper is passed as an argument or assigned to another variable, where it may be configured unseen
    private static boolean escapes(JavaSourceFile sourceFile, Set<Object> mapper) {
        return new JavaIsoVisitor<AtomicBoolean>() {
            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, AtomicBoolean found) {
                if (identifier.getFieldType() != null && mapper.contains(identifier.getFieldType())) {
                    Cursor parentCursor = getCursor().getParentTreeCursor();
                    Expression reference = identifier;
                    if (parentCursor.getValue() instanceof J.FieldAccess && ((J.FieldAccess) parentCursor.getValue()).getName() == identifier) {
                        reference = parentCursor.getValue();
                        parentCursor = parentCursor.getParentTreeCursor();
                    }
                    Object parent = parentCursor.getValue();
                    if (parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getArguments().contains(reference) ||
                        parent instanceof J.NewClass && ((J.NewClass) parent).getArguments().contains(reference) ||
                        parent instanceof J.VariableDeclarations.NamedVariable && ((J.VariableDeclarations.NamedVariable) parent).getInitializer() == reference ||
                        parent instanceof J.Assignment && ((J.Assignment) parent).getAssignment() == reference) {
                        found.set(true);
                    }
                }
                return identifier;
            }
        }.reduce(sourceFile, new AtomicBoolean()).get();
    }

    // What identifies the mapper a call is made on: the variable it is held in, or the expression it is created by,
    // plus a variable the call chain is assigned to
    private static Set<Object> mapperKeys(Cursor call) {
        Set<Object> keys = new HashSet<>();
        Expression root = rootOf(((J.MethodInvocation) call.getValue()).getSelect());
        J.Identifier name = variableName(root);
        keys.add(name != null && name.getFieldType() != null ? name.getFieldType() : root.getId());
        Cursor c = call.getParentTreeCursor();
        while (c.getValue() instanceof J.MethodInvocation) {
            c = c.getParentTreeCursor();
        }
        if (c.getValue() instanceof J.VariableDeclarations.NamedVariable) {
            JavaType.Variable variable = ((J.VariableDeclarations.NamedVariable) c.getValue()).getVariableType();
            if (variable != null) {
                keys.add(variable);
            }
        } else if (c.getValue() instanceof J.Assignment) {
            J.Identifier assigned = variableName(((J.Assignment) c.getValue()).getVariable());
            if (assigned != null && assigned.getFieldType() != null) {
                keys.add(assigned.getFieldType());
            }
        }
        return keys;
    }
}
