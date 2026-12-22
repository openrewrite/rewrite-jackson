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
import org.openrewrite.maven.tree.MavenResolutionResult;

import java.util.HashSet;
import java.util.Set;

/**
 * A library that declares Jackson 1 optional offers it beside other JSON libraries, behind an adapter it loads only where
 * Jackson 1 is on the classpath. Moved, that adapter would duplicate the Jackson 2 one and drop Jackson 1 for the
 * library's users, so the migration leaves such a module alone.
 */
class WithoutOptionalJackson1 extends ScanningRecipe<Set<JavaProject>> {

    @Getter
    final String displayName = "Find sources of modules that don't declare Jackson Codehaus (legacy) optional";

    @Getter
    final String description = "Finds every source file except those of the Maven modules that declare a Jackson 1 " +
                               "dependency `<optional>`.";

    /**
     * Public, though the class is not, so that the YAML recipes that list it construct it as they do a public recipe.
     */
    public WithoutOptionalJackson1() {
    }

    @Override
    public Set<JavaProject> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<JavaProject> optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                scan(tree, optionalJackson1);
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<JavaProject> optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                return tree instanceof SourceFile && !in(tree, optionalJackson1) ? SearchResult.found(tree) : tree;
            }
        };
    }

    /**
     * Collects the project of a build file that declares Jackson 1 optional.
     */
    static void scan(@Nullable Tree tree, Set<JavaProject> optionalJackson1) {
        if (tree == null) {
            return;
        }
        MavenResolutionResult mrr = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
        if (mrr == null || project == null) {
            return;
        }
        for (Dependency dependency : mrr.getPom().getRequestedDependencies()) {
            if (CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId()) &&
                "true".equals(mrr.getPom().getValue(dependency.getOptional()))) {
                optionalJackson1.add(project);
                return;
            }
        }
    }

    static boolean in(Tree tree, Set<JavaProject> optionalJackson1) {
        return tree.getMarkers().findFirst(JavaProject.class).filter(optionalJackson1::contains).isPresent();
    }
}
