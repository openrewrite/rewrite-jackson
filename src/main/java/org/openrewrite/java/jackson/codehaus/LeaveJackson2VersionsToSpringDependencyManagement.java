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
import org.openrewrite.maven.tree.Dependency;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * The {@code io.spring.dependency-management} plugin lets a version declared on a dependency override the one it
 * manages for that dependency alone. The Jackson 2 artifacts that replace Jackson 1 at the newest 2.x would then sit
 * beside the older {@code jackson-core} and {@code jackson-annotations} that the plugin manages, such as those of a
 * Spring Boot BOM, and fail at runtime with {@code NoClassDefFoundError}. A Gradle {@code platform} is left to the
 * dependency recipes, which already leave out the version it manages.
 */
public class LeaveJackson2VersionsToSpringDependencyManagement extends ScanningRecipe<Set<Path>> {

    private static final String SPRING_DEPENDENCY_MANAGEMENT = "io.spring.dependency-management";

    @Getter
    final String displayName = "Leave the versions of Jackson 2 to the Spring dependency management plugin";

    @Getter
    final String description = "Runs after `CodehausDependencyToFasterXML`. In a Gradle project that applies the " +
                               "`io.spring.dependency-management` plugin and declared Jackson 1 and no Jackson 2, removes the version " +
                               "of each declared Jackson 2 artifact that the plugin manages, so that they stay at the " +
                               "managed version of the other Jackson 2 artifacts, such as Spring Boot's.";

    @Override
    public Set<Path> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<Path> managed) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    GradleProject project = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
                    if (project != null && appliesSpringDependencyManagement(project) && declaresOnlyJackson1(project)) {
                        managed.add(((SourceFile) tree).getSourcePath());
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<Path> managed) {
        TreeVisitor<?, ExecutionContext> removeVersions = new RemoveRedundantDependencyVersions(
                "com.fasterxml.jackson*", "*", RemoveRedundantDependencyVersions.Comparator.ANY).getVisitor();
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile && managed.contains(((SourceFile) tree).getSourcePath())) {
                    return removeVersions.visit(tree, ctx);
                }
                return tree;
            }
        };
    }

    private static boolean appliesSpringDependencyManagement(GradleProject project) {
        for (GradlePluginDescriptor plugin : project.getPlugins()) {
            if (SPRING_DEPENDENCY_MANAGEMENT.equals(plugin.getId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the project declares Jackson 1, and no Jackson 2 whose version it may have chosen on purpose.
     */
    private static boolean declaresOnlyJackson1(GradleProject project) {
        boolean jackson1 = false;
        for (GradleDependencyConfiguration configuration : project.getConfigurations()) {
            for (Dependency dependency : configuration.getRequested()) {
                String groupId = dependency.getGroupId();
                if (groupId == null) {
                    continue;
                }
                if (groupId.startsWith("com.fasterxml.jackson")) {
                    return false;
                }
                jackson1 |= CodehausDependencyToFasterXML.CODEHAUS.equals(groupId);
            }
        }
        return jackson1;
    }
}
