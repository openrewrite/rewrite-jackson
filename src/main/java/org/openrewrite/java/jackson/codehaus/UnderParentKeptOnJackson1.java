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
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.MavenResolutionResult;

/**
 * A module whose parent stays on Jackson 1, as it manages the Jackson 1 of a module that declares it optional, can't
 * take the version of the Jackson 2 artifact that replaces its own Jackson 1 from that parent, so the swap gives it one.
 */
class UnderParentKeptOnJackson1 extends ScanningRecipe<WithoutOptionalJackson1.Accumulator> {

    @Getter
    final String displayName = "Find modules whose parent stays on Jackson Codehaus (legacy)";

    @Getter
    final String description = "Finds the sources of the Maven modules whose parent manages Jackson 1 for a module " +
                               "that declares it `<optional>`, and so stays on Jackson 1.";

    @Override
    public WithoutOptionalJackson1.Accumulator getInitialValue(ExecutionContext ctx) {
        return new WithoutOptionalJackson1.Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(WithoutOptionalJackson1.Accumulator optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                WithoutOptionalJackson1.scan(tree, optionalJackson1);
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(WithoutOptionalJackson1.Accumulator optionalJackson1) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || WithoutOptionalJackson1.in(tree, optionalJackson1)) {
                    return tree;
                }
                MavenResolutionResult mrr = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
                for (MavenResolutionResult parent = mrr == null ? null : mrr.getParent(); parent != null; parent = parent.getParent()) {
                    if (optionalJackson1.parents.contains(parent.getPom().getGav().asGroupArtifact())) {
                        return SearchResult.found(tree);
                    }
                }
                return tree;
            }
        };
    }
}
