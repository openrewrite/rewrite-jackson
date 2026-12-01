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

import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.maven.MavenDownloadingException;
import org.openrewrite.maven.MavenDownloadingExceptions;
import org.openrewrite.maven.internal.MavenPomDownloader;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.Plugin;
import org.openrewrite.maven.tree.Pom;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedPom;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.ARTIFACTS;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;

/**
 * The modules the migration changes: those whose POM declares a Jackson 1 artifact, and those whose sources use
 * Jackson 1 types. A module where Jackson 1 only arrives transitively, with no Jackson 1 code, keeps it.
 */
class Jackson1Modules {
    /**
     * The directory of each POM, and whether that POM declares a Jackson 1 artifact in its dependencies.
     */
    final Map<Path, Boolean> declaringJackson1 = new HashMap<>();

    /**
     * The project of each POM's directory.
     */
    final Map<Path, JavaProject> projects = new HashMap<>();

    /**
     * The projects whose sources use Jackson 1 types.
     */
    final Set<JavaProject> usingJackson1 = new HashSet<>();

    /**
     * The directories of the POMs whose runtime classpath still gets a Jackson 1 artifact after the migration,
     * through a dependency other than a Jackson 1 one, such as avro 1.7 or hadoop: the swap doesn't remove it.
     */
    final Set<Path> keepingJackson1 = new HashSet<>();

    /**
     * For the directory of each POM, the groups of the Jackson 2 counterparts of the Jackson 1 artifacts the
     * module depends on directly, other than {@code com.fasterxml.jackson.core}, such as
     * {@code com.fasterxml.jackson.jaxrs} for {@code jackson-jaxrs}.
     */
    final Map<Path, Set<String>> companionGroups = new HashMap<>();

    /**
     * Whether to find out which modules keep Jackson 1, which takes resolving the POMs that declare it again.
     */
    private final boolean packaging;

    Jackson1Modules(boolean packaging) {
        this.packaging = packaging;
    }

    TreeVisitor<?, ExecutionContext> scanner() {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof Xml.Document) {
                    tree.getMarkers().findFirst(MavenResolutionResult.class).ifPresent(maven -> {
                        Path directory = directoryOf(((Xml.Document) tree).getSourcePath());
                        boolean declares = false;
                        for (Dependency d : maven.getPom().getRequestedDependencies()) {
                            if (CODEHAUS.equals(d.getGroupId())) {
                                declares = true;
                                break;
                            }
                        }
                        declaringJackson1.put(directory, declares);
                        Set<String> groups = new TreeSet<>();
                        Set<ResolvedDependency> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                        for (ResolvedDependency d : maven.getDependencies().getOrDefault(Scope.Runtime, emptyList())) {
                            if (d.getDepth() != 0) {
                                continue;
                            }
                            if (CODEHAUS.equals(d.getGroupId())) {
                                for (String[] artifact : ARTIFACTS) {
                                    if (artifact[0].equals(d.getArtifactId()) && !artifact[1].equals("com.fasterxml.jackson.core")) {
                                        groups.add(artifact[1]);
                                    }
                                }
                            } else if (bringsJackson1(d, swappedInBuild(maven), visited)) {
                                keepingJackson1.add(directory);
                            }
                        }
                        companionGroups.put(directory, groups);
                        if (packaging && declares && !keepingJackson1.contains(directory) && packages(maven) &&
                            keepsJackson1WithoutItsDeclarations(maven, ctx)) {
                            keepingJackson1.add(directory);
                        }
                        tree.getMarkers().findFirst(JavaProject.class).ifPresent(p -> projects.put(directory, p));
                    });
                } else if (tree instanceof JavaSourceFile) {
                    tree.getMarkers().findFirst(JavaProject.class).ifPresent(project -> {
                        if (!usingJackson1.contains(project) &&
                            new UsesType<>(CODEHAUS + "..*", true).visit(tree, ctx) != tree) {
                            usingJackson1.add(project);
                        }
                    });
                }
                return tree;
            }
        };
    }

    boolean usedJackson1(Xml.Document pom) {
        return usedJackson1In(directoryOf(pom.getSourcePath()));
    }

    /**
     * Whether the module's runtime classpath still gets a Jackson 1 artifact once its own Jackson 1 declarations
     * are gone. Maven leaves a dependency off the tree of every other dependency that brings it once the module
     * declares it, so the tree of a module that declares Jackson 1 can't tell, and is resolved again without
     * those declarations.
     */
    private static boolean keepsJackson1WithoutItsDeclarations(MavenResolutionResult maven, ExecutionContext ctx) {
        ResolvedPom resolved = maven.getPom();
        Pom requested = resolved.getRequested();
        List<Dependency> kept = new ArrayList<>();
        for (Dependency d : requested.getDependencies()) {
            if (!CODEHAUS.equals(d.getGroupId())) {
                kept.add(d);
            }
        }
        if (kept.size() == requested.getDependencies().size()) {
            return false;
        }
        try {
            MavenPomDownloader downloader = new MavenPomDownloader(maven.getProjectPoms(), ctx,
                    maven.getMavenSettings(), maven.getActiveProfiles());
            ResolvedPom without = resolved.withRequested(requested.withDependencies(kept)).resolve(ctx, downloader);
            Set<ResolvedDependency> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            for (ResolvedDependency d : without.resolveDependencies(Scope.Runtime, downloader, ctx)) {
                if (d.getDepth() == 0 && !CODEHAUS.equals(d.getGroupId()) &&
                    bringsJackson1(d, swappedInBuild(maven), visited)) {
                    return true;
                }
            }
        } catch (MavenDownloadingException | MavenDownloadingExceptions e) {
            // what can't be resolved again is taken to leave Jackson 1 to the swap, as before
        }
        return false;
    }

    private static boolean packages(MavenResolutionResult maven) {
        for (Plugin plugin : maven.getPom().getPlugins()) {
            if ("maven-shade-plugin".equals(plugin.getArtifactId()) || "maven-assembly-plugin".equals(plugin.getArtifactId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The Jackson 1 artifacts each module of the build declares, by the module's {@code groupId:artifactId}.
     * The migration swaps them too, so they don't reach a module that depends on one of those modules.
     */
    private static Map<String, Set<String>> swappedInBuild(MavenResolutionResult maven) {
        Map<String, Set<String>> swapped = new HashMap<>();
        for (Pom pom : maven.getProjectPoms().values()) {
            Set<String> declared = new HashSet<>();
            for (Dependency d : pom.getDependencies()) {
                if (CODEHAUS.equals(d.getGroupId())) {
                    declared.add(d.getArtifactId());
                }
            }
            swapped.put(pom.getGroupId() + ":" + pom.getArtifactId(), declared);
        }
        return swapped;
    }

    /**
     * Whether a Jackson 1 artifact reaches the classpath through the dependency, other than one a module of the
     * build declares, which the migration swaps.
     */
    private static boolean bringsJackson1(ResolvedDependency dependency, Map<String, Set<String>> swappedInBuild,
                                          Set<ResolvedDependency> visited) {
        Set<String> swapped = swappedInBuild.getOrDefault(dependency.getGroupId() + ":" + dependency.getArtifactId(), emptySet());
        for (ResolvedDependency d : dependency.getDependencies()) {
            if (CODEHAUS.equals(d.getGroupId())) {
                if (!swapped.contains(d.getArtifactId())) {
                    return true;
                }
            } else if (visited.add(d) && bringsJackson1(d, swappedInBuild, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The directory of the module that holds the file, the one whose POM is in the nearest directory above it,
     * or null where no POM is above it.
     */
    @Nullable Path moduleOf(Path file) {
        for (Path directory = directoryOf(file); ; directory = directoryOf(directory)) {
            if (declaringJackson1.containsKey(directory)) {
                return directory;
            }
            if (directory.toString().isEmpty()) {
                return null;
            }
        }
    }

    boolean usedJackson1In(Path directory) {

        if (declaringJackson1.getOrDefault(directory, false)) {
            return true;
        }
        JavaProject project = projects.get(directory);
        return project != null && usingJackson1.contains(project);
    }

    private static Path directoryOf(Path path) {
        Path parent = path.getParent();
        return parent == null ? Paths.get("") : parent;
    }
}
