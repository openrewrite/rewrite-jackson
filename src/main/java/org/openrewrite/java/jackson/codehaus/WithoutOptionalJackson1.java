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
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.ManagedDependency;
import org.openrewrite.maven.tree.MavenResolutionResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A library that declares Jackson 1 optional offers it beside other JSON libraries, behind an adapter it loads only where
 * Jackson 1 is on the classpath. Moved, that adapter would duplicate the Jackson 2 one and drop Jackson 1 for the
 * library's users, so the migration leaves such a module alone.
 */
class WithoutOptionalJackson1 extends ScanningRecipe<WithoutOptionalJackson1.Accumulator> {

    @Getter
    final String displayName = "Find sources of modules that don't declare Jackson Codehaus (legacy) optional";

    @Getter
    final String description = "Finds every source file except those of the Maven modules that declare a Jackson 1 " +
                               "dependency `<optional>`, of the parents that manage its version, and of the modules that declare " +
                               "Jackson 1 and depend on such a module.";

    /**
     * Public, though the class is not, so that the YAML recipes that list it construct it as they do a public recipe.
     */
    public WithoutOptionalJackson1() {
    }

    /**
     * The projects that declare Jackson 1 optional, and the parents in the build that manage its version for them.
     */
    static class Accumulator {
        final Set<JavaProject> projects = new HashSet<>();
        final Set<GroupArtifact> parents = new HashSet<>();
        final Set<GroupArtifact> modules = new HashSet<>();

        /**
         * The other projects that declare Jackson 1, with the modules they depend on, as one that depends on a module
         * that declares it optional, such as for its tests, brings that module's adapter its Jackson 1.
         */
        final Map<JavaProject, Set<GroupArtifact>> declaringJackson1 = new HashMap<>();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                scan(tree, optionalJackson1);
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                return tree instanceof SourceFile && !in(tree, optionalJackson1) ? SearchResult.found(tree) : tree;
            }
        };
    }

    /**
     * Collects the project of a build file that declares Jackson 1 optional, and its parents that manage Jackson 1.
     */
    static void scan(@Nullable Tree tree, Accumulator optionalJackson1) {
        if (tree == null) {
            return;
        }
        MavenResolutionResult mrr = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
        if (mrr == null || project == null) {
            return;
        }
        boolean declaresJackson1 = false;
        for (Dependency dependency : mrr.getPom().getRequestedDependencies()) {
            declaresJackson1 |= CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId());
            if (CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId()) &&
                "true".equals(mrr.getPom().getValue(dependency.getOptional()))) {
                optionalJackson1.projects.add(project);
                optionalJackson1.modules.add(mrr.getPom().getGav().asGroupArtifact());
                for (MavenResolutionResult parent = mrr.getParent(); parent != null; parent = parent.getParent()) {
                    for (ManagedDependency managed : parent.getPom().getRequested().getDependencyManagement()) {
                        if (CodehausDependencyToFasterXML.CODEHAUS.equals(managed.getGroupId())) {
                            optionalJackson1.parents.add(parent.getPom().getGav().asGroupArtifact());
                        }
                    }
                }
                return;
            }
        }
        if (declaresJackson1) {
            Set<GroupArtifact> dependencies = new HashSet<>();
            for (Dependency dependency : mrr.getPom().getRequestedDependencies()) {
                dependencies.add(new GroupArtifact(mrr.getPom().getValue(dependency.getGroupId()),
                        mrr.getPom().getValue(dependency.getArtifactId())));
            }
            optionalJackson1.declaringJackson1.put(project, dependencies);
        }
    }

    static boolean in(Tree tree, Accumulator optionalJackson1) {
        JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
        if (project != null && optionalJackson1.projects.contains(project)) {
            return true;
        }
        Set<GroupArtifact> dependencies = project == null ? null : optionalJackson1.declaringJackson1.get(project);
        if (dependencies != null) {
            for (GroupArtifact dependency : dependencies) {
                if (optionalJackson1.modules.contains(dependency)) {
                    return true;
                }
            }
        }
        return tree.getMarkers().findFirst(MavenResolutionResult.class)
                .filter(mrr -> optionalJackson1.parents.contains(mrr.getPom().getGav().asGroupArtifact()))
                .isPresent();
    }
}
