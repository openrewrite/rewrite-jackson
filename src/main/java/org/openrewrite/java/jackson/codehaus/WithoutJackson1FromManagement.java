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
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedPom;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A Maven module that declares a Jackson 1 artifact without a version, taking it from a parent's management, still
 * resolves against that management as it was before the run once the artifact is swapped, since the swap waits for
 * the parent's swapped management to resolve its counterpart. A step that reads the module's dependencies, such as an
 * add of a Jackson 2 artifact, doesn't see the counterpart there, and is kept out of such a module.
 */
@Value
@EqualsAndHashCode(callSuper = false)
class WithoutJackson1FromManagement extends ScanningRecipe<Set<Path>> {

    /**
     * The Jackson 1 artifacts that count.
     */
    List<String> artifactIds;

    @Override
    public String getDisplayName() {
        return "Find modules that don't take Jackson Codehaus (legacy) from a parent's management";
    }

    @Override
    public String getDescription() {
        return "Finds the sources of every module but the Maven modules that declare one of the Jackson 1 artifacts " +
                "outside their tests without a version.";
    }

    @Override
    public Set<Path> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<Path> fromManagement) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                MavenResolutionResult mrr = tree == null ? null : tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
                if (mrr == null) {
                    return tree;
                }
                ResolvedPom pom = mrr.getPom();
                for (Dependency dependency : pom.getRequestedDependencies()) {
                    if (dependency.getVersion() == null &&
                            CodehausDependencyToFasterXML.CODEHAUS.equals(pom.getValue(dependency.getGroupId())) &&
                            artifactIds.contains(pom.getValue(dependency.getArtifactId())) &&
                            !"test".equals(pom.getValue(dependency.getScope()))) {
                        fromManagement.add(((SourceFile) tree).getSourcePath());
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<Path> fromManagement) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                return tree instanceof SourceFile && !fromManagement.contains(((SourceFile) tree).getSourcePath()) ?
                        SearchResult.found(tree) : tree;
            }
        };
    }
}
