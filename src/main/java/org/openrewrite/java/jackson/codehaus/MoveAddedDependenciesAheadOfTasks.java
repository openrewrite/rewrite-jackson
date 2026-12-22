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
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.java.tree.Comment;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.Statement;

import java.nio.file.Path;
import java.util.*;

/**
 * Gradle's {@code AddDependency} appends a {@code dependencies} block to a build file that has none, after everything
 * else. A task configured above it, such as {@code test { jvmArgs "...${classpath.find { ... }}" }}, can resolve the
 * configuration as the build is configured, after which Gradle refuses to add to it.
 */
class MoveAddedDependenciesAheadOfTasks extends ScanningRecipe<Set<Path>> {

    private static final Set<String> AHEAD = new HashSet<>(Arrays.asList(
            "buildscript", "plugins", "apply", "repositories", "configurations"));

    @Getter
    final String displayName = "Move the `dependencies` block the migration added ahead of task configuration";

    @Getter
    final String description = "In a Gradle build file that had no `dependencies` block, moves the one that " +
                               "`AddDependency` appended at its end ahead of the blocks that configure tasks.";

    @Override
    public Set<Path> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<Path> withoutDependencies) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof G.CompilationUnit && isBuildFile((G.CompilationUnit) tree) &&
                    dependenciesIndex(((G.CompilationUnit) tree).getStatements()) < 0) {
                    withoutDependencies.add(((G.CompilationUnit) tree).getSourcePath());
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<Path> withoutDependencies) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof G.CompilationUnit) || !withoutDependencies.contains(((G.CompilationUnit) tree).getSourcePath())) {
                    return tree;
                }
                G.CompilationUnit cu = (G.CompilationUnit) tree;
                List<Statement> statements = cu.getStatements();
                int added = dependenciesIndex(statements);
                if (added < 0 || added != statements.size() - 1) {
                    return tree;
                }
                int target = 0;
                while (target < added && AHEAD.contains(name(statements.get(target)))) {
                    target++;
                }
                if (target == added) {
                    return tree;
                }
                List<Statement> moved = new ArrayList<>(statements);
                Statement dependencies = moved.remove(added);
                Statement next = moved.get(target);
                if (target == 0 && !isHeader(next.getPrefix())) {
                    // The comments ahead of the first statement, such as one describing a task, stay with it
                    dependencies = dependencies.withPrefix(Space.EMPTY);
                    next = next.withPrefix(next.getPrefix().withWhitespace("\n\n" + next.getPrefix().getWhitespace()));
                } else if (target == 0) {
                    dependencies = dependencies.withPrefix(next.getPrefix());
                    next = next.withPrefix(Space.format("\n\n"));
                } else {
                    dependencies = dependencies.withPrefix(Space.format("\n\n"));
                }
                moved.set(target, next);
                moved.add(target, dependencies);
                return cu.withStatements(moved);
            }
        };
    }

    /**
     * Comments that a blank line parts from the first statement, such as a license, head the file rather than it.
     */
    private static boolean isHeader(Space prefix) {
        List<Comment> comments = prefix.getComments();
        return !comments.isEmpty() && comments.get(comments.size() - 1).getSuffix().contains("\n\n");
    }

    private static boolean isBuildFile(G.CompilationUnit cu) {
        return cu.getSourcePath().toString().endsWith(".gradle");
    }

    private static int dependenciesIndex(List<Statement> statements) {
        for (int i = 0; i < statements.size(); i++) {
            if ("dependencies".equals(name(statements.get(i)))) {
                return i;
            }
        }
        return -1;
    }

    private static @Nullable String name(Statement statement) {
        if (statement instanceof J.MethodInvocation) {
            return ((J.MethodInvocation) statement).getSimpleName();
        }
        return null;
    }
}
