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
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.DeclaresMethod;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Collections.emptyList;
import static java.util.Collections.singleton;
import static java.util.Collections.singletonList;
import static org.openrewrite.Tree.randomId;

public class BeanDescriptionToSupplierInModifiers extends Recipe {

    private static final String BEAN_DESCRIPTION = "com.fasterxml.jackson.databind.BeanDescription";
    private static final String SUPPLIER = BEAN_DESCRIPTION + "$Supplier";
    private static final MethodMatcher DESERIALIZER_MODIFIER =
            new MethodMatcher("com.fasterxml.jackson.databind.deser.BeanDeserializerModifier *(..)", true);
    private static final MethodMatcher SERIALIZER_MODIFIER =
            new MethodMatcher("com.fasterxml.jackson.databind.ser.BeanSerializerModifier *(..)", true);

    // The methods of `BeanDescription` that `BeanDescription.Supplier` has too, where they avoid the introspection
    private static final Set<String> METHODS_OF_SUPPLIER =
            new HashSet<>(Arrays.asList("getBeanClass", "getClassAnnotations", "getClassInfo", "getType"));

    @Getter
    final String displayName = "Take a `BeanDescription.Supplier` in overrides of Jackson's bean modifiers";

    @Getter
    final String description = "In Jackson 3, the methods of `BeanDeserializerModifier` and `BeanSerializerModifier` take a " +
            "`BeanDescription.Supplier` instead of a `BeanDescription`. This recipe changes the parameter of methods that " +
            "override them, and calls `get()` where the method needs the `BeanDescription` itself.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(new DeclaresMethod<>(DESERIALIZER_MODIFIER), new DeclaresMethod<>(SERIALIZER_MODIFIER)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                        J.MethodDeclaration md = super.visitMethodDeclaration(method, ctx);
                        JavaType.Method type = md.getMethodType();
                        if (type == null || md.isConstructor() || !TypeUtils.isOverride(type) || !isModifierMethod(type)) {
                            return md;
                        }
                        for (Statement parameter : md.getParameters()) {
                            if (parameter instanceof J.VariableDeclarations &&
                                TypeUtils.isOfClassType(((J.VariableDeclarations) parameter).getType(), BEAN_DESCRIPTION)) {
                                String name = ((J.VariableDeclarations) parameter).getVariables().get(0).getSimpleName();
                                return isAssigned(md, name) ? md : takeSupplier(md, type, name, ctx);
                            }
                        }
                        return md;
                    }

                    private J.MethodDeclaration takeSupplier(J.MethodDeclaration md, JavaType.Method type, String name, ExecutionContext ctx) {
                        JavaType supplier = JavaType.ShallowClass.build(SUPPLIER);
                        JavaType.Method newType = type.withParameterTypes(ListUtils.map(type.getParameterTypes(),
                                t -> TypeUtils.isOfClassType(t, BEAN_DESCRIPTION) ? supplier : t));
                        J.MethodDeclaration m = md.withMethodType(newType).withName(md.getName().withType(newType));
                        m = m.withParameters(ListUtils.map(m.getParameters(), p -> {
                            if (!(p instanceof J.VariableDeclarations)) {
                                return p;
                            }
                            J.VariableDeclarations vd = (J.VariableDeclarations) p;
                            TypeTree typeExpression = vd.getTypeExpression();
                            if (!(typeExpression instanceof Expression) || !TypeUtils.isOfClassType(vd.getType(), BEAN_DESCRIPTION)) {
                                return p;
                            }
                            J.Identifier simpleName = new J.Identifier(randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), "Supplier", supplier, null);
                            return vd
                                    .withTypeExpression(new J.FieldAccess(randomId(), typeExpression.getPrefix(), Markers.EMPTY,
                                            ((Expression) typeExpression).withPrefix(Space.EMPTY), JLeftPadded.build(simpleName), supplier))
                                    .withVariables(ListUtils.map(vd.getVariables(), v -> {
                                        JavaType.Variable variable = v.getVariableType() == null ? null : v.getVariableType().withType(supplier);
                                        return v.withVariableType(variable).withName(v.getName().withType(supplier).withFieldType(variable));
                                    }));
                        }));
                        return m.withBody((J.Block) new UseSupplier(name, supplier).visit(m.getBody(), ctx, new Cursor(getCursor().getParent(), m)));
                    }

                    private boolean isAssigned(J.MethodDeclaration md, String name) {
                        AtomicBoolean assigned = new AtomicBoolean();
                        new JavaIsoVisitor<AtomicBoolean>() {
                            @Override
                            public J.Assignment visitAssignment(J.Assignment assignment, AtomicBoolean found) {
                                if (assignment.getVariable().unwrap() instanceof J.Identifier &&
                                    name.equals(((J.Identifier) assignment.getVariable().unwrap()).getSimpleName())) {
                                    found.set(true);
                                }
                                return super.visitAssignment(assignment, found);
                            }
                        }.visit(md.getBody(), assigned);
                        return assigned.get();
                    }
                }
        );
    }

    private static boolean isModifierMethod(JavaType.Method type) {
        return DESERIALIZER_MODIFIER.matches(type) || SERIALIZER_MODIFIER.matches(type);
    }

    private static class UseSupplier extends JavaVisitor<ExecutionContext> {
        private final String name;
        private final JavaType supplier;

        private UseSupplier(String name, JavaType supplier) {
            this.name = name;
            this.supplier = supplier;
        }

        @Override
        public J visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
            // A method of a nested class whose own parameter hides this one
            for (Statement parameter : method.getParameters()) {
                if (parameter instanceof J.VariableDeclarations &&
                    name.equals(((J.VariableDeclarations) parameter).getVariables().get(0).getSimpleName())) {
                    return method;
                }
            }
            return super.visitMethodDeclaration(method, ctx);
        }

        @Override
        public J visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
            JavaType.Variable variable = identifier.getFieldType();
            if (!name.equals(identifier.getSimpleName()) || variable == null ||
                !(variable.getOwner() instanceof JavaType.Method) || !TypeUtils.isOfClassType(variable.getType(), BEAN_DESCRIPTION)) {
                return identifier;
            }
            J.Identifier supplied = identifier.withType(supplier).withFieldType(variable.withType(supplier));
            Object parent = getCursor().getParentTreeCursor().getValue();
            if (parent instanceof J.MethodInvocation) {
                J.MethodInvocation call = (J.MethodInvocation) parent;
                if (call.getSelect() == identifier ? METHODS_OF_SUPPLIER.contains(call.getSimpleName()) :
                        call.getMethodType() != null && isModifierMethod(call.getMethodType())) {
                    return supplied;
                }
            }
            JavaType.Method get = new JavaType.Method(null, Flag.Public.getBitMask() | Flag.Abstract.getBitMask(),
                    (JavaType.FullyQualified) supplier, "get", variable.getType(), (String[]) null, null, null, null, null, null);
            return new J.MethodInvocation(randomId(), identifier.getPrefix(), Markers.EMPTY,
                    JRightPadded.build(supplied.withPrefix(Space.EMPTY)), null,
                    new J.Identifier(randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), "get", get, null),
                    JContainer.build(singletonList(JRightPadded.build(
                            (Expression) new J.Empty(randomId(), Space.EMPTY, Markers.EMPTY)))), get);
        }

        @Override
        public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
            J.MethodInvocation mi = (J.MethodInvocation) super.visitMethodInvocation(method, ctx);
            JavaType.Method type = mi.getMethodType();
            if (type == null) {
                return mi;
            }
            if (mi.getSelect() != null && TypeUtils.isOfClassType(mi.getSelect().getType(), SUPPLIER) &&
                METHODS_OF_SUPPLIER.contains(mi.getSimpleName())) {
                type = type.withDeclaringType((JavaType.FullyQualified) supplier);
            } else if (isModifierMethod(type)) {
                type = type.withParameterTypes(ListUtils.map(type.getParameterTypes(),
                        t -> TypeUtils.isOfClassType(t, BEAN_DESCRIPTION) ? supplier : t));
            } else {
                return mi;
            }
            return mi.withMethodType(type).withName(mi.getName().withType(type));
        }
    }
}
