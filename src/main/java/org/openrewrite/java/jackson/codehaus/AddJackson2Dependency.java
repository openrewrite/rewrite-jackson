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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.AddDependencyVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.java.dependencies.AddDependency;
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.table.MavenMetadataFailures;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedManagedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.maven.tree.Version;
import org.openrewrite.xml.tree.Xml;

import java.util.*;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static java.util.Objects.requireNonNull;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.MINIMUM_JACKSON_2;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.MINIMUM_JACKSON_2_RELEASE;

/**
 * Adds the Jackson 2 artifact where the types it is for are used, and leaves alone the build files that already
 * declare it, where {@link AddDependency} would move the declared version to the newest release, and the modules
 * where an artifact that brings it is added to every source set that uses its types, where it would be added to a
 * narrower scope than that artifact brings it in, such as the test scope when only tests use it directly, and so
 * hide it from the main code. An artifact used in the main source set is available to every source set; one used
 * only in another source set, such as the tests, is available to that source set alone.
 */
@Getter
@EqualsAndHashCode(callSuper = false, exclude = "delegate")
class AddJackson2Dependency extends ScanningRecipe<AddJackson2Dependency.Accumulator> {
    private static final String MAIN = "main";

    private final String groupId;
    private final String artifactId;
    private final String version;
    private final String onlyIfUsing;
    private final List<String> notIfUsing;
    private final transient AddDependency delegate;

    AddJackson2Dependency(String groupId, String artifactId, String version, String onlyIfUsing, List<String> notIfUsing) {
        this.groupId = groupId;
        this.artifactId = artifactId;
        this.version = version;
        this.onlyIfUsing = onlyIfUsing;
        this.notIfUsing = notIfUsing;
        this.delegate = addDependency(version);
    }

    private final String displayName = "Add a Jackson 2 dependency where its types are used";

    private final String description = "Adds the Jackson 2 artifact to the modules that use the types it is for and don't declare it.";

    @Override
    public String getInstanceNameSuffix() {
        return String.format("`%s:%s` if using `%s`", groupId, artifactId, onlyIfUsing);
    }

    static class Accumulator {
        AddDependency.@Nullable Accumulator delegate;

        /**
         * The source sets of each project that use the types this artifact is for, such as {@code main} and {@code test}.
         */
        final Map<JavaProject, Set<String>> using = new HashMap<>();

        /**
         * The source sets of each project that use the types of an artifact that brings this one, such as {@code main}.
         */
        final Map<JavaProject, Set<String>> broughtIn = new HashMap<>();

        /**
         * The Maven scope and the Gradle configuration of each project's own Jackson 1 declarations, as the build
         * files were before they changed, where they are to be kept for the Jackson 2 artifact, such as
         * {@code {"provided", null}} for a POM or {@code {null, "testImplementation"}} for a Gradle build file.
         */
        final Map<JavaProject, String[]> declaredScopes = new HashMap<>();

        boolean isExcluded(JavaProject project) {
            Set<String> usedIn = using.get(project);
            Set<String> bringingIn = broughtIn.get(project);
            if (usedIn == null || bringingIn == null) {
                return false;
            }
            if (bringingIn.contains(MAIN)) {
                return true;
            }
            return bringingIn.containsAll(usedIn);
        }
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        Accumulator acc = new Accumulator();
        acc.delegate = delegate.getInitialValue(ctx);
        return acc;
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> scanner = delegate.getScanner(requireNonNull(acc.delegate));
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                scanner.visit(tree, ctx);
                if (tree instanceof Xml.Document ||
                    tree instanceof SourceFile && IsBuildGradle.matches(((SourceFile) tree).getSourcePath())) {
                    SourceFile buildFile = (SourceFile) tree;
                    buildFile.getMarkers().findFirst(JavaProject.class).ifPresent(project -> {
                        String scope = declaredMavenScope(buildFile);
                        String configuration = declaredGradleConfiguration(buildFile);
                        if (scope != null || configuration != null) {
                            acc.declaredScopes.put(project, new String[]{scope, configuration});
                        }
                    });
                }
                if (tree instanceof JavaSourceFile) {
                    JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
                    if (project != null) {
                        String sourceSet = tree.getMarkers().findFirst(JavaSourceSet.class)
                                .map(JavaSourceSet::getName)
                                .orElse(MAIN);
                        if (new UsesType<>(onlyIfUsing, true).visit(tree, ctx) != tree) {
                            acc.using.computeIfAbsent(project, p -> new HashSet<>()).add(sourceSet);
                        }
                        for (String type : notIfUsing) {
                            if (new UsesType<>(type, false).visit(tree, ctx) != tree) {
                                acc.broughtIn.computeIfAbsent(project, p -> new HashSet<>()).add(sourceSet);
                                break;
                            }
                        }
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> notExcluded = new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile &&
                    !tree.getMarkers().findFirst(JavaProject.class).map(acc::isExcluded).orElse(false)) {
                    return SearchResult.found(tree);
                }
                return tree;
            }
        };
        Map<String, TreeVisitor<?, ExecutionContext>> byVersion = new HashMap<>();
        TreeVisitor<?, ExecutionContext> add = new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                SourceFile sourceFile = (SourceFile) tree;
                JavaProject project = sourceFile.getMarkers().findFirst(JavaProject.class).orElse(null);
                if (project == null || isDeclaredForEverySourceSetUsing(sourceFile, acc.using.getOrDefault(project, emptySet()))) {
                    return tree;
                }
                String alignedVersion = alignedVersion(sourceFile, artifactId, version);
                String[] declared = acc.declaredScopes.get(project);
                String mavenScope = declared == null ? null : declared[0];
                String gradleConfiguration = declared == null ? null : declared[1];
                Tree t = byVersion.computeIfAbsent(alignedVersion + "|" + mavenScope + "|" + gradleConfiguration,
                                v -> addDependency(alignedVersion, mavenScope, gradleConfiguration).getVisitor(requireNonNull(acc.delegate)))
                        .visit(tree, ctx);
                if (t == tree && tree instanceof JavaSourceFile && IsBuildGradle.matches(sourceFile.getSourcePath())) {
                    // AddDependency adds nothing to a configuration whose classpaths another configuration
                    // gives the artifact, such as implementation when testImplementation declares it, though
                    // the compile classpath of the main code doesn't get it from there
                    t = addToGradleConfigurations(sourceFile, acc.using.getOrDefault(project, emptySet()),
                            alignedVersion, gradleConfiguration, ctx);
                }
                return t;
            }
        };
        return Preconditions.check(notExcluded, add);
    }

    private AddDependency addDependency(@Nullable String version) {
        return addDependency(version, null, null);
    }

    private AddDependency addDependency(@Nullable String version, @Nullable String scope, @Nullable String configuration) {
        return new AddDependency(groupId, artifactId, version, null, onlyIfUsing,
                null, null, null, configuration, scope, null, null, null, true);
    }

    /**
     * Whether the build file already declares the artifact on the compile classpath of every source set that uses
     * the types it is for, where {@link AddDependency} has nothing to add, or would move the version of the
     * declaration, which a platform may decide, to the newest release. A declaration that is only on another
     * classpath, such as the tests' one when the main code uses the types, doesn't count: the artifact is added for
     * the source set that lacks it.
     */
    private boolean isDeclaredForEverySourceSetUsing(SourceFile sourceFile, Set<String> sourceSets) {
        MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (maven == null && gradle == null) {
            return false;
        }
        if (sourceSets.isEmpty()) {
            // Nothing uses the types, so there is nothing to add; any declaration counts, as it did before
            return maven != null ? declaresInMaven(maven, Scope.Test) : declaresInGradle(gradle, null);
        }
        for (String sourceSet : sourceSets) {
            boolean declared = maven != null ?
                    MAIN.equals(sourceSet) ?
                            declaresInMaven(maven, Scope.Compile) || declaresInMaven(maven, Scope.Provided) :
                            declaresInMaven(maven, Scope.Test) :
                    declaresInGradle(gradle, MAIN.equals(sourceSet) ? "compileClasspath" : sourceSet + "CompileClasspath");
            if (!declared) {
                return false;
            }
        }
        return true;
    }

    private Tree addToGradleConfigurations(SourceFile sourceFile, Set<String> sourceSets, @Nullable String version,
                                           @Nullable String declaredConfiguration, ExecutionContext ctx) {
        GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (gradle == null) {
            return sourceFile;
        }
        // As AddDependency, nothing is added to a classpath that already gets the artifact, if only transitively
        List<String> configurations = new ArrayList<>();
        if (sourceSets.contains(MAIN) && !resolvesInGradle(gradle, "compileClasspath")) {
            configurations.add(declaredConfiguration != null ? declaredConfiguration : "implementation");
        } else if (!sourceSets.contains(MAIN)) {
            for (String sourceSet : sourceSets) {
                if (!resolvesInGradle(gradle, sourceSet + "CompileClasspath")) {
                    configurations.add(declaredConfiguration != null ? declaredConfiguration : sourceSet + "Implementation");
                }
            }
        }
        Tree t = sourceFile;
        for (String configuration : configurations) {
            if (gradle.getConfiguration(configuration) != null) {
                t = new AddDependencyVisitor(groupId, artifactId, version, null, configuration, null, null,
                        new MavenMetadataFailures(this), AddJackson2Dependency::isTopLevel, null).visitNonNull(t, ctx);
            }
        }
        return t;
    }

    private boolean resolvesInGradle(GradleProject gradle, String classpath) {
        GradleDependencyConfiguration configuration = gradle.getConfiguration(classpath);
        return configuration == null || declaresInGradle(gradle, classpath) ||
               configuration.findResolvedDependency(groupId, artifactId) != null;
    }

    private static boolean isTopLevel(Cursor cursor) {
        if (cursor.getValue() instanceof J.Block) {
            return cursor.getParentOrThrow().getValue() instanceof JavaSourceFile;
        }
        return cursor.getParentOrThrow().firstEnclosing(J.MethodInvocation.class) == null;
    }

    private boolean declaresInMaven(MavenResolutionResult maven, Scope scope) {
        for (ResolvedDependency d : maven.getDependencies().getOrDefault(scope, emptyList())) {
            if (d.isDirect() && groupId.equals(d.getGroupId()) && artifactId.equals(d.getArtifactId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the classpath, or with none, any configuration, declares the artifact in itself or in a
     * configuration it extends.
     */
    private boolean declaresInGradle(GradleProject gradle, @Nullable String classpath) {
        List<GradleDependencyConfiguration> configurations;
        if (classpath == null) {
            configurations = gradle.getConfigurations();
        } else {
            GradleDependencyConfiguration configuration = gradle.getConfiguration(classpath);
            if (configuration == null) {
                return false;
            }
            configurations = new ArrayList<>(configuration.allExtendsFrom());
            configurations.add(configuration);
        }
        for (GradleDependencyConfiguration configuration : configurations) {
            if (configuration.findRequestedDependency(groupId, artifactId) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * The scope of the module's own Jackson 1 declarations, where none of them is on the classpath its consumers
     * see: {@code provided}, or {@code test} when they are all in the test scope. The Jackson 2 artifact replacing
     * them belongs in that scope too, rather than in the one usage would put it in, which would make the module's
     * consumers pull it in. Null, so that usage decides, where Jackson 1 comes transitively or is declared in any
     * other scope.
     */
    private static @Nullable String declaredMavenScope(SourceFile sourceFile) {
        MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        if (maven == null) {
            return null;
        }
        String declared = null;
        for (Dependency d : maven.getPom().getRequestedDependencies()) {
            if (!CODEHAUS.equals(d.getGroupId())) {
                continue;
            }
            String scope = d.getScope() == null ? "compile" : d.getScope();
            if (!"provided".equals(scope) && !"test".equals(scope)) {
                return null;
            }
            if (declared == null || "provided".equals(scope)) {
                declared = scope;
            }
        }
        return declared;
    }

    /**
     * The configuration of the module's own Jackson 1 declarations, where they are all in one configuration that
     * only compiles against them, such as {@code compileOnly}, for the same reason as {@link #declaredMavenScope}.
     */
    private static @Nullable String declaredGradleConfiguration(SourceFile sourceFile) {
        GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (gradle == null) {
            return null;
        }
        String declared = null;
        for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
            if (configuration.isCanBeResolved()) {
                // A classpath lists what the configurations it extends declare
                continue;
            }
            for (Dependency d : configuration.getRequested()) {
                if (!CODEHAUS.equals(d.getGroupId())) {
                    continue;
                }
                String name = configuration.getName();
                if (!COMPILE_ONLY_CONFIGURATIONS.contains(name) || declared != null && !declared.equals(name)) {
                    return null;
                }
                declared = name;
            }
        }
        return declared;
    }

    private static final Set<String> COMPILE_ONLY_CONFIGURATIONS = new HashSet<>(Arrays.asList(
            "compileOnly", "compileOnlyApi", "testCompileOnly", "providedCompile", "provided"));

    /**
     * The version to add the artifact at: that of the Jackson 2 artifacts the build file already declares, as it is
     * written there, or the version option when it declares none. {@code jackson-annotations} doesn't share their
     * versions: since 2.20 it is versioned 2.20, 2.21 and so on, without their patch number, it has no
     * micro-patches such as 2.12.7.1, and before 2.10 it had only the first release of each minor version.
     * Null, for no version, where a Gradle build takes its Jackson 2 versions from the Jackson BOM.
     */
    static @Nullable String alignedVersion(SourceFile sourceFile, String artifactId, @Nullable String version) {
        return alignedVersion(sourceFile, artifactId, version, true);
    }

    /**
     * @param asWritten whether a Maven version is taken as the build file writes it, such as a property, or as it
     *                  resolves.
     */
    static @Nullable String alignedVersion(SourceFile sourceFile, String artifactId, @Nullable String version, boolean asWritten) {
        String aligned = alignedVersionAsDeclared(sourceFile, artifactId, version, asWritten);
        // A version below the one the migrated code needs, as written rather than through a property, which
        // UpgradeJackson2ToMinimumVersion upgrades where it is defined
        if (aligned != null && aligned.matches("\\d+(\\.\\d+)+") &&
            new Version(aligned).compareTo(new Version(MINIMUM_JACKSON_2)) < 0) {
            return MINIMUM_JACKSON_2_RELEASE;
        }
        return aligned;
    }

    private static @Nullable String alignedVersionAsDeclared(SourceFile sourceFile, String artifactId, @Nullable String version, boolean asWritten) {
        String[] others = null;
        String[] annotations = null;
        MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        if (maven != null) {
            for (List<ResolvedDependency> dependencies : maven.getDependencies().values()) {
                for (ResolvedDependency d : dependencies) {
                    if (d.isDirect() && isJackson2(d.getGroupId(), d.getArtifactId()) && d.getRequested().getVersion() != null) {
                        String[] found = {asWritten ? d.getRequested().getVersion() : d.getVersion(), d.getVersion()};
                        if ("jackson-annotations".equals(d.getArtifactId())) {
                            annotations = newer(annotations, found);
                        } else {
                            others = newer(others, found);
                        }
                    }
                }
            }
            if (others == null && annotations == null) {
                // No direct, versioned Jackson 2 artifact: the version dependencyManagement gives jackson-core,
                // jackson-databind or jackson-annotations, as the POM or its parent writes it (such as
                // ${fasterxml.jackson.version}), or as an imported BOM resolves it. A module managed on its own,
                // such as an old jackson-datatype-joda, doesn't decide the version of the Jackson 2 core
                for (ResolvedManagedDependency managed : maven.getPom().getDependencyManagement()) {
                    if (!"com.fasterxml.jackson.core".equals(managed.getGroupId()) || managed.getVersion() == null) {
                        continue;
                    }
                    String written = managed.getRequestedBom() == null && managed.getRequested() != null &&
                                     managed.getRequested().getVersion() != null ?
                            managed.getRequested().getVersion() : managed.getVersion();
                    String[] found = {asWritten ? written : managed.getVersion(), managed.getVersion()};
                    if ("jackson-annotations".equals(managed.getArtifactId())) {
                        annotations = newer(annotations, found);
                    } else {
                        others = newer(others, found);
                    }
                }
            }
        }
        GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (gradle != null) {
            if (hasJacksonPlatform(gradle)) {
                return null;
            }
            for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                for (Dependency d : configuration.getRequested()) {
                    if (isJackson2(d.getGroupId(), d.getArtifactId()) && d.getVersion() != null &&
                        d.getVersion().matches("\\d+(\\.\\d+)+")) {
                        String[] found = {d.getVersion(), d.getVersion()};
                        if ("jackson-annotations".equals(d.getArtifactId())) {
                            annotations = newer(annotations, found);
                        } else {
                            others = newer(others, found);
                        }
                    }
                }
            }
        }
        if (!"jackson-annotations".equals(artifactId)) {
            if (others != null) {
                return others[0];
            }
            if (annotations != null) {
                return annotations[1].split("\\.").length == 2 ? annotations[1] + ".0" : annotations[0];
            }
            return version;
        }
        if (others == null) {
            return version;
        }
        String[] parts = others[1].split("\\.");
        try {
            int minor = parts.length < 2 ? -1 : Integer.parseInt(parts[1]);
            if (!"2".equals(parts[0]) || minor < 0) {
                return version;
            }
            if (minor >= 20) {
                return "2." + minor;
            }
            if (minor < 10) {
                return "2." + minor + ".0";
            }
            return parts.length == 3 ? others[0] : parts[0] + "." + parts[1] + "." + parts[2];
        } catch (NumberFormatException e) {
            return version;
        }
    }

    /**
     * Whether the main compile classpath takes its Jackson 2 versions from the Jackson BOM, as a {@code platform} or
     * {@code enforcedPlatform}, in which case the artifact is added without a version, so that the platform
     * keeps deciding it.
     */
    private static boolean hasJacksonPlatform(GradleProject gradle) {
        GradleDependencyConfiguration classpath = gradle.getConfiguration("compileClasspath");
        if (classpath == null) {
            return false;
        }
        List<GradleDependencyConfiguration> configurations = new ArrayList<>(classpath.allExtendsFrom());
        configurations.add(classpath);
        for (GradleDependencyConfiguration configuration : configurations) {
            for (Dependency d : configuration.getRequested()) {
                if ("com.fasterxml.jackson".equals(d.getGroupId()) && "jackson-bom".equals(d.getArtifactId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String[] newer(String @Nullable [] current, String[] found) {
        return current == null || new Version(found[1]).compareTo(new Version(current[1])) > 0 ? found : current;
    }

    private static boolean isJackson2(@Nullable String groupId, String artifactId) {
        return groupId != null && groupId.startsWith("com.fasterxml.jackson") && !artifactId.endsWith("-bom");
    }
}
