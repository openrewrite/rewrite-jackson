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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.marker.SearchResult;

import java.util.HashSet;
import java.util.Set;

/**
 * A precondition that leaves out copies of Jackson 1's own source, in its {@code org.codehaus.jackson} packages, which
 * moved to Jackson 2's packages would shadow Jackson 2's own classes, and the sources that use them, which compile
 * against them rather than against Jackson 1.
 */
class OutsideJackson1Packages extends ScanningRecipe<Set<String>> {

    @Getter
    final String displayName = "Find sources outside Jackson Codehaus (legacy) packages";

    @Getter
    final String description = "Finds every source file except the Java sources in an `org.codehaus.jackson` package " +
                               "and those that use a type such a source declares.";

    /**
     * Public, though the class is not, so that the YAML recipes that list it construct it as they do a public recipe.
     */
    public OutsideJackson1Packages() {
    }

    @Override
    public Set<String> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<String> copied) {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                JavaSourceFile cu = getCursor().firstEnclosing(JavaSourceFile.class);
                if (cu != null && inJackson1Package(cu) && classDecl.getType() != null) {
                    copied.add(classDecl.getType().getFullyQualifiedName());
                }
                return super.visitClassDeclaration(classDecl, ctx);
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<String> copied) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                if (tree instanceof JavaSourceFile && (inJackson1Package((JavaSourceFile) tree) ||
                    FindJackson1TypesWithoutJackson2Equivalent.usesCopyOfJackson1((JavaSourceFile) tree, copied))) {
                    return tree;
                }
                return SearchResult.found(tree);
            }
        };
    }

    private static boolean inJackson1Package(JavaSourceFile cu) {
        return cu.getPackageDeclaration() != null &&
               (cu.getPackageDeclaration().getPackageName() + ".").startsWith(CodehausDependencyToFasterXML.CODEHAUS + ".");
    }
}
