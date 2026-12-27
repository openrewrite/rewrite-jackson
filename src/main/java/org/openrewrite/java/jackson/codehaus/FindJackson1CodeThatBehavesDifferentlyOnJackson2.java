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
import org.openrewrite.*;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.text.PlainText;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/**
 * Code that compiles the same against Jackson 2 after the migration, but whose tests or behaviour change with it.
 */
public class FindJackson1CodeThatBehavesDifferentlyOnJackson2 extends ScanningRecipe<FindJackson1CodeThatBehavesDifferentlyOnJackson2.Accumulator> {

    private static final List<String> FINAL_IN_JACKSON_2 = Arrays.asList(
            "org.codehaus.jackson.map.SerializationConfig",
            "org.codehaus.jackson.map.DeserializationConfig");

    private static final List<MethodMatcher> MOCKITO_MOCKS = Arrays.asList(
            new MethodMatcher("org.mockito.Mockito mock(..)"),
            new MethodMatcher("org.mockito.Mockito spy(java.lang.Class)"));

    private static final List<MethodMatcher> EASYMOCK_MOCKS = Arrays.asList(
            new MethodMatcher("org.easymock.EasyMock create*Mock(..)"),
            new MethodMatcher("org.easymock.EasyMock *Mock(java.lang.Class)"));

    private static final List<MethodMatcher> MOCKS = ListUtils.concatAll(MOCKITO_MOCKS, EASYMOCK_MOCKS);

    private static final String PARSER_DELEGATE = "org.codehaus.jackson.util.JsonParserDelegate";
    private static final String PARSE_EXCEPTION = "org.codehaus.jackson.JsonParseException";
    private static final String CODEHAUS_PACKAGE = "org.codehaus.jackson";

    @Getter
    final String displayName = "Find Jackson Codehaus (legacy) code that behaves differently on Jackson 2";

    @Getter
    final String description = "Marks code that the migration to Jackson 2 moves without a compile error but whose " +
                               "behaviour changes: overrides of `JsonParserDelegate` methods, which Jackson 2's " +
                               "deserializers may no longer call; mocks of `SerializationConfig` and " +
                               "`DeserializationConfig`, which Jackson 2 makes final, other than with Mockito's inline mock " +
                               "maker, the default from Mockito 5; and expectations of a " +
                               "`JsonParseException`, which Jackson 2 throws for less malformed input, such as truncated " +
                               "JSON, that it reports with a `JsonMappingException`. Leaves alone copies of Jackson 1's own " +
                               "source, in its `org.codehaus.jackson` packages.";

    /**
     * The projects that mock with Mockito's inline mock maker, which mocks final classes: Mockito 5 and later, where it
     * is the default, or {@code mockito-inline}. And the build files and {@code mockito-extensions} files that select
     * it, which real LSTs give no project, so that the module of each is found by its path.
     */
    static class Accumulator {
        final Set<JavaProject> inlineMockMaker = new HashSet<>();
        final Set<Path> buildFiles = new HashSet<>();
        final Set<Path> inlineMockMakerFiles = new HashSet<>();

        boolean mocksFinalClasses(JavaSourceFile cu) {
            if (cu.getMarkers().findFirst(JavaProject.class).filter(inlineMockMaker::contains).isPresent()) {
                return true;
            }
            Path module = moduleOf(cu.getSourcePath());
            for (Path file : inlineMockMakerFiles) {
                if (Objects.equals(module, moduleOf(file))) {
                    return true;
                }
            }
            return false;
        }

        private @Nullable Path moduleOf(Path sourcePath) {
            Path module = null;
            int depth = -1;
            for (Path buildFile : buildFiles) {
                Path dir = buildFile.getParent() == null ? Paths.get("") : buildFile.getParent();
                int dirDepth = dir.toString().isEmpty() ? 0 : dir.getNameCount();
                if ((dirDepth == 0 || sourcePath.startsWith(dir)) && dirDepth > depth) {
                    module = dir;
                    depth = dirDepth;
                }
            }
            return module;
        }
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || tree instanceof JavaSourceFile) {
                    return tree;
                }
                Path sourcePath = ((SourceFile) tree).getSourcePath();
                String fileName = sourcePath.getFileName() == null ? "" : sourcePath.getFileName().toString();
                if ("pom.xml".equals(fileName) || "build.gradle".equals(fileName) || "build.gradle.kts".equals(fileName)) {
                    acc.buildFiles.add(sourcePath);
                }
                if (sourcePath.toString().replace('\\', '/').endsWith("mockito-extensions/org.mockito.plugins.MockMaker")) {
                    // A file with no extension can arrive unparsed, as a Quark, and then most likely selects the
                    // inline mock maker, as Mockito's own docs suggest
                    if (!(tree instanceof PlainText) || ((PlainText) tree).getText().toLowerCase().contains("inline")) {
                        acc.inlineMockMakerFiles.add(sourcePath);
                    }
                    return tree;
                }
                JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
                if (project == null || acc.inlineMockMaker.contains(project)) {
                    return tree;
                }
                List<ResolvedDependency> dependencies = new ArrayList<>();
                tree.getMarkers().findFirst(MavenResolutionResult.class).ifPresent(mrr -> {
                    for (List<ResolvedDependency> resolved : mrr.getDependencies().values()) {
                        dependencies.addAll(resolved);
                    }
                });
                tree.getMarkers().findFirst(GradleProject.class).ifPresent(gradle -> {
                    for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                        for (ResolvedDependency resolved : configuration.getResolved()) {
                            dependencies.add(resolved);
                            ResolvedDependency core = resolved.findDependency("org.mockito", "mockito-core");
                            if (core != null) {
                                dependencies.add(core);
                            }
                            ResolvedDependency inline = resolved.findDependency("org.mockito", "mockito-inline");
                            if (inline != null) {
                                dependencies.add(inline);
                            }
                        }
                    }
                });
                for (ResolvedDependency dependency : dependencies) {
                    if ("org.mockito".equals(dependency.getGroupId()) &&
                        ("mockito-inline".equals(dependency.getArtifactId()) ||
                         "mockito-core".equals(dependency.getArtifactId()) && majorAtLeast(dependency.getVersion(), 5))) {
                        acc.inlineMockMaker.add(project);
                        break;
                    }
                }
                return tree;
            }
        };
    }

    private static boolean majorAtLeast(String version, int major) {
        try {
            return Integer.parseInt(version.split("[.-]", 2)[0]) >= major;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return Preconditions.check(new UsesType<>("org.codehaus.jackson..*", false), new JavaIsoVisitor<ExecutionContext>() {
            boolean mockitoMocksFinalClasses;

            @Override
            public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof JavaSourceFile) {
                    JavaSourceFile cu = (JavaSourceFile) tree;
                    // A copy of Jackson 1's own source is left alone, as it is what the migration moves away from
                    if (cu.getPackageDeclaration() != null &&
                        (cu.getPackageDeclaration().getPackageName() + ".").startsWith(CODEHAUS_PACKAGE + ".")) {
                        return cu;
                    }
                    mockitoMocksFinalClasses = acc.mocksFinalClasses(cu);
                }
                return super.visit(tree, ctx);
            }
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
                    return m.withName(SearchResult.found(m.getName(), "Jackson 2's deserializers call " +
                            "different parser methods than Jackson 1's did, such as `getValueAsString()` and " +
                            "`getIntValue()`. This override may no longer see every value it checks or changes."));
                }
                return m;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                for (MethodMatcher mock : mockitoMocksFinalClasses ? EASYMOCK_MOCKS : MOCKS) {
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
                        if (!mockitoMocksFinalClasses && (TypeUtils.isOfClassType(annotation.getType(), "org.mockito.Mock") ||
                                                          TypeUtils.isOfClassType(annotation.getType(), "org.mockito.Spy")) ||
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
                    return SearchResult.found(f, "For some malformed input, such as truncated JSON, Jackson 2 throws a " +
                            "`JsonMappingException` such as `MismatchedInputException` instead of a " +
                            "`JsonParseException`.");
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
        return "`" + type + "` is final in Jackson 2, so EasyMock and Mockito before version 5 can't mock it. Use a " +
               "real instance, or Mockito's inline mock maker, which is the default from Mockito 5.";
    }
}
