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
import org.openrewrite.java.marker.JavaProject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static java.util.Arrays.asList;

/**
 * Runs a dependency recipe only in the modules that match every condition, such as a {@code ModuleHasDependency}, as a
 * declarative recipe's preconditions would, so that {@link CodehausDependencyToFasterXML} can hold each step of the
 * dependency migration in order.
 */
@Value
@EqualsAndHashCode(callSuper = false)
class InModulesWith extends ScanningRecipe<InModulesWith.Accumulator> {

    @SuppressWarnings("rawtypes")
    ScanningRecipe delegate;

    List<ScanningRecipe<Set<JavaProject>>> conditions;

    @SafeVarargs
    InModulesWith(ScanningRecipe<?> delegate, ScanningRecipe<Set<JavaProject>>... conditions) {
        this.delegate = delegate;
        this.conditions = asList(conditions);
    }

    /**
     * The same recipe, also kept out of the modules that declare Jackson 1 optional.
     */
    @SuppressWarnings("unchecked")
    InModulesWith withoutOptionalJackson1() {
        List<ScanningRecipe<Set<JavaProject>>> all = new ArrayList<>(conditions);
        all.add(new WithoutOptionalJackson1());
        return new InModulesWith(delegate, all.toArray(new ScanningRecipe[0]));
    }

    @Override
    public String getDisplayName() {
        return delegate.getDisplayName();
    }

    @Override
    public String getDescription() {
        return delegate.getDescription();
    }

    @Override
    public String getInstanceNameSuffix() {
        return delegate.getInstanceNameSuffix();
    }

    static class Accumulator {
        @Nullable Object delegate;
        final List<Object> conditions = new ArrayList<>();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        Accumulator acc = new Accumulator();
        acc.delegate = delegate.getInitialValue(ctx);
        for (ScanningRecipe<Set<JavaProject>> condition : conditions) {
            acc.conditions.add(condition.getInitialValue(ctx));
        }
        return acc;
    }

    @Override
    @SuppressWarnings("unchecked")
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> delegateScanner = delegate.getScanner(acc.delegate);
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                for (int i = 0; i < conditions.size(); i++) {
                    conditions.get(i).getScanner((Set<JavaProject>) acc.conditions.get(i)).visit(tree, ctx);
                }
                if (tree instanceof SourceFile && delegateScanner.isAcceptable((SourceFile) tree, ctx)) {
                    delegateScanner.visit(tree, ctx);
                }
                return tree;
            }
        };
    }

    @Override
    @SuppressWarnings("unchecked")
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> delegateVisitor = delegate.getVisitor(acc.delegate);
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || !delegateVisitor.isAcceptable((SourceFile) tree, ctx)) {
                    return tree;
                }
                for (int i = 0; i < conditions.size(); i++) {
                    TreeVisitor<?, ExecutionContext> condition = conditions.get(i).getVisitor((Set<JavaProject>) acc.conditions.get(i));
                    if (condition.visit(tree, ctx) == tree) {
                        return tree;
                    }
                }
                return delegateVisitor.visit(tree, ctx);
            }
        };
    }
}
