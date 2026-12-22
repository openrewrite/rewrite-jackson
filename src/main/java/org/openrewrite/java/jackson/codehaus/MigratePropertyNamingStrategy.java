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
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.ReplaceConstantWithAnotherConstant;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.JavaSourceFile;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.openrewrite.java.jackson.codehaus.AlignJackson2AcrossMigratedModules.olderMinor;

/**
 * Jackson 2.7 renamed Jackson 1's snake case strategy on {@code PropertyNamingStrategy}, and 2.12 moved the naming
 * strategies to {@code PropertyNamingStrategies}, after which later releases removed the old names. So the names the
 * migrated code can use depend on the Jackson 2 the module ends up with, which {@link MigratedJackson2Versions} works
 * out from the build as it was before. Runs after the types have moved, on the files that used Jackson 1's
 * {@code PropertyNamingStrategy}, so that on its own it leaves Jackson 1 code alone.
 */
class MigratePropertyNamingStrategy extends ScanningRecipe<MigratePropertyNamingStrategy.Accumulator> {

    private static final String JACKSON1_STRATEGY = "org.codehaus.jackson.map.PropertyNamingStrategy";
    private static final String STRATEGY = "com.fasterxml.jackson.databind.PropertyNamingStrategy";
    private static final String STRATEGIES = "com.fasterxml.jackson.databind.PropertyNamingStrategies";

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) `PropertyNamingStrategy` to the Jackson 2 the module gets";

    @Getter
    final String description = "Moves Jackson 1's `CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES`, " +
                               "`LowerCaseWithUnderscoresStrategy` and `PropertyNamingStrategyBase` to " +
                               "`PropertyNamingStrategies.SNAKE_CASE`, `SnakeCaseStrategy` and `NamingBase` where the " +
                               "module gets Jackson 2.12 or newer, and to `PropertyNamingStrategy.SNAKE_CASE` and " +
                               "`SnakeCaseStrategy` where it gets 2.7 to 2.11. Below 2.7 they keep their names.";

    /**
     * Public, though the class is not, so that the YAML recipe that lists it constructs it as it does a public recipe.
     */
    public MigratePropertyNamingStrategy() {
    }

    static class Accumulator {
        final Set<Path> jackson1Strategies = new HashSet<>();
        final MigratedJackson2Versions jackson2 = new MigratedJackson2Versions();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> usesStrategy = new UsesType<>(JACKSON1_STRATEGY, true);
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                acc.jackson2.scan((SourceFile) tree);
                if (tree instanceof JavaSourceFile && usesStrategy.visit(tree, ctx) != tree) {
                    acc.jackson1Strategies.add(((SourceFile) tree).getSourcePath());
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> toStrategy = new ReplaceConstantWithAnotherConstant(
                STRATEGY + ".CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES", STRATEGY + ".SNAKE_CASE").getVisitor();
        TreeVisitor<?, ExecutionContext> toSnakeCaseStrategy = new ChangeType(
                STRATEGY + "$LowerCaseWithUnderscoresStrategy", STRATEGY + "$SnakeCaseStrategy", null).getVisitor();
        List<TreeVisitor<?, ExecutionContext>> toStrategies = Arrays.asList(
                new ReplaceConstantWithAnotherConstant(STRATEGY + ".CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES",
                        STRATEGIES + ".SNAKE_CASE").getVisitor(),
                new ChangeType(STRATEGY + "$LowerCaseWithUnderscoresStrategy",
                        STRATEGIES + "$SnakeCaseStrategy", null).getVisitor(),
                new ChangeType(STRATEGY + "$PropertyNamingStrategyBase",
                        STRATEGIES + "$NamingBase", null).getVisitor());
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof JavaSourceFile) || !acc.jackson1Strategies.contains(((SourceFile) tree).getSourcePath())) {
                    return tree;
                }
                String databind = acc.jackson2.databindOf(((SourceFile) tree).getSourcePath());
                if (databind == null || MigratedJackson2Versions.NEWEST.equals(databind) || !olderMinor(databind, "2.12")) {
                    Tree t = tree;
                    for (TreeVisitor<?, ExecutionContext> visitor : toStrategies) {
                        t = visitor.visit(t, ctx);
                    }
                    return t;
                }
                if (!olderMinor(databind, "2.7")) {
                    return toSnakeCaseStrategy.visit(toStrategy.visit(tree, ctx), ctx);
                }
                return tree;
            }
        };
    }
}
