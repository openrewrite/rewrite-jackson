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
import org.openrewrite.gradle.RemoveRedundantDependencyVersions;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradlePluginDescriptor;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.gradle.trait.GradleDependency;
import org.openrewrite.maven.tree.Dependency;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The {@code io.spring.dependency-management} plugin lets a version declared on a dependency override the one it
 * manages for that dependency alone. The Jackson 2 artifacts that replace Jackson 1 at the newest 2.x would then sit
 * beside the older {@code jackson-core} and {@code jackson-annotations} that the plugin manages, such as those of a
 * Spring Boot BOM, and fail at runtime with {@code NoClassDefFoundError}. A Gradle {@code platform} is left to the
 * dependency recipes, which already leave out the version it manages.
 */
class LeaveJackson2VersionsToSpringDependencyManagement extends ScanningRecipe<LeaveJackson2VersionsToSpringDependencyManagement.Accumulator> {

    private static final String[] SPRING_DEPENDENCY_MANAGEMENT = {"io.spring.dependency-management",
            "io.spring.gradle.dependencymanagement.DependencyManagementPlugin"};
    private static final String[] SPRING_BOOT = {"org.springframework.boot",
            "org.springframework.boot.gradle.plugin.SpringBootPlugin"};

    @Getter
    final String displayName = "Leave the versions of Jackson 2 to the Spring dependency management plugin";

    @Getter
    final String description = "In a Gradle project that applies the " +
                               "`io.spring.dependency-management` plugin and declared Jackson 1, removes the version " +
                               "the migration to Jackson 2 gave each Jackson 2 artifact that the plugin manages, so that it stays at " +
                               "the managed version of the other Jackson 2 artifacts, such as Spring Boot's. The Jackson " +
                               "2 artifacts the project declared itself keep their versions.";

    static class Accumulator {
        /**
         * The build files of the projects to change, and the Jackson 2 artifacts each declared before the migration.
         */
        final Map<Path, Set<String>> managed = new HashMap<>();
        final Set<Path> springBoot = new HashSet<>();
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
                if (tree instanceof SourceFile) {
                    GradleProject project = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
                    if (project != null && appliesSpringDependencyManagement(project)) {
                        Set<String> jackson2 = new HashSet<>();
                        if (declaresJackson1(project, jackson2)) {
                            if (applies(project, SPRING_BOOT)) {
                                acc.springBoot.add(((SourceFile) tree).getSourcePath());
                            }
                            acc.managed.put(((SourceFile) tree).getSourcePath(), jackson2);
                        }
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                Set<String> declared = acc.managed.get(((SourceFile) tree).getSourcePath());
                if (declared == null) {
                    return tree;
                }
                Tree t = tree;
                for (String[] artifact : migratedArtifacts()) {
                    if (!declared.contains(artifact[0] + ":" + artifact[1])) {
                        t = new RemoveRedundantDependencyVersions(artifact[0], artifact[1],
                                RemoveRedundantDependencyVersions.Comparator.ANY).getVisitor().visit(t, ctx);
                        // That finds Spring Boot's version only where the plugins block applies it, not a buildscript
                        // classpath, yet Spring Boot's BOM manages every Jackson 2 artifact the migration brings
                        if (acc.springBoot.contains(((SourceFile) tree).getSourcePath())) {
                            t = new GradleDependency.Matcher().groupId(artifact[0]).artifactId(artifact[1])
                                    .asVisitor((dependency, c) -> dependency.removeVersion().getTree())
                                    .visit(t, ctx);
                        }
                    }
                }
                return t;
            }
        };
    }

    /**
     * The group and artifact of each Jackson 2 artifact that {@code CodehausDependencyToFasterXML} swaps in or adds.
     */
    private static Set<String[]> migratedArtifacts() {
        Set<String> seen = new HashSet<>();
        Set<String[]> artifacts = new LinkedHashSet<>();
        for (String[] artifact : CodehausDependencyToFasterXML.ARTIFACTS) {
            if (seen.add(artifact[1] + ":" + artifact[2])) {
                artifacts.add(new String[]{artifact[1], artifact[2]});
            }
        }
        for (String[] usage : CodehausDependencyToFasterXML.USAGES) {
            if (seen.add(usage[0] + ":" + usage[1])) {
                artifacts.add(new String[]{usage[0], usage[1]});
            }
        }
        return artifacts;
    }

    static boolean appliesSpringDependencyManagement(GradleProject project) {
        return applies(project, SPRING_DEPENDENCY_MANAGEMENT);
    }

    /**
     * Older Gradle, such as 5.6, records a plugin applied from a buildscript classpath by its class alone, with no id.
     */
    private static boolean applies(GradleProject project, String[] idAndClass) {
        for (GradlePluginDescriptor plugin : project.getPlugins()) {
            if (idAndClass[0].equals(plugin.getId()) || idAndClass[1].equals(plugin.getFullyQualifiedClassName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the project declares Jackson 1, collecting the Jackson 2 artifacts it declares, whose versions it may
     * have chosen on purpose.
     */
    private static boolean declaresJackson1(GradleProject project, Set<String> jackson2) {
        boolean jackson1 = false;
        for (GradleDependencyConfiguration configuration : project.getConfigurations()) {
            for (Dependency dependency : configuration.getRequested()) {
                String groupId = dependency.getGroupId();
                if (groupId == null) {
                    continue;
                }
                if (groupId.startsWith("com.fasterxml.jackson")) {
                    jackson2.add(groupId + ":" + dependency.getArtifactId());
                }
                jackson1 |= CodehausDependencyToFasterXML.CODEHAUS.equals(groupId);
            }
        }
        return jackson1;
    }
}
