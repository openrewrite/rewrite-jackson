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
import org.openrewrite.ScanningRecipe;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.Flag;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JContainer;
import org.openrewrite.java.tree.Javadoc;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Marks each call of a method that the code called on a Jackson 1 type, and that the Jackson 2 counterpart of the type
 * doesn't have with as many arguments, such as {@code BeanSerializerFactory.createSerializer(config, type, property)},
 * which Jackson 2 declares as {@code createSerializer(provider, type)}. No other recipe of the migration rewrites such
 * a call, and it no longer compiles. Runs after the types moved and the methods Jackson 2 renamed got their new names,
 * and reads what Jackson 2 declares from {@code jackson-core}, {@code jackson-databind} and
 * {@code jackson-annotations}, so the types of the companion modules are left alone.
 */
public class FindJackson1MethodsWithoutJackson2Equivalent extends ScanningRecipe<Set<Path>> {

    private static final String JACKSON2 = "com.fasterxml.jackson.";

    /**
     * Each Jackson 2 type and what it declares, or an empty set where Jackson 2 doesn't have the type.
     */
    private static final Map<String, Set<String>> JACKSON2_METHODS = new ConcurrentHashMap<>();

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) methods without a Jackson 2 equivalent";

    @Getter
    final String description = "Marks each call to a method of a Jackson 1 type whose Jackson 2 counterpart has no " +
                               "method of that name taking as many arguments, such as " +
                               "`BeanSerializerFactory.createSerializer(config, type, property)`. The migration moves " +
                               "the type and leaves the call, which no longer compiles.";

    /**
     * The source files that used Jackson 1 before the migration.
     */
    @Override
    public Set<Path> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<Path> jackson1Sources) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof J.CompilationUnit &&
                    new UsesType<>("org.codehaus.jackson..*", true).visit(tree, ctx) != tree) {
                    jackson1Sources.add(((SourceFile) tree).getSourcePath());
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<Path> jackson1Sources) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public boolean isAcceptable(SourceFile sourceFile, ExecutionContext ctx) {
                // Java only: the arguments of a call in another language, such as Scala's default ones, don't tell
                return sourceFile instanceof J.CompilationUnit && jackson1Sources.contains(sourceFile.getSourcePath());
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (m.getMarkers().findFirst(SearchResult.class).isPresent() || inJavadoc()) {
                    // Another recipe of the migration already tells what to do instead, or a Javadoc reference,
                    // which doesn't fail the build
                    return m;
                }
                String message = message(m.getMethodType(), arguments(m.getPadding().getArguments()), ctx);
                return message == null ? m : SearchResult.found(m, message);
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                // An anonymous class declares its own constructor, which calls the one of the class it extends
                JavaType.FullyQualified type = n.getClazz() == null ? null : TypeUtils.asFullyQualified(n.getClazz().getType());
                if (n.getConstructorType() == null || type == null || n.getMarkers().findFirst(SearchResult.class).isPresent() ||
                    inJavadoc()) {
                    return n;
                }
                String message = message(n.getConstructorType().withDeclaringType(type), arguments(n.getPadding().getArguments()), ctx);
                return message == null ? n : SearchResult.found(n, message);
            }
            private boolean inJavadoc() {
                return getCursor().firstEnclosing(Javadoc.class) != null;
            }
        };
    }

    /**
     * How many arguments a call passes, where a call without any holds an empty one, or -1 where it has no argument
     * list.
     */
    private static int arguments(@Nullable JContainer<Expression> container) {
        if (container == null) {
            return -1;
        }
        List<Expression> arguments = container.getElements();
        return arguments.size() == 1 && arguments.get(0) instanceof J.Empty ? 0 : arguments.size();
    }

    private static @Nullable String message(JavaType.@Nullable Method method, int arguments, ExecutionContext ctx) {
        if (method == null || arguments < 0) {
            return null;
        }
        JavaType.FullyQualified owner = TypeUtils.asFullyQualified(method.getDeclaringType());
        if (owner == null || !owner.getFullyQualifiedName().startsWith(JACKSON2)) {
            return null;
        }
        Set<String> declared = declared(owner.getFullyQualifiedName(), ctx);
        if (declared.isEmpty() || declared.contains(method.getName() + "/" + arguments) ||
            hasVarargs(declared, method.getName(), arguments)) {
            return null;
        }
        String type = owner.getClassName();
        return "<constructor>".equals(method.getName()) ?
                "Jackson 2's " + type + " has no constructor taking " + arguments + " arguments: construct it, or " +
                "the Jackson 2 type that took over this purpose, as Jackson 2 does" :
                "Jackson 2's " + type + " has no " + method.getName() + " taking " + arguments + " arguments: call " +
                "the Jackson 2 method that took over this purpose, or replace it with a com.fasterxml.jackson.databind.Module";
    }

    private static boolean hasVarargs(Set<String> declared, String name, int arguments) {
        for (int fixed = 0; fixed <= arguments; fixed++) {
            if (declared.contains(name + "/" + fixed + "...")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Each method and constructor the Jackson 2 type declares or inherits, as its name, a slash and the number of its
     * parameters, followed by {@code ...} for the fixed ones of a varargs method.
     */
    private static Set<String> declared(String jackson2Type, ExecutionContext ctx) {
        return JACKSON2_METHODS.computeIfAbsent(jackson2Type, t -> {
            JavaType.FullyQualified type = load(t, ctx);
            Set<String> declared = new HashSet<>();
            if (type != null) {
                collect(type, declared, new HashSet<>(), true);
            }
            return declared;
        });
    }

    private static void collect(JavaType.@Nullable FullyQualified type, Set<String> declared, Set<String> seen, boolean constructors) {
        if (type == null || !seen.add(type.getFullyQualifiedName())) {
            return;
        }
        for (JavaType.Method method : type.getMethods()) {
            boolean constructor = "<constructor>".equals(method.getName());
            if (constructor && !constructors) {
                continue;
            }
            int parameters = method.getParameterTypes().size();
            declared.add(method.getName() + "/" + parameters);
            if (method.hasFlags(Flag.Varargs)) {
                declared.add(method.getName() + "/" + (parameters - 1) + "...");
            }
        }
        collect(type.getSupertype(), declared, seen, false);
        for (JavaType.FullyQualified anInterface : type.getInterfaces()) {
            collect(anInterface, declared, seen, false);
        }
        if (type.getOwningClass() != null && !type.hasFlags(Flag.Static)) {
            // An inner class can call the methods of the class it is in
            collect(type.getOwningClass(), declared, seen, false);
        }
    }

    /**
     * The Jackson 2 type as {@code jackson-core}, {@code jackson-databind} and {@code jackson-annotations} declare it,
     * or null where they don't have it.
     */
    private static JavaType.@Nullable FullyQualified load(String jackson2Type, ExecutionContext ctx) {
        String name = jackson2Type.replace('$', '.');
        J.CompilationUnit stub = JavaParser.fromJavaVersion()
                .classpathFromResources(ctx, "jackson-databind-2", "jackson-core-2", "jackson-annotations-2")
                .build()
                .parse(ctx, "class Jackson2TypeStub { " + name + " field; }")
                .filter(J.CompilationUnit.class::isInstance)
                .map(J.CompilationUnit.class::cast)
                .findFirst()
                .orElse(null);
        if (stub == null) {
            return null;
        }
        J.VariableDeclarations field = (J.VariableDeclarations) stub.getClasses().get(0).getBody().getStatements().get(0);
        JavaType.FullyQualified type = TypeUtils.asFullyQualified(field.getType());
        return type == null || type instanceof JavaType.Unknown || type.getMethods().isEmpty() ? null : type;
    }
}
