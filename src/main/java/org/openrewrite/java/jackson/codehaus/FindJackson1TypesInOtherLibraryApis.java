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
import org.openrewrite.ScanningRecipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.*;

/**
 * Marks the calls, instantiations and overrides of methods that a library other than Jackson 1 declares with Jackson 1
 * types in their signature, such as Avro 1.7's {@code Schema.getJsonProp}, which returns a Jackson 1 {@code JsonNode}.
 * The migration moves the code around such a call to Jackson 2, and the library keeps Jackson 1, so the call no longer
 * compiles. Runs before the types move, while the signatures still name the Jackson 1 types; the marks stay on the code
 * once it moves.
 */
public class FindJackson1TypesInOtherLibraryApis extends ScanningRecipe<Set<String>> {

    private static final String JACKSON1 = "org.codehaus.jackson.";

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) types in the APIs of other libraries";

    @Getter
    final String description = "Marks each call, instantiation and override of a method that a library other than " +
                               "Jackson 1 declares with a Jackson 1 type among its parameters or as its result, such as " +
                               "Avro 1.7's `Schema.getJsonProp`. The migration to Jackson 2 moves the code around it and " +
                               "not the library, so the call no longer compiles until the library is upgraded to a " +
                               "version built on Jackson 2.";

    /**
     * The classes the sources declare, whose Jackson 1 types the migration moves with the rest of the code.
     */
    @Override
    public Set<String> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<String> declared) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                if (classDecl.getType() != null) {
                    declared.add(classDecl.getType().getFullyQualifiedName());
                }
                return super.visitClassDeclaration(classDecl, ctx);
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<String> declared) {
        return Preconditions.check(new UsesType<>("org.codehaus.jackson..*", true), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                String message = message(m.getMethodType(), m.getArguments(), declared);
                return message == null ? m : SearchResult.found(m, message);
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                JavaType.Method constructor = n.getConstructorType();
                if (constructor != null && n.getBody() != null) {
                    // An anonymous class's constructor is declared by the anonymous class, and passes its arguments
                    // on to the constructor of the class it extends, which decides
                    JavaType.FullyQualified supertype = n.getClazz() == null ? null : TypeUtils.asFullyQualified(n.getClazz().getType());
                    constructor = supertype == null ? null : constructor.withDeclaringType(supertype);
                }
                String message = message(constructor, n.getArguments(), declared);
                return message == null ? n : SearchResult.found(n, message);
            }

            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration m = super.visitMethodDeclaration(method, ctx);
                if (m.getMethodType() == null) {
                    return m;
                }
                JavaType.Method overridden = TypeUtils.findOverriddenMethod(m.getMethodType()).orElse(null);
                String message = message(overridden, null, declared);
                return message == null ? m : m.withName(SearchResult.found(m.getName(), message));
            }
        });
    }

    /**
     * What to tell about a method of another library whose declared signature holds a Jackson 1 type, or null. A call
     * that passes {@code null} for each Jackson 1 parameter names no Jackson 1 type, so it compiles either way.
     */
    private static @Nullable String message(JavaType.@Nullable Method method, @Nullable List<Expression> arguments,
                                            Set<String> declared) {
        if (method == null) {
            return null;
        }
        JavaType.FullyQualified owner = TypeUtils.asFullyQualified(method.getDeclaringType());
        if (owner == null || owner.getFullyQualifiedName().startsWith(JACKSON1) ||
            declared.contains(owner.getFullyQualifiedName())) {
            return null;
        }
        // The type of a call gives a type argument of its receiver in place of a type variable, such as the E of a
        // List<JsonNode>, so the signature the library declares decides
        JavaType.Method signature = declaredSignature(method, owner, new HashSet<>());
        if (signature == null) {
            // Without the declaration, a type argument can't be told from what the library declares
            return null;
        }
        String jackson1 = jackson1In(signature.getReturnType(), new HashSet<>());
        boolean onlyNullArguments = jackson1 == null && arguments != null;
        for (int i = 0; i < signature.getParameterTypes().size(); i++) {
            String parameter = jackson1In(signature.getParameterTypes().get(i), new HashSet<>());
            if (parameter != null) {
                jackson1 = jackson1 == null ? parameter : jackson1;
                onlyNullArguments = onlyNullArguments && arguments.size() == signature.getParameterTypes().size() &&
                                    J.Literal.isLiteralValue(arguments.get(i), null);
            }
        }
        if (jackson1 == null || onlyNullArguments) {
            return null;
        }
        String declaration = "<constructor>".equals(method.getName()) ?
                "This constructor of `" + owner.getFullyQualifiedName() + "`" :
                "`" + owner.getFullyQualifiedName() + "." + method.getName() + "`";
        return declaration + " is declared with Jackson 1's `" + jackson1 + "`, so this code won't compile after the " +
               "migration to Jackson 2. Upgrade the library to a version built on Jackson 2, or convert between the " +
               "Jackson 1 and Jackson 2 types here, for instance through their JSON text.";
    }

    /**
     * The method as the owner or one of its supertypes declares it, such as a static method a class inherits, or null
     * where none of them does.
     */
    private static JavaType.@Nullable Method declaredSignature(JavaType.Method method, JavaType.@Nullable FullyQualified owner,
                                                               Set<String> seen) {
        if (owner == null || !seen.add(owner.getFullyQualifiedName())) {
            return null;
        }
        for (JavaType.Method candidate : owner.getMethods()) {
            if (candidate.getName().equals(method.getName()) &&
                candidate.getParameterTypes().size() == method.getParameterTypes().size() &&
                erasuresMatch(candidate, method)) {
                return candidate;
            }
        }
        if ("<constructor>".equals(method.getName())) {
            return null;
        }
        JavaType.Method inherited = declaredSignature(method, owner.getSupertype(), seen);
        for (int i = 0; inherited == null && i < owner.getInterfaces().size(); i++) {
            inherited = declaredSignature(method, owner.getInterfaces().get(i), seen);
        }
        return inherited;
    }

    private static boolean erasuresMatch(JavaType.Method declared, JavaType.Method called) {
        for (int i = 0; i < declared.getParameterTypes().size(); i++) {
            JavaType d = declared.getParameterTypes().get(i);
            if (d instanceof JavaType.GenericTypeVariable) {
                continue;
            }
            JavaType.FullyQualified dType = TypeUtils.asFullyQualified(d);
            JavaType.FullyQualified cType = TypeUtils.asFullyQualified(called.getParameterTypes().get(i));
            if (dType != null && cType != null && !TypeUtils.fullyQualifiedNamesAreEqual(
                    dType.getFullyQualifiedName(), cType.getFullyQualifiedName())) {
                return false;
            }
        }
        return true;
    }

    /**
     * The name of a Jackson 1 type the type is or holds, such as {@code List<JsonNode>}, or null.
     */
    private static @Nullable String jackson1In(@Nullable JavaType type, Set<JavaType> seen) {
        if (type == null || !seen.add(type)) {
            return null;
        }
        if (type instanceof JavaType.Array) {
            return jackson1In(((JavaType.Array) type).getElemType(), seen);
        }
        if (type instanceof JavaType.Parameterized) {
            for (JavaType parameter : ((JavaType.Parameterized) type).getTypeParameters()) {
                String found = jackson1In(parameter, seen);
                if (found != null) {
                    return found;
                }
            }
            return jackson1In(((JavaType.Parameterized) type).getType(), seen);
        }
        if (type instanceof JavaType.GenericTypeVariable) {
            JavaType.GenericTypeVariable variable = (JavaType.GenericTypeVariable) type;
            // A wildcard such as ? extends JsonNode, but not a type variable such as E, which the caller decides
            if (!"?".equals(variable.getName())) {
                return null;
            }
            for (JavaType bound : variable.getBounds()) {
                String found = jackson1In(bound, seen);
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (type instanceof JavaType.FullyQualified &&
            ((JavaType.FullyQualified) type).getFullyQualifiedName().startsWith(JACKSON1)) {
            return ((JavaType.FullyQualified) type).getFullyQualifiedName();
        }
        return null;
    }
}
