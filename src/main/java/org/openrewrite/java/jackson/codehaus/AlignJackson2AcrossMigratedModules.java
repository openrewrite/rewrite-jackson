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
import org.openrewrite.ScanningRecipe;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.maven.AddManagedDependencyVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.UpgradeDependencyVersion;
import org.openrewrite.maven.UpgradeTransitiveDependencyVersion;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Collections.singletonList;

/**
 * Maven takes the nearest of two versions of a dependency, and the first of two that are equally near, where Gradle
 * takes the newest. So in a Maven build the Jackson 2 that the migration brings can lose to an older one:
 * <ul>
 *     <li>where a dependency declared before the swapped Jackson 1 artifact brings an older {@code jackson-core}, such
 *     as Elasticsearch 2.4, that one wins over the {@code jackson-core} of the swapped {@code jackson-databind};</li>
 *     <li>where a module depends on another module of the build that the migration moves to the newest Jackson 2,
 *     the Jackson 2 that module gets on its own, such as a {@code jackson-datatype-joda} added at the version of an
 *     older transitive {@code jackson-core}, or one held at 2.6.7, mixes with the newest.</li>
 * </ul>
 */
public class AlignJackson2AcrossMigratedModules extends ScanningRecipe<AlignJackson2AcrossMigratedModules.Accumulator> {

    private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";
    private static final String NEWEST = "2.x";

    @Getter
    final String displayName = "Align Jackson 2 across the Maven modules that move from Jackson Codehaus (legacy)";

    @Getter
    final String description = "Runs after `CodehausDependencyToFasterXML`. In a Maven module that declared Jackson 1 " +
                               "and no Jackson 2, where another dependency brings an older `jackson-core` that Maven " +
                               "takes over the one of the swapped `jackson-databind`, manages `jackson-core` at the " +
                               "version of that `jackson-databind`. In a Maven module that depends on another module " +
                               "of the build that moves to the newest Jackson 2, upgrades the Jackson 2 artifacts it " +
                               "declares or manages, and the `jackson-core`, `jackson-databind` and `jackson-annotations` " +
                               "that reach it, to the newest Jackson 2 too, as Gradle would resolve them. In a Gradle build " +
                               "file that had no `dependencies` block, moves the one the migration appended ahead of " +
                               "the task configuration, which can resolve the configurations before Gradle gets to it.";

    public static class Accumulator {
        final Set<Path> swapped = new HashSet<>();
        final Map<Path, GroupArtifact> moduleDirs = new HashMap<>();
        final Set<GroupArtifact> declaringJackson1 = new HashSet<>();
        final Set<Path> managingDatabind = new HashSet<>();
        final Set<GroupArtifact> reachingJackson1WithoutDatabind = new HashSet<>();
        final List<Path> jackson1Sources = new ArrayList<>();
        final UpgradeDependencyVersion upgrade = new UpgradeDependencyVersion("com.fasterxml.jackson*", "*", NEWEST,
                null, null, null);
        final UpgradeTransitiveDependencyVersion upgradeTransitive = new UpgradeTransitiveDependencyVersion(
                JACKSON2_CORE, "jackson-*", NEWEST, null, null, null, null, null, null, null, null);
        final UpgradeDependencyVersion.Accumulator upgradeAcc;
        final UpgradeTransitiveDependencyVersion.Accumulator upgradeTransitiveAcc;
        @Nullable Set<GroupArtifact> movingToNewest;

        Accumulator(ExecutionContext ctx) {
            upgradeAcc = upgrade.getInitialValue(ctx);
            upgradeTransitiveAcc = upgradeTransitive.getInitialValue(ctx);
        }

        /**
         * The modules that the migration gives the newest Jackson 2: those that declare Jackson 1, which is swapped,
         * and those whose code uses Jackson 1 that only reaches them transitively, with no {@code jackson-databind}
         * for {@code CodehausDependencyToFasterXML} to take instead of adding the newest.
         */
        Set<GroupArtifact> movingToNewest() {
            if (movingToNewest == null) {
                movingToNewest = new HashSet<>(declaringJackson1);
                for (Path source : jackson1Sources) {
                    GroupArtifact module = moduleOf(source);
                    if (module != null && reachingJackson1WithoutDatabind.contains(module)) {
                        movingToNewest.add(module);
                    }
                }
            }
            return movingToNewest;
        }

        private @Nullable GroupArtifact moduleOf(Path source) {
            GroupArtifact module = null;
            int depth = -1;
            for (Map.Entry<Path, GroupArtifact> dir : moduleDirs.entrySet()) {
                boolean root = dir.getKey().toString().isEmpty();
                int dirDepth = root ? 0 : dir.getKey().getNameCount();
                if ((root || source.startsWith(dir.getKey())) && dirDepth > depth) {
                    module = dir.getValue();
                    depth = dirDepth;
                }
            }
            return module;
        }
    }

    @Override
    public List<Recipe> getRecipeList() {
        return singletonList(new MoveAddedDependenciesAheadOfTasks());
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator(ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> upgradeScanner = acc.upgrade.getScanner(acc.upgradeAcc);
        TreeVisitor<?, ExecutionContext> upgradeTransitiveScanner = acc.upgradeTransitive.getScanner(acc.upgradeTransitiveAcc);
        TreeVisitor<?, ExecutionContext> pomScanner = new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                MavenResolutionResult mrr = getResolutionResult();
                GroupArtifact module = new GroupArtifact(mrr.getPom().getGroupId(), mrr.getPom().getArtifactId());
                Path dir = document.getSourcePath().getParent();
                acc.moduleDirs.put(dir == null ? Paths.get("") : dir, module);

                boolean declaresJackson1 = false;
                boolean declaresJackson2 = false;
                boolean reachesJackson1 = false;
                boolean reachesDatabind = false;
                for (List<ResolvedDependency> dependencies : mrr.getDependencies().values()) {
                    for (ResolvedDependency dependency : dependencies) {
                        boolean jackson1 = CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId());
                        reachesJackson1 |= jackson1;
                        reachesDatabind |= JACKSON2_CORE.equals(dependency.getGroupId()) &&
                                           "jackson-databind".equals(dependency.getArtifactId());
                        if (dependency.isDirect()) {
                            declaresJackson1 |= jackson1;
                            declaresJackson2 |= dependency.getGroupId().startsWith("com.fasterxml.jackson");
                        }
                    }
                }
                if (declaresJackson1 && !declaresJackson2) {
                    acc.swapped.add(document.getSourcePath());
                }
                // Where a parent or BOM manages jackson-databind, such as Spring Boot's, the Jackson 2 that is
                // swapped in or added takes its version rather than the newest
                if (managesDatabind(mrr)) {
                    acc.managingDatabind.add(document.getSourcePath());
                } else {
                    if (declaresJackson1) {
                        acc.declaringJackson1.add(module);
                    } else if (reachesJackson1 && !reachesDatabind) {
                        acc.reachingJackson1WithoutDatabind.add(module);
                    }
                }
                return document;
            }
        };
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof JavaSourceFile) {
                    for (JavaType type : ((JavaSourceFile) tree).getTypesInUse().getTypesInUse()) {
                        if (type instanceof JavaType.FullyQualified &&
                            ((JavaType.FullyQualified) type).getFullyQualifiedName().startsWith(CodehausDependencyToFasterXML.CODEHAUS + ".")) {
                            acc.jackson1Sources.add(((JavaSourceFile) tree).getSourcePath());
                            break;
                        }
                    }
                } else if (tree instanceof SourceFile && pomScanner.isAcceptable((SourceFile) tree, ctx)) {
                    pomScanner.visit(tree, ctx);
                    upgradeScanner.visit(tree, ctx);
                    upgradeTransitiveScanner.visit(tree, ctx);
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                Xml.Document completed = (Xml.Document) new CompleteTwoPartVersions().visitNonNull(document, ctx);
                if (completed != document) {
                    maybeUpdateModel();
                    document = completed;
                }
                if (!acc.managingDatabind.contains(document.getSourcePath()) &&
                    dependsOnModuleMovingToNewest(getResolutionResult(), acc)) {
                    Xml.Document d = (Xml.Document) acc.upgrade.getVisitor(acc.upgradeAcc).visitNonNull(document, ctx);
                    return (Xml.Document) acc.upgradeTransitive.getVisitor(acc.upgradeTransitiveAcc).visitNonNull(d, ctx);
                }
                if (!acc.swapped.contains(document.getSourcePath())) {
                    return document;
                }
                MavenResolutionResult mrr = getResolutionResult();
                for (Scope scope : new Scope[]{Scope.Compile, Scope.Test}) {
                    String databind = version(mrr, "jackson-databind", scope, true);
                    String core = version(mrr, "jackson-core", scope, false);
                    if (databind != null && core != null && olderMinor(core, databind)) {
                        Xml.Document d = (Xml.Document) new AddManagedDependencyVisitor(JACKSON2_CORE, "jackson-core",
                                databind, null, null, null, null).visitNonNull(document, ctx);
                        if (d != document) {
                            maybeUpdateModel();
                        }
                        return d;
                    }
                }
                return document;
            }
        };
    }

    /**
     * From 2.20 on, {@code jackson-annotations} is released as 2.N where the other Jackson 2 artifacts are released as
     * 2.N.P, and Maven's {@code AddDependency} gives an artifact it adds the highest version of its family, which can
     * be that of {@code jackson-annotations}, such as a {@code jackson-datatype-joda} 2.23 that doesn't exist.
     */
    private static class CompleteTwoPartVersions extends MavenIsoVisitor<ExecutionContext> {
        private static final Pattern TWO_PART = Pattern.compile("2\\.(\\d+)");

        @Override
        public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
            Xml.Tag t = super.visitTag(tag, ctx);
            if (!isDependencyTag() && !isManagedDependencyTag()) {
                return t;
            }
            String groupId = t.getChildValue("groupId").orElse("");
            String artifactId = t.getChildValue("artifactId").orElse("");
            Matcher version = TWO_PART.matcher(t.getChildValue("version").orElse(""));
            if (!groupId.startsWith("com.fasterxml.jackson") || "jackson-annotations".equals(artifactId) ||
                !version.matches() || Integer.parseInt(version.group(1)) < 20) {
                return t;
            }
            String complete = version.group() + ".0";
            for (ResolvedDependency databind : getResolutionResult().findDependencies(JACKSON2_CORE, "jackson-databind", null)) {
                if (databind.getVersion().startsWith(version.group() + ".")) {
                    complete = databind.getVersion();
                    break;
                }
            }
            return t.withChildValue("version", complete);
        }
    }

    private static boolean managesDatabind(MavenResolutionResult mrr) {
        return mrr.getPom().getManagedVersion(JACKSON2_CORE, "jackson-databind", null, null) != null;
    }

    private static boolean dependsOnModuleMovingToNewest(MavenResolutionResult mrr, Accumulator acc) {
        GroupArtifact self = new GroupArtifact(mrr.getPom().getGroupId(), mrr.getPom().getArtifactId());
        Set<GroupArtifact> movingToNewest = acc.movingToNewest();
        for (List<ResolvedDependency> dependencies : mrr.getDependencies().values()) {
            for (ResolvedDependency dependency : dependencies) {
                GroupArtifact ga = new GroupArtifact(dependency.getGroupId(), dependency.getArtifactId());
                if (!ga.equals(self) && movingToNewest.contains(ga)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static @Nullable String version(MavenResolutionResult mrr, String artifactId, Scope scope, boolean direct) {
        for (ResolvedDependency dependency : mrr.findDependencies(JACKSON2_CORE, artifactId, scope)) {
            if (!direct || dependency.isDirect()) {
                return dependency.getVersion();
            }
        }
        return null;
    }

    /**
     * Whether the first version's major and minor version are below those of the second, as Jackson aligns its
     * artifacts by them.
     */
    static boolean olderMinor(String version, String than) {
        int[] v = majorMinor(version);
        int[] t = majorMinor(than);
        if (v == null || t == null) {
            return false;
        }
        return v[0] < t[0] || v[0] == t[0] && v[1] < t[1];
    }

    private static int @Nullable [] majorMinor(String version) {
        String[] parts = version.split("[.-]");
        if (parts.length < 2) {
            return null;
        }
        try {
            return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
