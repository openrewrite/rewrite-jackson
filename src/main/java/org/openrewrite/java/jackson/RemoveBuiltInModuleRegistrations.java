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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.SemanticallyEqual;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.*;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Collections.singleton;
import static org.openrewrite.java.jackson.JacksonMappers.*;

public class RemoveBuiltInModuleRegistrations extends Recipe {

    private static final String JSON_CREATOR = "com.fasterxml.jackson.annotation.JsonCreator";
    private static final String JSON_CREATOR_MODE = JSON_CREATOR + "$Mode";
    private static final String REMOVE_STATEMENT = "REMOVE_STATEMENT";
    private static final String CONSTRUCTOR_DETECTOR = "com.fasterxml.jackson.databind.cfg.ConstructorDetector";
    private static final String SIMPLE_MODULE = "com.fasterxml.jackson.databind.module.SimpleModule";
    private static final List<String> TIME_MODULES = Arrays.asList(
            "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule",
            "com.fasterxml.jackson.datatype.jsr310.JSR310Module");
    private static final Map<String, String> CONSTRUCTOR_DETECTORS = new HashMap<>();

    static {
        CONSTRUCTOR_DETECTORS.put("PROPERTIES", "USE_PROPERTIES_BASED");
        CONSTRUCTOR_DETECTORS.put("DELEGATING", "USE_DELEGATING");
    }

    @Getter
    final String displayName = "Remove registrations of modules built-in to Jackson 3";

    @Getter
    final String description = "In Jackson 3, `ParameterNamesModule`, `Jdk8Module`, and `JavaTimeModule` (or its predecessor `JSR310Module`) are built into `jackson-databind` " +
            "and no longer need to be registered manually. This recipe removes `ObjectMapper.registerModule()` and `MapperBuilder.addModule()` calls " +
            "for these modules. A `ParameterNamesModule` created with `JsonCreator.Mode.PROPERTIES` or `DELEGATING` is replaced " +
            "with the matching `ConstructorDetector` instead, as that mode is not the Jackson 3 default. An initializer block that " +
            "held only such registrations is removed with them. A `JavaTimeModule` that the code adds its own serializers or " +
            "deserializers to becomes a `SimpleModule` instead, so that they stay registered.";

    @Getter
    final Set<String> tags = singleton( "jackson-3" );

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new UsesMethod<>(REGISTER_MODULE), new UsesMethod<>(ADD_MODULE)), new JavaVisitor<ExecutionContext>() {
                    // Variables with a time module that the code adds something to, such as a serializer with a date format
                    private Set<String> customizedModules = new HashSet<>();

                    @Override
                    public @Nullable J preVisit(J tree, ExecutionContext ctx) {
                        if (tree instanceof JavaSourceFile) {
                            customizedModules = new HashSet<>();
                            AtomicBoolean customizes = new AtomicBoolean();
                            new JavaIsoVisitor<Integer>() {
                                @Override
                                public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, Integer p) {
                                    if (isCustomization(method)) {
                                        customizes.set(true);
                                        String variable = variableName(method.getSelect());
                                        if (variable != null) {
                                            customizedModules.add(variable);
                                        }
                                    }
                                    return super.visitMethodInvocation(method, p);
                                }
                            }.visit(tree, 0);
                            if (customizes.get()) {
                                // What the code adds still has to be registered, which takes a module that Jackson 3 has
                                for (String module : TIME_MODULES) {
                                    doAfterVisit(new ChangeType(module, SIMPLE_MODULE, true).getVisitor());
                                }
                            }
                        }
                        return super.preVisit(tree, ctx);
                    }

                    private boolean isCustomization(J.MethodInvocation method) {
                        return method.getSelect() != null && method.getMethodType() != null &&
                               TypeUtils.isOfClassType(method.getMethodType().getDeclaringType(), SIMPLE_MODULE) &&
                               TIME_MODULES.stream().anyMatch(module -> TypeUtils.isOfClassType(method.getSelect().getType(), module));
                    }

                    private @Nullable String variableName(@Nullable Expression expression) {
                        return expression instanceof J.Identifier ? ((J.Identifier) expression).getSimpleName() :
                                expression instanceof J.FieldAccess ? ((J.FieldAccess) expression).getSimpleName() : null;
                    }

                    @Override
                    public @Nullable J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        if ((REGISTER_MODULE.matches(method) || ADD_MODULE.matches(method)) &&
                                method.getArguments().stream().anyMatch(this::isBuiltInModuleInstantiation)) {
                            if (method.getArguments().size() == 1 && !isRemovable(method.getArguments().get(0))) {
                                return replaceWithConstructorDetector(method, ctx);
                            }
                            if (method.getArguments().stream().anyMatch(arg -> !isRemovable(arg))) {
                                return withoutRemovableModules(method, ctx);
                            }
                            for (String module : BUILT_IN_MODULES) {
                                maybeRemoveImport(module);
                            }
                            maybeRemoveImport(JSON_CREATOR);
                            maybeRemoveImport(JSON_CREATOR_MODE);
                            // A registration returns its receiver, which takes its place in a chain or where its value is used
                            Cursor parent = getCursor().getParentTreeCursor();
                            boolean statement = parent.getValue() instanceof J.Block || isTransparentWrapper(parent.getValue()) &&
                                                                                       parent.getParentTreeCursor().getValue() instanceof J.Block;
                            if (method.getSelect() instanceof J.MethodInvocation || method.getSelect() instanceof J.NewClass ||
                                method.getSelect() != null && !statement && !isSelfAssignment(parent, method.getSelect())) {
                                J visited = visit(method.getSelect(), ctx);
                                return visited != null ? visited.withPrefix(method.getPrefix()) : null;
                            }
                            if (parent.getValue() instanceof J.Assignment && parent.getParentTreeCursor().getValue() instanceof J.Block) {
                                // `mapper = mapper.registerModule(..)`
                                getCursor().putMessageOnFirstEnclosing(J.Assignment.class, REMOVE_STATEMENT, true);
                                return method;
                            }
                            return null;
                        }

                        // Remove methods called on built-in module instances
                        if (method.getSelect() != null && !isCustomization(method)) {
                            for (String module : BUILT_IN_MODULES) {
                                if (TypeUtils.isAssignableTo(module, method.getSelect().getType())) {
                                    // Remove any imports associated with the method arguments
                                    for (JavaType.FullyQualified type : new JavaIsoVisitor<Set<JavaType.FullyQualified>>() {
                                        @Override
                                        public @Nullable JavaType visitType(@Nullable JavaType javaType, Set<JavaType.FullyQualified> types) {
                                            if (javaType instanceof JavaType.FullyQualified) {
                                                types.add((JavaType.FullyQualified) javaType);
                                            }
                                            return super.visitType(javaType, types);
                                        }
                                    }.reduce(method, new HashSet<>())) {
                                        maybeRemoveImport(TypeUtils.toString(type));
                                    }
                                    if (getCursor().getParentTreeCursor().getValue() instanceof J.MethodInvocation &&
                                        isCustomization(getCursor().getParentTreeCursor().getValue())) {
                                        return visit(method.getSelect(), ctx);
                                    }
                                    // Remove the entire method invocation
                                    return null;
                                }
                            }
                        }

                        return super.visitMethodInvocation(method, ctx);
                    }

                    @Override
                    public @Nullable J visitBlock(J.Block block, ExecutionContext ctx) {
                        J b = super.visitBlock(block, ctx);
                        if (b != block && b instanceof J.Block && ((J.Block) b).getStatements().isEmpty() &&
                            ((J.Block) b).getEnd().getComments().isEmpty() && isInitializerOrNestedBlock()) {
                            return null;
                        }
                        return b;
                    }

                    @Override
                    public @Nullable J visitAssignment(J.Assignment assignment, ExecutionContext ctx) {
                        J a = super.visitAssignment(assignment, ctx);
                        return getCursor().pollMessage(REMOVE_STATEMENT) != null ? null : a;
                    }

                    private boolean isInitializerOrNestedBlock() {
                        return getCursor().getParentTreeCursor().getValue() instanceof J.Block;
                    }

                    private boolean isSelfAssignment(Cursor parent, Expression select) {
                        return parent.getValue() instanceof J.Assignment &&
                               SemanticallyEqual.areEqual(((J.Assignment) parent.getValue()).getVariable(), select);
                    }

                    private boolean isTransparentWrapper(Object tree) {
                        Class<?> c = tree.getClass();
                        return c.getName().startsWith("org.openrewrite.kotlin.") &&
                               ("ExpressionStatement".equals(c.getSimpleName()) || "StatementExpression".equals(c.getSimpleName()));
                    }

                    @Override
                    public @Nullable J visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                        J.VariableDeclarations mv = (J.VariableDeclarations) super.visitVariableDeclarations(multiVariable, ctx);
                        JavaType type = mv.getType();
                        if (type != null && BUILT_IN_MODULES.contains(TypeUtils.toString(type)) &&
                                mv.getVariables().stream().noneMatch(v -> customizedModules.contains(v.getSimpleName()))) {
                            return null;
                        }
                        return mv;
                    }

                    private boolean isRemovable(Expression arg) {
                        if (!isBuiltInModuleInstantiation(arg)) {
                            return false;
                        }
                        String mode = parameterNamesModuleMode(arg);
                        return mode == null || "DEFAULT".equals(mode);
                    }

                    private J withoutRemovableModules(J.MethodInvocation method, ExecutionContext ctx) {
                        for (String module : BUILT_IN_MODULES) {
                            maybeRemoveImport(module);
                        }
                        Space firstPrefix = method.getArguments().get(0).getPrefix();
                        List<Expression> kept = ListUtils.filter(method.getArguments(), arg -> !isRemovable(arg));
                        return super.visitMethodInvocation(method.withArguments(
                                ListUtils.mapFirst(kept, arg -> arg.withPrefix(firstPrefix))), ctx);
                    }

                    private J replaceWithConstructorDetector(J.MethodInvocation method, ExecutionContext ctx) {
                        String detector = method.getSelect() != null ?
                                CONSTRUCTOR_DETECTORS.get(parameterNamesModuleMode(method.getArguments().get(0))) : null;
                        if (detector == null) {
                            return super.visitMethodInvocation(method, ctx);
                        }
                        maybeRemoveImport(PARAMETER_NAMES_MODULE);
                        maybeRemoveImport(JSON_CREATOR);
                        maybeRemoveImport(JSON_CREATOR_MODE);
                        maybeAddImport(CONSTRUCTOR_DETECTOR);
                        boolean onBuilder = ADD_MODULE.matches(method);
                        String template = onBuilder ?
                                "#{any(" + MAPPER_BUILDER + ")}.constructorDetector(ConstructorDetector." + detector + ")" :
                                "#{any(" + OBJECT_MAPPER + ")}.setConstructorDetector(ConstructorDetector." + detector + ")";
                        J.MethodInvocation replaced = JavaTemplate.builder(template)
                                .imports(CONSTRUCTOR_DETECTOR)
                                .javaParser(templateParser(OBJECT_MAPPER, false, ctx))
                                .build()
                                .apply(getCursor(), method.getCoordinates().replace(), method.getSelect());
                        return replaced.getPadding().withSelect(replaced.getPadding().getSelect()
                                .withAfter(method.getPadding().getSelect().getAfter()));
                    }

                    private @Nullable String parameterNamesModuleMode(Expression arg) {
                        if (!(arg instanceof J.NewClass) || !TypeUtils.isOfClassType(arg.getType(), PARAMETER_NAMES_MODULE)) {
                            return null;
                        }
                        List<Expression> args = ((J.NewClass) arg).getArguments();
                        if (args.isEmpty() || args.get(0) instanceof J.Empty) {
                            return null;
                        }
                        Expression mode = args.get(0);
                        J.Identifier name = mode instanceof J.FieldAccess ? ((J.FieldAccess) mode).getName() :
                                mode instanceof J.Identifier ? (J.Identifier) mode : null;
                        if (name != null && name.getFieldType() != null &&
                                TypeUtils.isOfClassType(name.getFieldType().getOwner(), JSON_CREATOR_MODE)) {
                            return name.getSimpleName();
                        }
                        return "";
                    }

                    private boolean isBuiltInModuleInstantiation(Expression expr) {
                        if (customizedModules.contains(variableName(expr))) {
                            return false;
                        }
                        if (expr instanceof J.NewClass) {
                            J.NewClass newClass = (J.NewClass) expr;
                            if (newClass.getClazz() != null) {
                                JavaType type = newClass.getClazz().getType();
                                return type != null && BUILT_IN_MODULES.contains(TypeUtils.toString(type));
                            }
                        }
                        JavaType type = expr.getType();
                        return type != null && BUILT_IN_MODULES.contains(TypeUtils.toString(type));
                    }
                }
        );
    }
}
