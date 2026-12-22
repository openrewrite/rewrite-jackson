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
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.marker.Markup;
import org.openrewrite.maven.AddManagedDependencyVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.UpgradeDependencyVersion;
import org.openrewrite.maven.UpgradeTransitiveDependencyVersion;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
class AlignJackson2AcrossMigratedModules extends ScanningRecipe<AlignJackson2AcrossMigratedModules.Accumulator> {

    private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";

    @Getter
    final String displayName = "Align Jackson 2 across the Maven modules that move from Jackson Codehaus (legacy)";

    @Getter
    final String description = "In a Maven module that declared Jackson 1 and no Jackson 2, where another dependency " +
                               "brings an older `jackson-core` that Maven takes over the one of the swapped " +
                               "`jackson-databind`, manages `jackson-core` at the version of that `jackson-databind`. " +
                               "In a Maven module that depends, outside its tests, on another module of the build that moves to the " +
                               "newest Jackson 2, upgrades the Jackson 2 artifacts it declares or manages, and the " +
                               "`jackson-core`, `jackson-databind` and `jackson-annotations` that reach it, to that " +
                               "Jackson 2 too, as Gradle would resolve them.";

    /**
     * The version that modules declaring Jackson 1 move to.
     */
    final String version;

    AlignJackson2AcrossMigratedModules(String version) {
        this.version = version;
    }

    public static class Accumulator {
        final Set<Path> swapped = new HashSet<>();
        final Set<Path> declaredJackson1 = new HashSet<>();
        final MigratedJackson2Versions jackson2 = new MigratedJackson2Versions();
        final UpgradeDependencyVersion upgrade;
        final UpgradeTransitiveDependencyVersion upgradeTransitive;
        final UpgradeDependencyVersion.Accumulator upgradeAcc;
        final UpgradeTransitiveDependencyVersion.Accumulator upgradeTransitiveAcc;

        Accumulator(String version, ExecutionContext ctx) {
            upgrade = new UpgradeDependencyVersion("com.fasterxml.jackson*", "*", version, null, null, null);
            upgradeTransitive = new UpgradeTransitiveDependencyVersion(JACKSON2_CORE, "jackson-*", version,
                    null, null, null, null, null, null, null, null);
            upgradeAcc = upgrade.getInitialValue(ctx);
            upgradeTransitiveAcc = upgradeTransitive.getInitialValue(ctx);
        }
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator(version, ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> upgradeScanner = acc.upgrade.getScanner(acc.upgradeAcc);
        TreeVisitor<?, ExecutionContext> upgradeTransitiveScanner = acc.upgradeTransitive.getScanner(acc.upgradeTransitiveAcc);
        TreeVisitor<?, ExecutionContext> pomScanner = new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                boolean declaresJackson1 = false;
                boolean declaresJackson2 = false;
                for (List<ResolvedDependency> dependencies : getResolutionResult().getDependencies().values()) {
                    for (ResolvedDependency dependency : dependencies) {
                        if (dependency.isDirect()) {
                            declaresJackson1 |= CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId());
                            declaresJackson2 |= dependency.getGroupId().startsWith("com.fasterxml.jackson");
                        }
                    }
                }
                if (declaresJackson1) {
                    acc.declaredJackson1.add(document.getSourcePath());
                    if (!declaresJackson2) {
                        acc.swapped.add(document.getSourcePath());
                    }
                }
                return document;
            }
        };
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    acc.jackson2.scan((SourceFile) tree);
                }
                if (!(tree instanceof JavaSourceFile) && tree instanceof SourceFile && pomScanner.isAcceptable((SourceFile) tree, ctx)) {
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
                if (acc.declaredJackson1.contains(document.getSourcePath())) {
                    completed = (Xml.Document) new ReuseJackson2VersionProperty().visitNonNull(completed, ctx);
                }
                if (completed != document) {
                    maybeUpdateModel();
                    document = completed;
                }
                if (acc.jackson2.dependsOnModuleMovingToNewest(document.getSourcePath())) {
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
     * be that of {@code jackson-annotations}, such as a {@code jackson-datatype-joda} 2.23 that doesn't exist. The
     * other way round, a version property that the migration raises can also set {@code jackson-annotations}, which then
     * takes 2.N of its own.
     */
    private static class CompleteTwoPartVersions extends MavenIsoVisitor<ExecutionContext> {
        private static final Pattern TWO_PART = Pattern.compile("2\\.(\\d+)");
        private static final Pattern THREE_PART = Pattern.compile("(2\\.(\\d+))\\.\\d+");

        @Override
        public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
            Xml.Tag t = super.visitTag(tag, ctx);
            if (!isDependencyTag() && !isManagedDependencyTag()) {
                return t;
            }
            String groupId = t.getChildValue("groupId").orElse("");
            String artifactId = t.getChildValue("artifactId").orElse("");
            if ("com.fasterxml.jackson.core".equals(groupId) && "jackson-annotations".equals(artifactId)) {
                String declared = t.getChildValue("version").orElse("");
                String value = getResolutionResult().getPom().getValue(declared);
                Matcher resolved = THREE_PART.matcher(value == null ? "" : value);
                // The raised property left a warning that jackson-annotations 2.N.P can't be downloaded
                return declared.contains("${") && resolved.matches() && Integer.parseInt(resolved.group(2)) >= 20 ?
                        t.withChildValue("version", resolved.group(1)).withMarkers(t.getMarkers().removeByType(Markup.Warn.class)) : t;
            }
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

    /**
     * Swapping a Jackson 1 artifact into a Jackson 2 one the module already declares on a version property, such as
     * {@code ${jackson.version}}, leaves the Jackson 2 one at the property's raised value as a literal, so it is given
     * the property back.
     */
    private static class ReuseJackson2VersionProperty extends MavenIsoVisitor<ExecutionContext> {
        private final Map<String, String> propertyOfValue = new HashMap<>();

        @Override
        public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
            new MavenIsoVisitor<ExecutionContext>() {
                @Override
                public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                    if ((isDependencyTag() || isManagedDependencyTag()) && isJackson2(tag)) {
                        String version = tag.getChildValue("version").orElse("");
                        String value = getResolutionResult().getPom().getValue(version);
                        if (version.matches("\\$\\{[^}]+}") && value != null) {
                            propertyOfValue.putIfAbsent(value, version);
                        }
                    }
                    return super.visitTag(tag, ctx);
                }
            }.visitNonNull(document, ctx, getCursor().getParentOrThrow());
            return super.visitDocument(document, ctx);
        }

        @Override
        public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
            Xml.Tag t = super.visitTag(tag, ctx);
            if ((isDependencyTag() || isManagedDependencyTag()) && isJackson2(t)) {
                String property = propertyOfValue.get(t.getChildValue("version").orElse(""));
                if (property != null) {
                    return t.withChildValue("version", property);
                }
            }
            return t;
        }

        private static boolean isJackson2(Xml.Tag tag) {
            return tag.getChildValue("groupId").orElse("").startsWith("com.fasterxml.jackson");
        }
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
