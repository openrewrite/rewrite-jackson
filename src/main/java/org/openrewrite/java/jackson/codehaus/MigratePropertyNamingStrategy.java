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
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradlePluginDescriptor;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.ReplaceConstantWithAnotherConstant;
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;

import java.util.*;

import static org.openrewrite.java.jackson.codehaus.AlignJackson2AcrossMigratedModules.olderMinor;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;

/**
 * Jackson 2.12 moved the naming strategies to {@code PropertyNamingStrategies}, and later releases removed Jackson 1's
 * names for them from {@code PropertyNamingStrategy}. So which of the two the migrated code can use depends on the
 * Jackson 2 the module ends up with, which is decided from the build as it is before the migration: a version that a
 * parent, BOM or Spring dependency management plugin manages, or a {@code jackson-databind} that only reaches the
 * module transitively, stays; otherwise the module gets the newest Jackson 2.
 */
public class MigratePropertyNamingStrategy extends ScanningRecipe<MigratePropertyNamingStrategy.Accumulator> {

    private static final String JACKSON1_STRATEGY = "org.codehaus.jackson.map.PropertyNamingStrategy";
    private static final String STRATEGIES = "com.fasterxml.jackson.databind.PropertyNamingStrategies";
    private static final String DATABIND_GROUP = "com.fasterxml.jackson.core";
    private static final String DATABIND = "jackson-databind";
    private static final String STRATEGIES_SINCE = "2.12";

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) `PropertyNamingStrategy` to the Jackson 2 the module gets";

    @Getter
    final String description = "Moves Jackson 1's `CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES`, " +
                               "`LowerCaseWithUnderscoresStrategy` and `PropertyNamingStrategyBase` to " +
                               "`PropertyNamingStrategies.SNAKE_CASE`, `SnakeCaseStrategy` and `NamingBase`, where the " +
                               "module gets Jackson 2.12 or newer. Where its Jackson 2 stays below 2.12, such as one a " +
                               "Spring Boot 1 parent manages, they keep their names on Jackson 2's " +
                               "`PropertyNamingStrategy`, which has them up to 2.12.";

    public static class Accumulator {
        final Set<JavaProject> belowStrategies = new HashSet<>();
        final Map<JavaProject, Set<GroupArtifact>> mavenDependencies = new HashMap<>();
        final Map<JavaProject, Boolean> mavenBelow = new HashMap<>();
        final Set<GroupArtifact> movingToNewest = new HashSet<>();

        boolean below(JavaProject project) {
            if (belowStrategies.contains(project)) {
                return true;
            }
            Boolean maven = mavenBelow.get(project);
            if (maven == null || !maven) {
                return false;
            }
            // A Maven module that depends on another module of the build that moves to the newest Jackson 2 is
            // aligned with it by the dependency migration
            for (GroupArtifact dependency : mavenDependencies.getOrDefault(project, Collections.emptySet())) {
                if (movingToNewest.contains(dependency)) {
                    return false;
                }
            }
            return true;
        }
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile) || tree instanceof JavaSourceFile) {
                    return tree;
                }
                JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
                if (project == null) {
                    return tree;
                }
                MavenResolutionResult mrr = tree.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
                if (mrr != null) {
                    scanMaven(mrr, project, acc);
                }
                GradleProject gradle = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
                if (gradle != null && gradleStaysBelow(gradle)) {
                    acc.belowStrategies.add(project);
                }
                return tree;
            }
        };
    }

    private static void scanMaven(MavenResolutionResult mrr, JavaProject project, Accumulator acc) {
        String managed = mrr.getPom().getManagedVersion(DATABIND_GROUP, DATABIND, null, null);
        boolean declaresJackson1 = false;
        for (Dependency requested : mrr.getPom().getRequestedDependencies()) {
            declaresJackson1 |= CODEHAUS.equals(requested.getGroupId());
        }
        Set<GroupArtifact> dependencies = new HashSet<>();
        String databind = null;
        String declaredDatabind = null;
        for (List<ResolvedDependency> resolved : mrr.getDependencies().values()) {
            for (ResolvedDependency dependency : resolved) {
                dependencies.add(new GroupArtifact(dependency.getGroupId(), dependency.getArtifactId()));
                if (DATABIND_GROUP.equals(dependency.getGroupId()) && DATABIND.equals(dependency.getArtifactId())) {
                    databind = dependency.getVersion();
                    if (dependency.isDirect()) {
                        declaredDatabind = dependency.getVersion();
                    }
                }
            }
        }
        acc.mavenDependencies.put(project, dependencies);
        boolean below;
        if (managed != null) {
            below = olderMinor(managed, STRATEGIES_SINCE);
        } else if (declaredDatabind != null) {
            below = olderMinor(declaredDatabind, STRATEGIES_SINCE);
        } else if (declaresJackson1) {
            below = false;
            acc.movingToNewest.add(new GroupArtifact(mrr.getPom().getGroupId(), mrr.getPom().getArtifactId()));
        } else {
            below = databind != null && olderMinor(databind, STRATEGIES_SINCE);
        }
        acc.mavenBelow.put(project, below);
    }

    /**
     * Gradle takes the newest of the versions that reach a configuration, so only a version that the Spring dependency
     * management plugin manages, or a {@code jackson-databind} that reaches a project that declares no Jackson 1, stays.
     */
    private static boolean gradleStaysBelow(GradleProject gradle) {
        boolean springManaged = false;
        for (GradlePluginDescriptor plugin : gradle.getPlugins()) {
            springManaged |= "io.spring.dependency-management".equals(plugin.getId());
        }
        boolean declaresJackson1 = false;
        String databind = null;
        for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
            for (Dependency requested : configuration.getRequested()) {
                declaresJackson1 |= CODEHAUS.equals(requested.getGroupId());
            }
            for (ResolvedDependency resolved : configuration.getResolved()) {
                ResolvedDependency found = DATABIND_GROUP.equals(resolved.getGroupId()) &&
                                           DATABIND.equals(resolved.getArtifactId()) ? resolved :
                        resolved.findDependency(DATABIND_GROUP, DATABIND);
                if (found != null && (databind == null || olderMinor(found.getVersion(), databind))) {
                    databind = found.getVersion();
                }
            }
        }
        return databind != null && (springManaged || !declaresJackson1) && olderMinor(databind, STRATEGIES_SINCE);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        List<TreeVisitor<?, ExecutionContext>> toStrategies = Arrays.asList(
                new ReplaceConstantWithAnotherConstant(JACKSON1_STRATEGY + ".CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES",
                        STRATEGIES + ".SNAKE_CASE").getVisitor(),
                new ChangeType(JACKSON1_STRATEGY + "$LowerCaseWithUnderscoresStrategy",
                        STRATEGIES + "$SnakeCaseStrategy", null).getVisitor(),
                new ChangeType(JACKSON1_STRATEGY + "$PropertyNamingStrategyBase",
                        STRATEGIES + "$NamingBase", null).getVisitor());
        return Preconditions.check(new UsesType<>("org.codehaus.jackson.map..*", true), new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof JavaSourceFile)) {
                    return tree;
                }
                JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
                if (project != null && acc.below(project)) {
                    return tree;
                }
                Tree t = tree;
                for (TreeVisitor<?, ExecutionContext> visitor : toStrategies) {
                    t = visitor.visit(t, ctx);
                }
                return t;
            }
        });
    }
}
