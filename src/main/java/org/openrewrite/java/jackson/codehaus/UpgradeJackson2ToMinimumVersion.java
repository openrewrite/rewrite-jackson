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
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.java.dependencies.UpgradeDependencyVersion;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedManagedDependency;
import org.openrewrite.maven.tree.Version;

import java.util.*;

import static java.util.Objects.requireNonNull;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.MINIMUM_JACKSON_2;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.MINIMUM_JACKSON_2_RELEASE;

/**
 * Upgrades the Jackson 2 artifacts a build already declares below
 * {@link CodehausDependencyToFasterXML#MINIMUM_JACKSON_2} to {@link CodehausDependencyToFasterXML#MINIMUM_JACKSON_2_RELEASE},
 * in a repository that declares Jackson 1 or whose sources use it. The migrated code calls Jackson 2 API that older
 * versions lack, such as {@code readerFor}, and the artifacts the migration adds or swaps to take the version of the
 * ones the build declares, no lower than {@link CodehausDependencyToFasterXML#MINIMUM_JACKSON_2_RELEASE}.
 */
@Getter
@EqualsAndHashCode(callSuper = false, exclude = "delegate")
class UpgradeJackson2ToMinimumVersion extends ScanningRecipe<UpgradeJackson2ToMinimumVersion.Accumulator> {
    private final transient UpgradeDependencyVersion delegate =
            new UpgradeDependencyVersion("com.fasterxml.jackson*", "*", MINIMUM_JACKSON_2_RELEASE, null, null, null);

    private final String displayName = "Upgrade Jackson 2 below 2.6 to 2.6";

    private final String description = "Upgrades the Jackson 2 artifacts a build declares below 2.6 to 2.6.7, where " +
                                       "the build declares Jackson 1 or the sources use it, since the migrated code " +
                                       "calls Jackson 2 API such as `ObjectMapper.readerFor` that older versions lack.";

    static class Accumulator {
        boolean usesJackson1;
        UpgradeDependencyVersion.@Nullable Accumulator upgrade;
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        Accumulator acc = new Accumulator();
        acc.upgrade = delegate.getInitialValue(ctx);
        return acc;
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> upgrade = delegate.getScanner(requireNonNull(acc.upgrade));
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!acc.usesJackson1 && tree != null && (declaresJackson1(tree) || tree instanceof JavaSourceFile &&
                    new UsesType<>(CODEHAUS + "..*", true).visit(tree, ctx) != tree)) {
                    acc.usesJackson1 = true;
                }
                return upgrade.visit(tree, ctx);
            }
        };
    }

    private static boolean isBuildFile(Tree tree) {
        return tree.getMarkers().findFirst(MavenResolutionResult.class).isPresent() ||
               tree.getMarkers().findFirst(GradleProject.class).isPresent();
    }

    private static boolean hasJackson2BelowMinimum(Tree tree) {
        MavenResolutionResult maven = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        if (maven != null) {
            for (List<ResolvedDependency> dependencies : maven.getDependencies().values()) {
                for (ResolvedDependency d : dependencies) {
                    if (d.isDirect() && isBelowMinimum(d.getGroupId(), d.getVersion())) {
                        return true;
                    }
                }
            }
            for (ResolvedManagedDependency managed : maven.getPom().getDependencyManagement()) {
                if (isBelowMinimum(managed.getGroupId(), managed.getVersion())) {
                    return true;
                }
            }
        }
        GradleProject gradle = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (gradle != null) {
            for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                for (ResolvedDependency d : configuration.getDirectResolved()) {
                    if (isBelowMinimum(d.getGroupId(), d.getVersion())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isBelowMinimum(@Nullable String groupId, @Nullable String version) {
        return groupId != null && groupId.startsWith("com.fasterxml.jackson") && version != null &&
               version.matches("\\d+(\\.\\d+)+.*") && new Version(version).compareTo(new Version(MINIMUM_JACKSON_2)) < 0;
    }

    private static boolean declaresJackson1(Tree tree) {
        MavenResolutionResult maven = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
        if (maven != null) {
            for (Dependency d : maven.getPom().getRequestedDependencies()) {
                if (CODEHAUS.equals(d.getGroupId())) {
                    return true;
                }
            }
        }
        GradleProject gradle = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
        if (gradle != null) {
            for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                for (Dependency d : configuration.getRequested()) {
                    if (CODEHAUS.equals(d.getGroupId())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> upgrade = delegate.getVisitor(requireNonNull(acc.upgrade));
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                // A build file whose Jackson 2 is 2.6 or later keeps its version, which UpgradeDependencyVersion
                // would otherwise move to 2.6.7 as well
                if (!acc.usesJackson1 || tree == null || isBuildFile(tree) && !hasJackson2BelowMinimum(tree)) {
                    return tree;
                }
                return upgrade.visit(tree, ctx);
            }
        };
    }
}
