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
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.xml.tree.Xml;

/**
 * Marks what {@link WithoutOptionalJackson1} keeps the migration out of, which the migration runs beside rather than
 * under that precondition.
 */
class FindOptionalJackson1 extends ScanningRecipe<WithoutOptionalJackson1.Accumulator> {

    private static final String LEFT_ON_JACKSON_1 = "Jackson 1 is optional in this module or one it depends on, most " +
                                                    "likely one of several JSON libraries, so the migration leaves ";

    @Getter
    final String displayName = "Find optional Jackson Codehaus (legacy)";

    @Getter
    final String description = "Marks each Jackson 1 dependency a Maven module declares `<optional>`, which the " +
                               "migration to Jackson 2 leaves in place with the module's Jackson 1 code. In that module, " +
                               "and in the modules that declare Jackson 1 and depend on it, marks the Jackson 1 imports " +
                               "and the strings that name a Jackson 1 class, which the migration leaves as they are.";

    /**
     * Public, though the class is not, so that the YAML recipe that lists it constructs it as it does a public recipe.
     */
    public FindOptionalJackson1() {
    }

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
        TreeVisitor<?, ExecutionContext> pom = optionalDependencies();
        TreeVisitor<?, ExecutionContext> java = jackson1Code();
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || !WithoutOptionalJackson1.in(tree, optionalJackson1)) {
                    return tree;
                }
                if (tree instanceof Xml.Document) {
                    return pom.isAcceptable((SourceFile) tree, ctx) ? pom.visit(tree, ctx) : tree;
                }
                return tree instanceof J.CompilationUnit ? java.visit(tree, ctx) : tree;
            }
        };
    }

    private static TreeVisitor<?, ExecutionContext> optionalDependencies() {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (isDependencyTag() &&
                    CodehausDependencyToFasterXML.CODEHAUS.equals(getResolutionResult().getPom().getValue(t.getChildValue("groupId").orElse(null))) &&
                    "true".equals(getResolutionResult().getPom().getValue(t.getChildValue("optional").orElse(null)))) {
                    return SearchResult.found(t, "This library offers Jackson 1 as an optional choice, most likely " +
                                                 "beside other JSON libraries, so the migration leaves this module and " +
                                                 "its Jackson 1 adapter on Jackson 1: drop Jackson 1 support, or keep it");
                }
                return t;
            }
        };
    }

    private static TreeVisitor<?, ExecutionContext> jackson1Code() {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                J.CompilationUnit c = super.visitCompilationUnit(cu, ctx);
                return c.withImports(ListUtils.map(c.getImports(), i -> i.getPackageName().startsWith("org.codehaus.jackson") ?
                        SearchResult.found(i, LEFT_ON_JACKSON_1 + "this file on Jackson 1: drop it, or keep it") : i));
            }

            @Override
            public J.Literal visitLiteral(J.Literal literal, ExecutionContext ctx) {
                return MigrateJackson1ClassNamesInStrings.namesJackson1(literal, getCursor()) ?
                        SearchResult.found(literal, LEFT_ON_JACKSON_1 + "the Jackson 1 adapter this loads in place: " +
                                                    "drop it, or keep it") :
                        literal;
            }
        };
    }
}
