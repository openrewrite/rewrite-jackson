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
import org.openrewrite.Recipe;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.marker.SearchResult;

/**
 * A precondition that leaves out copies of Jackson 1's own source, in its {@code org.codehaus.jackson} packages, which
 * moved to Jackson 2's packages would shadow Jackson 2's own classes.
 */
class OutsideJackson1Packages extends Recipe {

    @Getter
    final String displayName = "Find sources outside Jackson Codehaus (legacy) packages";

    @Getter
    final String description = "Finds the source files other than Java sources in an `org.codehaus.jackson` package.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                JavaSourceFile cu = tree instanceof JavaSourceFile ? (JavaSourceFile) tree : null;
                if (cu != null && cu.getPackageDeclaration() != null &&
                    (cu.getPackageDeclaration().getPackageName() + ".").startsWith(CodehausDependencyToFasterXML.CODEHAUS + ".")) {
                    return tree;
                }
                return SearchResult.found(tree);
            }
        };
    }
}
