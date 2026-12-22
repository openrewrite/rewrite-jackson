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
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class FindJackson1TypesWithoutJackson2Equivalent extends ScanningRecipe<FindJackson1TypesWithoutJackson2Equivalent.Accumulator> {

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) types without a Jackson 2 equivalent";

    @Getter
    final String description = "Marks each reference to a Jackson 1 (`org.codehaus.jackson`) type that is left after the " +
                               "migration to Jackson 2, which are the types Jackson 2 dropped without a counterpart of the " +
                               "same name, and names the Jackson 2 mechanism to use in its place. Also marks each " +
                               "instance created of a class from a dependency that is still built on Jackson 1, which " +
                               "Jackson 2 can't use, and each copy of Jackson 1's own source, which the migration leaves in place. " +
                               "Marks the Jackson 1 imports of the files the migration leaves on Jackson 1: those that " +
                               "use such a copy, and those of a Maven module that declares Jackson 1 `<optional>` or depends on " +
                               "one that does.";

    public static class Accumulator {
        /**
         * Fully qualified names of the classes the sources declare, such as {@code com.example.Outer$Inner}.
         */
        final Set<String> declared = new HashSet<>();

        /**
         * The types the sources use that are built on Jackson 1, by fully qualified name, each with the Jackson 1 type
         * it extends or implements, as they were before the migration.
         */
        final Map<String, String> builtOnJackson1 = new HashMap<>();

        /**
         * The projects that declare Jackson 1 optional, which the migration leaves on Jackson 1.
         */
        final WithoutOptionalJackson1.Accumulator optionalJackson1 = new WithoutOptionalJackson1.Accumulator();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    /**
     * Collects the classes the sources declare, which are no dependency's, whatever their type attribution says they
     * extend: a supertype the migration moved to Jackson 2 in the declaration can still be Jackson 1 in the type of an
     * expression that creates an instance of the class. Also collects the types in use that are built on Jackson 1,
     * since the scan sees the sources before the migration, which moves the Jackson 1 supertypes of a dependency's
     * class to Jackson 2 in the type attribution of the sources too.
     */
    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> javaScanner = javaScanner(acc);
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                WithoutOptionalJackson1.scan(tree, acc.optionalJackson1);
                return tree instanceof JavaSourceFile ? javaScanner.visit(tree, ctx) : tree;
            }
        };
    }

    private static TreeVisitor<?, ExecutionContext> javaScanner(Accumulator acc) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof JavaSourceFile) {
                    for (JavaType type : ((JavaSourceFile) tree).getTypesInUse().getTypesInUse()) {
                        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                        if (fq != null && !isJackson1(fq)) {
                            String jackson1 = jackson1Supertype(fq);
                            if (jackson1 != null) {
                                acc.builtOnJackson1.putIfAbsent(fq.getFullyQualifiedName(), jackson1);
                            }
                        }
                    }
                }
                return super.visit(tree, ctx);
            }

            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                if (classDecl.getType() != null) {
                    acc.declared.add(classDecl.getType().getFullyQualifiedName());
                }
                return super.visitClassDeclaration(classDecl, ctx);
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return Preconditions.check(Preconditions.or(
                new UsesType<>("org.codehaus.jackson..*", false),
                new UsesJackson1Subtype(acc.builtOnJackson1.keySet()),
                new UsesMissingJackson2NestedType()), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                // The migration leaves copies of Jackson 1's own source alone, as moved they would shadow Jackson 2's
                if (cu.getPackageDeclaration() != null &&
                    (cu.getPackageDeclaration().getPackageName() + ".").startsWith("org.codehaus.jackson.")) {
                    return cu.withPackageDeclaration(SearchResult.found(cu.getPackageDeclaration(),
                            "This is a copy of Jackson 1's own source, which the migration leaves in place, though " +
                            "it no longer compiles where it needs the Jackson 1 artifacts the migration removes: " +
                            "remove it, or port what it changes to Jackson 2 by hand"));
                }
                String leftOnJackson1 = WithoutOptionalJackson1.in(cu, acc.optionalJackson1) ?
                        "Jackson 1 is optional in this module or one it depends on, most likely one of several JSON " +
                        "libraries, so the migration leaves this file on Jackson 1: drop it, or keep it" :
                        usesCopyOfJackson1(cu, acc.declared) ?
                                "This file uses a copy of Jackson 1's own source, which the migration leaves in " +
                                "place, so it leaves this file on Jackson 1 too" : null;
                if (leftOnJackson1 != null) {
                    return cu.withImports(ListUtils.map(cu.getImports(), i -> i.getPackageName().startsWith("org.codehaus.jackson") ?
                            SearchResult.found(i, leftOnJackson1) : i));
                }
                return super.visitCompilationUnit(cu, ctx);
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                JavaType.FullyQualified type = TypeUtils.asFullyQualified(n.getType());
                String jackson1 = null;
                if (type != null && !isJackson1(type) && !acc.declared.contains(type.getFullyQualifiedName())) {
                    jackson1 = jackson1Supertype(type);
                    if (jackson1 == null) {
                        jackson1 = acc.builtOnJackson1.get(type.getFullyQualifiedName());
                    }
                }
                if (jackson1 != null && n.getBody() == null) {
                    return SearchResult.found(n, type.getFullyQualifiedName() + " is built on Jackson 1 (it extends " + jackson1 +
                                                 "), and Jackson 2 can't use it: upgrade the dependency that declares it to a " +
                                                 "version built on Jackson 2, or replace it with a class of your own");
                }
                return n;
            }

            @Override
            public J.Import visitImport(J.Import _import, ExecutionContext ctx) {
                return _import;
            }

            @Override
            public J.Package visitPackage(J.Package pkg, ExecutionContext ctx) {
                return pkg;
            }

            @Override
            public J.FieldAccess visitFieldAccess(J.FieldAccess fieldAccess, ExecutionContext ctx) {
                String message = message(fieldAccess.getType(), fieldAccess.getSimpleName(), ctx);
                if (message != null) {
                    return SearchResult.found(fieldAccess, message);
                }
                return super.visitFieldAccess(fieldAccess, ctx);
            }

            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                if (identifier.getFieldType() == null) {
                    String message = message(identifier.getType(), identifier.getSimpleName(), ctx);
                    if (message != null) {
                        return SearchResult.found(identifier, message);
                    }
                }
                return identifier;
            }
        });
    }

    /**
     * Whether the source uses a type that a copy of Jackson 1's own source in the repository declares, which {@link
     * OutsideJackson1Packages} keeps it from moving.
     */
    static boolean usesCopyOfJackson1(JavaSourceFile cu, Set<String> declared) {
        for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
            JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
            if (fq != null && isJackson1(fq) && declared.contains(fq.getFullyQualifiedName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJackson1(JavaType.FullyQualified type) {
        return type.getFullyQualifiedName().startsWith("org.codehaus.jackson.");
    }

    /**
     * The Jackson 1 type a type extends or implements, if any. After the migration only a type declared in a dependency
     * still does, since the migration moved the supertypes of the types in the sources to Jackson 2.
     */
    private static @Nullable String jackson1Supertype(JavaType.FullyQualified type) {
        Set<String> seen = new HashSet<>();
        Deque<JavaType.FullyQualified> queue = new ArrayDeque<>();
        queue.add(type);
        while (!queue.isEmpty()) {
            JavaType.FullyQualified next = queue.poll();
            if (!seen.add(next.getFullyQualifiedName())) {
                continue;
            }
            if (next != type && isJackson1(next)) {
                return next.getFullyQualifiedName();
            }
            if (next.getSupertype() != null) {
                queue.add(next.getSupertype());
            }
            queue.addAll(next.getInterfaces());
        }
        return null;
    }

    /**
     * Finds the source files that use a type built on Jackson 1, such as one from a dependency that still is, either
     * in their type attribution or among the types the scan found built on Jackson 1 before the migration.
     */
    private static class UsesJackson1Subtype extends JavaIsoVisitor<ExecutionContext> {
        private final Set<String> builtOnJackson1;

        UsesJackson1Subtype(Set<String> builtOnJackson1) {
            this.builtOnJackson1 = builtOnJackson1;
        }

        @Override
        public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
            if (tree instanceof JavaSourceFile) {
                for (JavaType type : ((JavaSourceFile) tree).getTypesInUse().getTypesInUse()) {
                    JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                    if (fq != null && !isJackson1(fq) &&
                        (builtOnJackson1.contains(fq.getFullyQualifiedName()) || jackson1Supertype(fq) != null)) {
                        return SearchResult.found((JavaSourceFile) tree);
                    }
                }
                return (J) tree;
            }
            return super.visit(tree, ctx);
        }
    }

    /**
     * Finds the source files that refer to a nested class of a Jackson 2 type that Jackson 2 doesn't have.
     */
    private static class UsesMissingJackson2NestedType extends JavaIsoVisitor<ExecutionContext> {
        @Override
        public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
            if (tree instanceof JavaSourceFile) {
                for (JavaType type : ((JavaSourceFile) tree).getTypesInUse().getTypesInUse()) {
                    JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                    if (fq != null && isMissingJackson2NestedType(fq.getFullyQualifiedName(), ctx)) {
                        return SearchResult.found((JavaSourceFile) tree);
                    }
                }
                return (J) tree;
            }
            return super.visit(tree, ctx);
        }
    }

    /**
     * The message for a type name that refers to a Jackson 1 type, or to a nested class that the migration gave the
     * Jackson 2 name of its outer class, which Jackson 2 doesn't have, or null when it names neither.
     */
    private static @Nullable String message(@Nullable JavaType type, String simpleName, ExecutionContext ctx) {
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
        if (fq == null || type instanceof JavaType.Parameterized ||
            !simpleName.equals(fq.getClassName().substring(fq.getClassName().lastIndexOf('.') + 1))) {
            return null;
        }
        String name = fq.getFullyQualifiedName();
        if (name.startsWith("org.codehaus.jackson.")) {
            return advice(name);
        }
        if (isMissingJackson2NestedType(name, ctx)) {
            return "Jackson 2 has no " + name.substring(name.lastIndexOf('.') + 1).replace('$', '.') +
                   ", which the migration named after its Jackson 1 counterpart. " + advice(name);
        }
        return null;
    }

    /**
     * Nested classes that Jackson 2 has below 2.12, where {@link MigratePropertyNamingStrategy} keeps them.
     */
    private static final Set<String> KEPT_BELOW_PROPERTY_NAMING_STRATEGIES = new HashSet<>(Arrays.asList(
            "com.fasterxml.jackson.databind.PropertyNamingStrategy$LowerCaseWithUnderscoresStrategy",
            "com.fasterxml.jackson.databind.PropertyNamingStrategy$PropertyNamingStrategyBase"));

    private static final String JACKSON2_CLASSES = FindJackson1TypesWithoutJackson2Equivalent.class.getName() + ".jackson2Classes";

    /**
     * Whether the name is that of a nested class of a type of {@code jackson-core}, {@code jackson-databind} or
     * {@code jackson-annotations} that has no such nested class: {@code ChangeType} moves a Jackson 1 type's nested
     * classes with it, also those, like {@code BeanSerializerFactory.ConfigImpl}, that Jackson 2 dropped.
     */
    private static boolean isMissingJackson2NestedType(String name, ExecutionContext ctx) {
        int nested = name.indexOf('$');
        if (nested < 0 || !(name.startsWith("com.fasterxml.jackson.core.") ||
                            name.startsWith("com.fasterxml.jackson.databind.") ||
                            name.startsWith("com.fasterxml.jackson.annotation."))) {
            return false;
        }
        Set<String> classes = ctx.computeMessageIfAbsent(JACKSON2_CLASSES, k -> jackson2Classes(ctx));
        return classes.contains(name.substring(0, nested)) && !classes.contains(name) &&
               !KEPT_BELOW_PROPERTY_NAMING_STRATEGIES.contains(name);
    }

    private static Set<String> jackson2Classes(ExecutionContext ctx) {
        Set<String> classes = new HashSet<>();
        for (Path jar : JavaParser.dependenciesFromResources(ctx, "jackson-core-2", "jackson-databind-2", "jackson-annotations-2")) {
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String entry = entries.nextElement().getName();
                    if (entry.endsWith(".class") && !entry.startsWith("META-INF/")) {
                        classes.add(entry.substring(0, entry.length() - ".class".length()).replace('/', '.'));
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return classes;
    }

    static String advice(String type) {
        if (type.startsWith("org.codehaus.jackson.map.ext.Joda") && type.contains("DateMidnight")) {
            return "Joda deprecated DateMidnight, and jackson-datatype-joda its serializers with it: hold the value in a " +
                   "LocalDate or DateTime, and register com.fasterxml.jackson.datatype.joda.JodaModule with ObjectMapper.registerModule";
        }
        if (type.startsWith("org.codehaus.jackson.xc.DomElementJson")) {
            return "Jackson 2 deprecated its counterpart in jackson-module-jaxb-annotations: write the DOM element with a " +
                   "serializer of your own, or as XML text with com.fasterxml.jackson.databind.ext.DOMSerializer, which changes the JSON";
        }
        if (type.startsWith("org.codehaus.jackson.map.ext.Joda")) {
            return "Jackson 2 handles Joda types in jackson-datatype-joda: register com.fasterxml.jackson.datatype.joda.JodaModule " +
                   "with ObjectMapper.registerModule, or name its serializers in com.fasterxml.jackson.datatype.joda.ser and .deser";
        }
        if (type.equals("org.codehaus.jackson.map.ser.CustomSerializerFactory")) {
            return "Jackson 2 has no CustomSerializerFactory: add the serializers to a com.fasterxml.jackson.databind.module.SimpleModule " +
                   "with addSerializer and register it with ObjectMapper.registerModule; addSerializer also applies to subclasses, " +
                   "where addSpecificMapping did not, so override findSerializer of the module's SimpleSerializers to keep a mapping exact";
        }
        if (type.equals("org.codehaus.jackson.map.deser.CustomDeserializerFactory")) {
            return "Jackson 2 has no CustomDeserializerFactory: add the deserializers to a com.fasterxml.jackson.databind.module.SimpleModule " +
                   "with addDeserializer and register it with ObjectMapper.registerModule";
        }
        if (type.startsWith("org.codehaus.jackson.xc.XmlAdapterJson")) {
            return "Jackson 2 applies @XmlJavaTypeAdapter through com.fasterxml.jackson.module.jaxb.JaxbAnnotationModule; register it, " +
                   "or wrap the XmlAdapter in com.fasterxml.jackson.module.jaxb.AdapterConverter";
        }
        if (type.endsWith("SerializerFactory") || type.contains("SerializerFactory$") || type.contains(".map.ser.")) {
            return "Jackson 2 has no counterpart of this serializer factory API: customize serialization with a " +
                   "com.fasterxml.jackson.databind.Module, such as a SimpleModule or a BeanSerializerModifier";
        }
        if (type.endsWith("DeserializerFactory") || type.contains("DeserializerFactory$") || type.contains(".map.deser.")) {
            return "Jackson 2 has no counterpart of this deserializer factory API: customize deserialization with a " +
                   "com.fasterxml.jackson.databind.Module, such as a SimpleModule or a BeanDeserializerModifier";
        }
        if (type.contains("Config$Feature") || type.contains("Config")) {
            return "Jackson 2 has no counterpart of this configuration type: configure the ObjectMapper with " +
                   "com.fasterxml.jackson.databind.SerializationFeature, DeserializationFeature or MapperFeature";
        }
        return "Jackson 2 has no counterpart of this Jackson 1 type: replace it with the Jackson 2 mechanism for the same purpose, " +
               "usually a com.fasterxml.jackson.databind.Module";
    }
}
