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
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.AddDependencyVisitor;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.dependencies.AddDependency;
import org.openrewrite.java.dependencies.ChangeDependency;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.marker.JavaProject;
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenDownloadingException;
import org.openrewrite.maven.MavenDownloadingExceptions;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.internal.MavenPomDownloader;
import org.openrewrite.maven.table.MavenMetadataFailures;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.Pom;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedManagedDependency;
import org.openrewrite.maven.tree.ResolvedPom;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.maven.tree.Version;
import org.openrewrite.xml.XmlIsoVisitor;
import org.openrewrite.xml.tree.Content;
import org.openrewrite.xml.tree.Xml;

import java.util.*;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static java.util.Objects.requireNonNull;

@Value
@EqualsAndHashCode(callSuper = false)
public class CodehausDependencyToFasterXML extends Recipe {

    @Option(displayName = "Codehaus Jackson version",
            description = "The version of Codehaus Jackson to replace.",
            example = "2.x",
            required = false)
    @Nullable
    String version;

    String displayName = "Migrate dependencies from Jackson Codehaus (legacy) to FasterXML";

    String description = "Replace Codehaus Jackson dependencies, including the `-lgpl` artifacts and the `jackson-jaxrs`, " +
                         "`jackson-xc`, `jackson-smile` and `jackson-mrbean` companion modules, with their FasterXML " +
                         "Jackson 2 counterparts. Where a module uses Jackson 1 types that reach it transitively, or " +
                         "from an artifact other than the one that declares them, adds the Jackson 2 artifact that " +
                         "holds their counterparts, in the scope the types are used in and at the version of the " +
                         "Jackson 2 artifacts the build already has, if any, such as `jackson-datatype-joda` where the " +
                         "Jackson 1 Joda serializers are used. Upgrades Jackson 2 artifacts below 2.6 to " +
                         "2.6.7, the oldest release with the API the migrated code uses. Carries the swap into the `maven-shade-plugin` " +
                         "and `maven-assembly-plugin` configuration of the modules it changes.";

    private static final String CODEHAUS = "org.codehaus.jackson";

    /**
     * The oldest Jackson 2 the migrated code compiles against: it calls {@code ObjectMapper.readerFor}, which Jackson 2
     * has from 2.6.
     */
    private static final String MINIMUM_JACKSON_2 = "2.6";

    /**
     * The Jackson 2 version a build below {@link #MINIMUM_JACKSON_2} is upgraded to: the last 2.6 release, which every
     * Jackson 2 artifact the migration adds or swaps to has.
     */
    private static final String MINIMUM_JACKSON_2_RELEASE = "2.6.7";

    /**
     * Each Jackson 1 artifact and the Jackson 2 artifact that replaces it.
     */
    private static final String[][] ARTIFACTS = {
            {"jackson-core-asl", "com.fasterxml.jackson.core", "jackson-core"},
            {"jackson-core-lgpl", "com.fasterxml.jackson.core", "jackson-core"},
            {"jackson-mapper-asl", "com.fasterxml.jackson.core", "jackson-databind"},
            {"jackson-mapper-lgpl", "com.fasterxml.jackson.core", "jackson-databind"},
            {"jackson-jaxrs", "com.fasterxml.jackson.jaxrs", "jackson-jaxrs-json-provider"},
            {"jackson-xc", "com.fasterxml.jackson.module", "jackson-module-jaxb-annotations"},
            {"jackson-smile", "com.fasterxml.jackson.dataformat", "jackson-dataformat-smile"},
            {"jackson-mrbean", "com.fasterxml.jackson.module", "jackson-module-mrbean"}
    };

    /**
     * Each Jackson 2 artifact, and the types whose use calls for it: the Jackson 1 types whose counterparts it holds,
     * since the dependency is decided on the sources as they were before the types moved, and the Jackson 2 types.
     */
    private static final String[][] USAGES = {
            {"com.fasterxml.jackson.core", "jackson-databind",
                    "org.codehaus.jackson.map..*",
                    "org.codehaus.jackson.node..*",
                    "org.codehaus.jackson.schema..*",
                    "org.codehaus.jackson.JsonNode",
                    "org.codehaus.jackson.type.JavaType",
                    "org.codehaus.jackson.util.TokenBuffer",
                    "com.fasterxml.jackson.databind..*"},
            {"com.fasterxml.jackson.core", "jackson-core",
                    "org.codehaus.jackson.*",
                    "org.codehaus.jackson.format..*",
                    "org.codehaus.jackson.impl..*",
                    "org.codehaus.jackson.io..*",
                    "org.codehaus.jackson.sym..*",
                    "org.codehaus.jackson.util..*",
                    "org.codehaus.jackson.type.TypeReference",
                    "com.fasterxml.jackson.core..*"},
            {"com.fasterxml.jackson.core", "jackson-annotations",
                    "org.codehaus.jackson.annotate..*",
                    "com.fasterxml.jackson.annotation..*"},
            {"com.fasterxml.jackson.jaxrs", "jackson-jaxrs-json-provider",
                    "org.codehaus.jackson.jaxrs..*"},
            {"com.fasterxml.jackson.module", "jackson-module-jaxb-annotations",
                    "org.codehaus.jackson.xc..*"},
            {"com.fasterxml.jackson.dataformat", "jackson-dataformat-smile",
                    "org.codehaus.jackson.smile..*"},
            {"com.fasterxml.jackson.module", "jackson-module-mrbean",
                    "org.codehaus.jackson.mrbean..*"},
            {"com.fasterxml.jackson.datatype", "jackson-datatype-joda",
                    "org.codehaus.jackson.map.ext.JodaSerializers$*",
                    "org.codehaus.jackson.map.ext.JodaDeserializers$*"}
    };

    @Override
    public List<Recipe> getRecipeList() {
        List<Recipe> recipes = new ArrayList<>();
        recipes.add(new UpgradeJackson2ToMinimumVersion());
        recipes.add(new RemoveJackson1WhereJackson2Declared());
        String newVersion = version == null ? "2.x" : version;
        for (String[] artifact : ARTIFACTS) {
            recipes.add(new ChangeJackson1Dependency(artifact[0], artifact[1], artifact[2], newVersion));
        }
        recipes.add(new ChangeJackson1PackagingReferences());
        // jackson-databind brings jackson-core and jackson-annotations, so a module that needs it needs neither added.
        // They are added before it: once a POM of a multi-module build is given jackson-databind in the test scope,
        // AddDependency no longer adds jackson-annotations to its compile scope.
        List<String> databind = Arrays.asList(USAGES[0]).subList(2, USAGES[0].length);
        List<String[]> usages = new ArrayList<>(Arrays.asList(USAGES).subList(1, USAGES.length));
        usages.add(2, USAGES[0]);
        for (String[] usage : usages) {
            boolean broughtByDatabind = "jackson-core".equals(usage[1]) || "jackson-annotations".equals(usage[1]);
            for (int i = 2; i < usage.length; i++) {
                recipes.add(new AddJackson2Dependency(usage[0], usage[1], newVersion, usage[i],
                        broughtByDatabind ? databind : emptyList()));
            }
        }
        recipes.add(new AlignJacksonCoreAndAnnotationsWithDatabind());
        return recipes;
    }

    /**
     * Upgrades the Jackson 2 artifacts a build already declares below {@link #MINIMUM_JACKSON_2} to
     * {@link #MINIMUM_JACKSON_2_RELEASE}, in a repository that declares Jackson 1 or whose sources use it. The migrated
     * code calls Jackson 2 API that older versions lack, such as {@code readerFor}, and the artifacts the migration adds
     * or swaps to take the version of the ones the build declares, no lower than {@link #MINIMUM_JACKSON_2_RELEASE}.
     */
    @Getter
    @EqualsAndHashCode(callSuper = false, exclude = "delegate")
    static class UpgradeJackson2ToMinimumVersion extends ScanningRecipe<UpgradeJackson2ToMinimumVersion.Accumulator> {
        private final transient org.openrewrite.java.dependencies.UpgradeDependencyVersion delegate =
                new org.openrewrite.java.dependencies.UpgradeDependencyVersion("com.fasterxml.jackson*", "*",
                        MINIMUM_JACKSON_2_RELEASE, null, null, null);

        private final String displayName = "Upgrade Jackson 2 below 2.6 to 2.6";

        private final String description = "Upgrades the Jackson 2 artifacts a build declares below 2.6 to 2.6.7, where " +
                                           "the build declares Jackson 1 or the sources use it, since the migrated code " +
                                           "calls Jackson 2 API such as `ObjectMapper.readerFor` that older versions lack.";

        static class Accumulator {
            boolean usesJackson1;
            org.openrewrite.java.dependencies.UpgradeDependencyVersion.@Nullable Accumulator upgrade;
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
                for (org.openrewrite.maven.tree.Dependency d : maven.getPom().getRequestedDependencies()) {
                    if (CODEHAUS.equals(d.getGroupId())) {
                        return true;
                    }
                }
            }
            GradleProject gradle = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
            if (gradle != null) {
                for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                    for (org.openrewrite.maven.tree.Dependency d : configuration.getRequested()) {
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

    /**
     * Removes a Jackson 1 dependency from a {@code <dependencies>} section of a POM that already declares its Jackson 2
     * counterpart in a scope at least as broad, or from a Gradle configuration that is or extends one that declares it,
     * where changing it would give the build a second declaration of the Jackson 2 artifact and move the one already
     * there, and the version property of the Jackson 1 one, to the newest release.
     */
    static class RemoveJackson1WhereJackson2Declared extends Recipe {
        @Getter
        final String displayName = "Remove Jackson 1 dependencies whose Jackson 2 counterpart is already declared";

        @Getter
        final String description = "Removes a Jackson 1 dependency, or managed dependency, from a POM section or Gradle " +
                                   "configuration that already has the Jackson 2 artifact that replaces it, which keeps that " +
                                   "declaration and its version.";

        @Override
        public TreeVisitor<?, ExecutionContext> getVisitor() {
            TreeVisitor<?, ExecutionContext> maven = mavenVisitor();
            return new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (tree instanceof Xml.Document) {
                        return maven.visit(tree, ctx);
                    }
                    if (tree instanceof SourceFile && IsBuildGradle.matches(((SourceFile) tree).getSourcePath())) {
                        GradleProject project = tree.getMarkers().findFirst(GradleProject.class).orElse(null);
                        if (project != null) {
                            Tree t = tree;
                            for (String[] removal : gradleRemovals(project)) {
                                t = new org.openrewrite.gradle.RemoveDependency(CODEHAUS, removal[0], removal[1]).getVisitor().visit(t, ctx);
                            }
                            return t;
                        }
                    }
                    return tree;
                }
            };
        }

        /**
         * The Jackson 1 artifact and configuration of each dependency declared in a configuration that is, or extends,
         * one that declares its Jackson 2 counterpart.
         */
        private static List<String[]> gradleRemovals(GradleProject project) {
            List<String[]> removals = new ArrayList<>();
            for (GradleDependencyConfiguration configuration : project.getConfigurations()) {
                for (org.openrewrite.maven.tree.Dependency dependency : configuration.getRequested()) {
                    String jackson2 = CODEHAUS.equals(dependency.getGroupId()) && dependency.getClassifier() == null ?
                            jackson2Counterpart(dependency.getArtifactId()) : null;
                    if (jackson2 == null) {
                        continue;
                    }
                    List<GradleDependencyConfiguration> covering = new ArrayList<>(configuration.allExtendsFrom());
                    covering.add(configuration);
                    for (GradleDependencyConfiguration c : covering) {
                        if (c.getRequested().stream().anyMatch(d -> jackson2.equals(d.getGroupId() + ":" + d.getArtifactId()))) {
                            removals.add(new String[]{dependency.getArtifactId(), configuration.getName()});
                            break;
                        }
                    }
                }
            }
            return removals;
        }

        private static TreeVisitor<?, ExecutionContext> mavenVisitor() {
            return new MavenIsoVisitor<ExecutionContext>() {
                @Override
                public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                    Xml.Tag t = super.visitTag(tag, ctx);
                    if (!"dependencies".equals(t.getName()) || t.getContent() == null) {
                        return t;
                    }
                    Map<String, Set<String>> declared = new HashMap<>();
                    for (Xml.Tag dependency : t.getChildren("dependency")) {
                        declared.computeIfAbsent(coordinates(dependency), k -> new HashSet<>()).add(scope(dependency));
                    }
                    List<Content> kept = new ArrayList<>(t.getContent().size());
                    boolean removed = false;
                    for (Content content : t.getContent()) {
                        if (content instanceof Xml.Tag && "dependency".equals(((Xml.Tag) content).getName())) {
                            Xml.Tag dependency = (Xml.Tag) content;
                            String jackson2 = jackson2Counterpart(dependency);
                            Set<String> jackson2Scopes = jackson2 == null ? emptySet() : declared.getOrDefault(jackson2, emptySet());
                            if (jackson2Scopes.stream().anyMatch(scope -> holds(scope, scope(dependency)))) {
                                removed = true;
                                continue;
                            }
                        }
                        kept.add(content);
                    }
                    if (!removed) {
                        return t;
                    }
                    maybeUpdateModel();
                    return t.withContent(kept);
                }
            };
        }

        private static String coordinates(Xml.Tag dependency) {
            return dependency.getChildValue("groupId").orElse("") + ":" + dependency.getChildValue("artifactId").orElse("");
        }

        private static String scope(Xml.Tag dependency) {
            return dependency.getChildValue("scope").orElse("compile");
        }

        private static @Nullable String jackson2Counterpart(Xml.Tag dependency) {
            if (!CODEHAUS.equals(dependency.getChildValue("groupId").orElse(null)) ||
                dependency.getChildValue("classifier").isPresent()) {
                return null;
            }
            return jackson2Counterpart(dependency.getChildValue("artifactId").orElse(null));
        }

        private static @Nullable String jackson2Counterpart(@Nullable String artifactId) {
            for (String[] artifact : ARTIFACTS) {
                if (artifact[0].equals(artifactId)) {
                    return artifact[1] + ":" + artifact[2];
                }
            }
            return null;
        }
    }

    /**
     * Changes a Jackson 1 dependency to its Jackson 2 counterpart, at the version of the Jackson 2 artifacts the build
     * file already declares, so that the swapped artifact, such as {@code jackson-jaxrs-json-provider}, resolves against
     * the {@code jackson-core} and {@code jackson-databind} it was built with, or with no version where a Maven
     * {@code dependencyManagement} or a Gradle Jackson BOM platform decides it. The version option is used only where
     * the build has no Jackson 2 artifact.
     */
    @Getter
    @EqualsAndHashCode(callSuper = false, exclude = "delegate")
    static class ChangeJackson1Dependency extends ScanningRecipe<ChangeDependency.Accumulator> {
        private final String oldArtifactId;
        private final String newGroupId;
        private final String newArtifactId;
        private final String version;
        private final transient ChangeDependency delegate;

        ChangeJackson1Dependency(String oldArtifactId, String newGroupId, String newArtifactId, String version) {
            this.oldArtifactId = oldArtifactId;
            this.newGroupId = newGroupId;
            this.newArtifactId = newArtifactId;
            this.version = version;
            this.delegate = changeDependency(version);
        }

        private final String displayName = "Change a Jackson 1 dependency to its Jackson 2 counterpart";

        private final String description = "Changes the Jackson 1 artifact to the Jackson 2 one, at the version of the " +
                                           "Jackson 2 artifacts the build already has.";

        @Override
        public String getInstanceNameSuffix() {
            return String.format("`%s:%s` to `%s:%s`", CODEHAUS, oldArtifactId, newGroupId, newArtifactId);
        }

        private ChangeDependency changeDependency(@Nullable String newVersion) {
            return new ChangeDependency(CODEHAUS, oldArtifactId, newGroupId, newArtifactId, newVersion, null, null, null);
        }

        @Override
        public ChangeDependency.Accumulator getInitialValue(ExecutionContext ctx) {
            return delegate.getInitialValue(ctx);
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getScanner(ChangeDependency.Accumulator acc) {
            return delegate.getScanner(acc);
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getVisitor(ChangeDependency.Accumulator acc) {
            Map<String, TreeVisitor<?, ExecutionContext>> byVersion = new HashMap<>();
            return new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (!(tree instanceof SourceFile)) {
                        return tree;
                    }
                    String aligned = AddJackson2Dependency.alignedVersion((SourceFile) tree, newArtifactId, version, true);
                    TreeVisitor<?, ExecutionContext> change;
                    try {
                        // Under a Jackson BOM platform, the version is left out after the change
                        change = byVersion.computeIfAbsent(String.valueOf(aligned),
                                v -> changeDependency(aligned == null ? version : aligned).getVisitor(acc));
                    } catch (IllegalStateException e) {
                        // ChangeDependencyGroupIdAndArtifactId takes no property it can't read as a version, such as
                        // ${com.fasterxml.jackson.version}, so the version the property resolves to is written instead
                        String resolved = AddJackson2Dependency.alignedVersion((SourceFile) tree, newArtifactId, version, false);
                        change = byVersion.computeIfAbsent(String.valueOf(resolved),
                                v -> changeDependency(resolved == null ? version : resolved).getVisitor(acc));
                    }
                    Tree t = change.visit(tree, ctx);
                    if (aligned == null && t != tree && t instanceof SourceFile && IsBuildGradle.matches(((SourceFile) t).getSourcePath())) {
                        t = new RemoveVersionOfGradleDependency(newGroupId + ":" + newArtifactId).visit(t, ctx);
                    }
                    return t;
                }
            };
        }
    }

    /**
     * In a POM that used Jackson 1 and now declares {@code jackson-databind}, adds {@code jackson-core} and
     * {@code jackson-annotations} at databind's version where Maven, which takes the nearest declaration rather than the
     * newest version, resolves an older one from another dependency, such as a Jackson 2 module declared before databind.
     * Databind then fails at runtime on classes its own version has and the older one lacks, such as
     * {@code JsonMerge}. Gradle takes the newest version, so it needs nothing of the kind.
     * <p>
     * A POM used Jackson 1 when it declares a Jackson 1 artifact itself, or when the sources of its module use Jackson 1
     * types: those are the modules the migration changes. One where Jackson 1 only arrives transitively, with no
     * Jackson 1 code, is left alone, since any mismatch there was there before. So is an artifact that
     * {@code dependencyManagement} manages, where the managed version, not a new declaration, decides what resolves.
     */
    static class AlignJacksonCoreAndAnnotationsWithDatabind extends ScanningRecipe<Jackson1Modules> {
        private static final String CORE = "com.fasterxml.jackson.core";

        @Getter
        final String displayName = "Align `jackson-core` and `jackson-annotations` with the `jackson-databind` a migrated POM declares";

        @Getter
        final String description = "Adds `jackson-core` and `jackson-annotations` at the version of the declared `jackson-databind` " +
                                   "where Maven resolves older ones in a POM that declared Jackson 1 or whose module's sources used it.";

        @Override
        public Jackson1Modules getInitialValue(ExecutionContext ctx) {
            return new Jackson1Modules(false);
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getScanner(Jackson1Modules acc) {
            return acc.scanner();
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getVisitor(Jackson1Modules acc) {
            return new MavenIsoVisitor<ExecutionContext>() {
                @Override
                public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                    if (!acc.usedJackson1(document)) {
                        return document;
                    }
                    Xml.Document d = document;
                    MavenResolutionResult maven = getResolutionResult();
                    for (Scope scope : new Scope[]{Scope.Compile, Scope.Provided, Scope.Test}) {
                        ResolvedDependency databind = direct(maven, "jackson-databind", scope);
                        if (databind == null) {
                            continue;
                        }
                        Version databindVersion = new Version(databind.getVersion());
                        for (String artifactId : new String[]{"jackson-core", "jackson-annotations"}) {
                            String aligned = alignedWith(artifactId, databind.getVersion());
                            ResolvedDependency resolved = first(maven, artifactId, scope);
                            if (aligned == null || resolved == null || resolved.isDirect() || isManaged(maven, artifactId) ||
                                minorOf(resolved.getVersion()) >= minorOf(databind.getVersion()) ||
                                new Version(aligned).compareTo(databindVersion) > 0) {
                                continue;
                            }
                            String declaredScope = databind.getRequested().getScope();
                            d = (Xml.Document) new org.openrewrite.maven.AddDependencyVisitor(CORE, artifactId, aligned, null,
                                    declaredScope == null || "compile".equals(declaredScope) ? null : declaredScope,
                                    null, null, null, null, null).visitNonNull(d, ctx);
                        }
                        break;
                    }
                    return d;
                }
            };
        }

        private static boolean isManaged(MavenResolutionResult maven, String artifactId) {
            for (ResolvedManagedDependency managed : maven.getPom().getDependencyManagement()) {
                if (CORE.equals(managed.getGroupId()) && artifactId.equals(managed.getArtifactId())) {
                    return true;
                }
            }
            return false;
        }

        private static @Nullable ResolvedDependency direct(MavenResolutionResult maven, String artifactId, Scope scope) {
            for (ResolvedDependency d : maven.findDependencies(CORE, artifactId, scope)) {
                if (d.isDirect()) {
                    return d;
                }
            }
            return null;
        }

        private static @Nullable ResolvedDependency first(MavenResolutionResult maven, String artifactId, Scope scope) {
            List<ResolvedDependency> found = maven.findDependencies(CORE, artifactId, scope);
            return found.isEmpty() ? null : found.get(0);
        }

        private static int minorOf(String version) {
            String[] parts = version.split("\\.");
            try {
                return parts.length < 2 ? -1 : Integer.parseInt(parts[1]);
            } catch (NumberFormatException e) {
                return -1;
            }
        }

        /**
         * The version of the artifact that goes with a databind version: its first three parts for
         * {@code jackson-core}, and for {@code jackson-annotations}, which has its own scheme, {@code 2.N} from 2.20,
         * {@code 2.N.0} before 2.10, and the first three parts in between.
         */
        private static @Nullable String alignedWith(String artifactId, String databindVersion) {
            String[] parts = databindVersion.split("\\.");
            int minor = minorOf(databindVersion);
            if (parts.length < 3 || !"2".equals(parts[0]) || minor < 0) {
                return null;
            }
            if ("jackson-core".equals(artifactId) || minor >= 10 && minor < 20) {
                return parts[0] + "." + parts[1] + "." + parts[2];
            }
            return minor >= 20 ? "2." + minor : "2." + minor + ".0";
        }
    }

    /**
     * The modules the migration changes: those whose POM declares a Jackson 1 artifact, and those whose sources use
     * Jackson 1 types. A module where Jackson 1 only arrives transitively, with no Jackson 1 code, keeps it.
     */
    static class Jackson1Modules {
        /**
         * The directory of each POM, and whether that POM declares a Jackson 1 artifact in its dependencies.
         */
        final Map<java.nio.file.Path, Boolean> declaringJackson1 = new HashMap<>();

        /**
         * The project of each POM's directory.
         */
        final Map<java.nio.file.Path, JavaProject> projects = new HashMap<>();

        /**
         * The projects whose sources use Jackson 1 types.
         */
        final Set<JavaProject> usingJackson1 = new HashSet<>();

        /**
         * The directories of the POMs whose runtime classpath still gets a Jackson 1 artifact after the migration,
         * through a dependency other than a Jackson 1 one, such as avro 1.7 or hadoop: the swap doesn't remove it.
         */
        final Set<java.nio.file.Path> keepingJackson1 = new HashSet<>();

        /**
         * For the directory of each POM, the groups of the Jackson 2 counterparts of the Jackson 1 artifacts the
         * module depends on directly, other than {@code com.fasterxml.jackson.core}, such as
         * {@code com.fasterxml.jackson.jaxrs} for {@code jackson-jaxrs}.
         */
        final Map<java.nio.file.Path, Set<String>> companionGroups = new HashMap<>();

        /**
         * Whether to find out which modules keep Jackson 1, which takes resolving the POMs that declare it again.
         */
        private final boolean packaging;

        Jackson1Modules(boolean packaging) {
            this.packaging = packaging;
        }

        TreeVisitor<?, ExecutionContext> scanner() {
            return new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (tree instanceof Xml.Document) {
                        tree.getMarkers().findFirst(MavenResolutionResult.class).ifPresent(maven -> {
                            java.nio.file.Path directory = directoryOf(((Xml.Document) tree).getSourcePath());
                            boolean declares = false;
                            for (org.openrewrite.maven.tree.Dependency d : maven.getPom().getRequestedDependencies()) {
                                if (CODEHAUS.equals(d.getGroupId())) {
                                    declares = true;
                                    break;
                                }
                            }
                            declaringJackson1.put(directory, declares);
                            Set<String> groups = new TreeSet<>();
                            Set<ResolvedDependency> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                            for (ResolvedDependency d : maven.getDependencies().getOrDefault(Scope.Runtime, emptyList())) {
                                if (d.getDepth() != 0) {
                                    continue;
                                }
                                if (CODEHAUS.equals(d.getGroupId())) {
                                    for (String[] artifact : ARTIFACTS) {
                                        if (artifact[0].equals(d.getArtifactId()) && !artifact[1].equals("com.fasterxml.jackson.core")) {
                                            groups.add(artifact[1]);
                                        }
                                    }
                                } else if (bringsJackson1(d, swappedInBuild(maven), visited)) {
                                    keepingJackson1.add(directory);
                                }
                            }
                            companionGroups.put(directory, groups);
                            if (packaging && declares && !keepingJackson1.contains(directory) && packages(maven) &&
                                keepsJackson1WithoutItsDeclarations(maven, ctx)) {
                                keepingJackson1.add(directory);
                            }
                            tree.getMarkers().findFirst(JavaProject.class).ifPresent(p -> projects.put(directory, p));
                        });
                    } else if (tree instanceof JavaSourceFile) {
                        tree.getMarkers().findFirst(JavaProject.class).ifPresent(project -> {
                            if (!usingJackson1.contains(project) &&
                                new UsesType<>(CODEHAUS + "..*", true).visit(tree, ctx) != tree) {
                                usingJackson1.add(project);
                            }
                        });
                    }
                    return tree;
                }
            };
        }

        boolean usedJackson1(Xml.Document pom) {
            return usedJackson1In(directoryOf(pom.getSourcePath()));
        }

        /**
         * Whether the module's runtime classpath still gets a Jackson 1 artifact once its own Jackson 1 declarations
         * are gone. Maven leaves a dependency off the tree of every other dependency that brings it once the module
         * declares it, so the tree of a module that declares Jackson 1 can't tell, and is resolved again without
         * those declarations.
         */
        private static boolean keepsJackson1WithoutItsDeclarations(MavenResolutionResult maven, ExecutionContext ctx) {
            ResolvedPom resolved = maven.getPom();
            Pom requested = resolved.getRequested();
            List<org.openrewrite.maven.tree.Dependency> kept = new ArrayList<>();
            for (org.openrewrite.maven.tree.Dependency d : requested.getDependencies()) {
                if (!CODEHAUS.equals(d.getGroupId())) {
                    kept.add(d);
                }
            }
            if (kept.size() == requested.getDependencies().size()) {
                return false;
            }
            try {
                MavenPomDownloader downloader = new MavenPomDownloader(maven.getProjectPoms(), ctx,
                        maven.getMavenSettings(), maven.getActiveProfiles());
                ResolvedPom without = resolved.withRequested(requested.withDependencies(kept)).resolve(ctx, downloader);
                Set<ResolvedDependency> visited = Collections.newSetFromMap(new IdentityHashMap<>());
                for (ResolvedDependency d : without.resolveDependencies(Scope.Runtime, downloader, ctx)) {
                    if (d.getDepth() == 0 && !CODEHAUS.equals(d.getGroupId()) &&
                        bringsJackson1(d, swappedInBuild(maven), visited)) {
                        return true;
                    }
                }
            } catch (MavenDownloadingException | MavenDownloadingExceptions e) {
                // what can't be resolved again is taken to leave Jackson 1 to the swap, as before
            }
            return false;
        }

        private static boolean packages(MavenResolutionResult maven) {
            for (org.openrewrite.maven.tree.Plugin plugin : maven.getPom().getPlugins()) {
                if ("maven-shade-plugin".equals(plugin.getArtifactId()) || "maven-assembly-plugin".equals(plugin.getArtifactId())) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The Jackson 1 artifacts each module of the build declares, by the module's {@code groupId:artifactId}.
         * The migration swaps them too, so they don't reach a module that depends on one of those modules.
         */
        private static Map<String, Set<String>> swappedInBuild(MavenResolutionResult maven) {
            Map<String, Set<String>> swapped = new HashMap<>();
            for (Pom pom : maven.getProjectPoms().values()) {
                Set<String> declared = new HashSet<>();
                for (org.openrewrite.maven.tree.Dependency d : pom.getDependencies()) {
                    if (CODEHAUS.equals(d.getGroupId())) {
                        declared.add(d.getArtifactId());
                    }
                }
                swapped.put(pom.getGroupId() + ":" + pom.getArtifactId(), declared);
            }
            return swapped;
        }

        /**
         * Whether a Jackson 1 artifact reaches the classpath through the dependency, other than one a module of the
         * build declares, which the migration swaps.
         */
        private static boolean bringsJackson1(ResolvedDependency dependency, Map<String, Set<String>> swappedInBuild,
                                              Set<ResolvedDependency> visited) {
            Set<String> swapped = swappedInBuild.getOrDefault(dependency.getGroupId() + ":" + dependency.getArtifactId(), emptySet());
            for (ResolvedDependency d : dependency.getDependencies()) {
                if (CODEHAUS.equals(d.getGroupId())) {
                    if (!swapped.contains(d.getArtifactId())) {
                        return true;
                    }
                } else if (visited.add(d) && bringsJackson1(d, swappedInBuild, visited)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The directory of the module that holds the file, the one whose POM is in the nearest directory above it,
         * or null where no POM is above it.
         */
        java.nio.file.@Nullable Path moduleOf(java.nio.file.Path file) {
            for (java.nio.file.Path directory = directoryOf(file); ; directory = directoryOf(directory)) {
                if (declaringJackson1.containsKey(directory)) {
                    return directory;
                }
                if (directory.toString().isEmpty()) {
                    return null;
                }
            }
        }

        boolean usedJackson1In(java.nio.file.Path directory) {

            if (declaringJackson1.getOrDefault(directory, false)) {
                return true;
            }
            JavaProject project = projects.get(directory);
            return project != null && usingJackson1.contains(project);
        }

        private static java.nio.file.Path directoryOf(java.nio.file.Path path) {
            java.nio.file.Path parent = path.getParent();
            return parent == null ? java.nio.file.Paths.get("") : parent;
        }
    }

    /**
     * Carries the swap of the Jackson 1 artifacts into the packaging configuration of the modules the migration
     * changes, where the artifacts are named again: the {@code maven-shade-plugin}'s {@code <artifactSet>} and
     * {@code <filters>} and its relocations of the {@code org.codehaus.jackson} package, and the
     * {@code <dependencySet>} includes and excludes of {@code maven-assembly-plugin} descriptors. Left as they were,
     * they select nothing once the dependency is swapped, and the packaged artifact ships without Jackson 2, which
     * nothing at build time catches. The includes aren't transitive, so where an included Jackson 1 artifact is
     * replaced by one that needs others that it didn't, such as {@code jackson-databind}, which needs
     * {@code jackson-core} and {@code jackson-annotations}, those are included too.
     */
    static class ChangeJackson1PackagingReferences extends ScanningRecipe<Jackson1Modules> {
        private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";

        /**
         * What a Jackson 2 artifact needs that its Jackson 1 counterpart didn't, so an include of it includes them too.
         */
        private static final Map<String, List<String>> ALSO_INCLUDED = new HashMap<>();

        static {
            ALSO_INCLUDED.put(JACKSON2_CORE + ":jackson-databind", Arrays.asList(
                    JACKSON2_CORE + ":jackson-core", JACKSON2_CORE + ":jackson-annotations"));
            ALSO_INCLUDED.put("com.fasterxml.jackson.jaxrs:jackson-jaxrs-json-provider", Arrays.asList(
                    "com.fasterxml.jackson.jaxrs:jackson-jaxrs-base", "com.fasterxml.jackson.module:jackson-module-jaxb-annotations"));
        }

        @Getter
        final String displayName = "Change Jackson 1 artifacts and packages named in shade and assembly configuration";

        @Getter
        final String description = "Changes the Jackson 1 artifacts that `maven-shade-plugin` artifact sets and filters and " +
                                   "`maven-assembly-plugin` dependency sets include or exclude, and the `org.codehaus.jackson` " +
                                   "package that shade relocations move, to their Jackson 2 counterparts, in the modules whose " +
                                   "Jackson 1 dependencies the migration changes.";

        @Override
        public Jackson1Modules getInitialValue(ExecutionContext ctx) {
            return new Jackson1Modules(true);
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getScanner(Jackson1Modules acc) {
            return acc.scanner();
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getVisitor(Jackson1Modules acc) {
            return new XmlIsoVisitor<ExecutionContext>() {
                @Override
                public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                    if (document.getRoot() == null) {
                        return document;
                    }
                    String root = document.getRoot().getName();
                    boolean pom = document.getMarkers().findFirst(MavenResolutionResult.class).isPresent();
                    if (!pom && !("assembly".equals(root) || "component".equals(root))) {
                        return document;
                    }
                    java.nio.file.Path module = acc.moduleOf(document.getSourcePath());
                    if (module == null || !acc.usedJackson1In(module)) {
                        return document;
                    }
                    getCursor().putMessage(KEEP, acc.keepingJackson1.contains(module));
                    getCursor().putMessage(GROUPS, acc.companionGroups.getOrDefault(module, emptySet()));
                    return super.visitDocument(document, ctx);
                }

                @Override
                public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                    boolean keep = Boolean.TRUE.equals(getCursor().getNearestMessage(KEEP));
                    Set<String> groups = getCursor().getNearestMessage(GROUPS, emptySet());
                    Xml.Tag t = super.visitTag(tag, ctx);
                    String parent = parentName();
                    if (("includes".equals(t.getName()) || "excludes".equals(t.getName())) &&
                        ("artifactSet".equals(parent) && inShadePlugin() || "dependencySet".equals(parent))) {
                        return changeArtifactPatterns(t, "includes".equals(t.getName()), keep, groups);
                    }
                    if ("filters".equals(t.getName()) && inShadePlugin()) {
                        return changeFilters(t, keep, groups, getCursor());
                    }
                    if ("relocations".equals(t.getName()) && keep && inShadePlugin()) {
                        return addJackson2Relocations(t, getCursor());
                    }
                    if (!keep && inRelocation() && ("pattern".equals(t.getName()) ||
                                                    "include".equals(t.getName()) || "exclude".equals(t.getName()))) {
                        String value = t.getValue().orElse("").trim();
                        String changed = jackson2Package(value);
                        return changed == null ? t : t.withValue(changed);
                    }
                    return t;
                }

                private @Nullable String parentName() {
                    Cursor parent = getCursor().getParentTreeCursor();
                    return parent.getValue() instanceof Xml.Tag ? ((Xml.Tag) parent.getValue()).getName() : null;
                }

                private boolean inShadePlugin() {
                    for (Cursor c = getCursor(); c != null; c = c.getParent()) {
                        if (c.getValue() instanceof Xml.Tag && "plugin".equals(((Xml.Tag) c.getValue()).getName())) {
                            return "maven-shade-plugin".equals(((Xml.Tag) c.getValue()).getChildValue("artifactId").orElse(null));
                        }
                    }
                    return false;
                }

                private boolean inRelocation() {
                    for (Cursor c = getCursor(); c != null; c = c.getParent()) {
                        if (c.getValue() instanceof Xml.Tag && "relocation".equals(((Xml.Tag) c.getValue()).getName())) {
                            return inShadePlugin();
                        }
                    }
                    return false;
                }
            };
        }

        private static final String KEEP = "KEEP_JACKSON1";
        private static final String GROUPS = "COMPANION_GROUPS";

        /**
         * Changes the Jackson 1 artifact patterns of an {@code <includes>} or {@code <excludes>} list to their Jackson 2
         * counterparts. Where Jackson 1 stays on the module's classpath, the Jackson 2 patterns are added beside the
         * Jackson 1 ones, which keep selecting it.
         */
        private static Xml.Tag changeArtifactPatterns(Xml.Tag list, boolean includes, boolean keep, Set<String> groups) {
            if (list.getContent() == null) {
                return list;
            }
            Set<String> present = new HashSet<>();
            for (Xml.Tag child : list.getChildren()) {
                String value = child.getValue().orElse("").trim();
                present.add(value);
                if (!keep) {
                    List<String> changed = jackson2Patterns(value, false, groups);
                    if (changed != null) {
                        present.add(changed.get(0));
                    }
                }
            }
            List<Content> content = new ArrayList<>(list.getContent().size());
            boolean changedAny = false;
            for (Content c : list.getContent()) {
                List<String> changed = c instanceof Xml.Tag ?
                        jackson2Patterns(((Xml.Tag) c).getValue().orElse("").trim(), includes, groups) : null;
                if (changed == null) {
                    content.add(c);
                    continue;
                }
                Xml.Tag child = (Xml.Tag) c;
                List<String> added = changed;
                if (keep) {
                    content.add(child);
                } else {
                    changedAny = true;
                    content.add(child.withValue(changed.get(0)));
                    added = changed.subList(1, changed.size());
                }
                for (String also : added) {
                    if (present.add(also)) {
                        changedAny = true;
                        content.add(Xml.Tag.build("<" + child.getName() + ">" + also + "</" + child.getName() + ">")
                                .withPrefix(child.getPrefix()));
                    }
                }
            }
            return changedAny ? list.withContent(content) : list;
        }

        /**
         * Changes the {@code <artifact>} of each shade {@code <filter>} of a Jackson 1 artifact to its Jackson 2
         * counterpart, with one more filter for each further counterpart, such as the companion modules' groups of a
         * pattern of the whole Jackson 1 group. Where Jackson 1 stays on the module's classpath, the filter of the
         * Jackson 1 artifact is kept and the Jackson 2 ones added after it.
         */
        private static Xml.Tag changeFilters(Xml.Tag filters, boolean keep, Set<String> groups, Cursor cursor) {
            if (filters.getContent() == null) {
                return filters;
            }
            Set<String> present = new HashSet<>();
            for (Xml.Tag filter : filters.getChildren()) {
                filter.getChildValue("artifact").ifPresent(a -> present.add(a.trim()));
            }
            List<Content> content = new ArrayList<>(filters.getContent().size());
            boolean changedAny = false;
            for (Content c : filters.getContent()) {
                List<String> changed = c instanceof Xml.Tag && "filter".equals(((Xml.Tag) c).getName()) ?
                        jackson2Patterns(((Xml.Tag) c).getChildValue("artifact").orElse("").trim(), false, groups) : null;
                if (changed == null) {
                    content.add(c);
                    continue;
                }
                Xml.Tag filter = (Xml.Tag) c;
                List<String> added = changed;
                if (keep) {
                    content.add(filter);
                } else {
                    changedAny = true;
                    content.add(filter.withChildValue("artifact", changed.get(0)));
                    added = changed.subList(1, changed.size());
                }
                for (String also : added) {
                    if (present.add(also)) {
                        changedAny = true;
                        content.add(copy(filter.withChildValue("artifact", also), cursor));
                    }
                }
            }
            return changedAny ? filters.withContent(content) : filters;
        }

        /**
         * Adds, after each shade {@code <relocation>} of a Jackson 1 package, one of its Jackson 2 counterpart to the
         * same {@code <shadedPattern>}, for a module that bundles both. Jackson 2's packages and classes don't share
         * names with Jackson 1's under the one shaded package.
         */
        private static Xml.Tag addJackson2Relocations(Xml.Tag relocations, Cursor cursor) {
            if (relocations.getContent() == null) {
                return relocations;
            }
            Set<String> present = new HashSet<>();
            for (Xml.Tag relocation : relocations.getChildren()) {
                relocation.getChildValue("pattern").ifPresent(p -> present.add(p.trim()));
            }
            List<Content> content = new ArrayList<>(relocations.getContent().size());
            boolean changedAny = false;
            for (Content c : relocations.getContent()) {
                content.add(c);
                if (!(c instanceof Xml.Tag) || !"relocation".equals(((Xml.Tag) c).getName())) {
                    continue;
                }
                Xml.Tag relocation = (Xml.Tag) c;
                String pattern = jackson2Package(relocation.getChildValue("pattern").orElse("").trim());
                if (pattern == null || !present.add(pattern)) {
                    continue;
                }
                Xml.Tag moved = (Xml.Tag) new XmlIsoVisitor<Integer>() {
                    @Override
                    public Xml.Tag visitTag(Xml.Tag tag, Integer p) {
                        Xml.Tag t = super.visitTag(tag, p);
                        if ("pattern".equals(t.getName()) || "include".equals(t.getName()) || "exclude".equals(t.getName())) {
                            String changed = jackson2Package(t.getValue().orElse("").trim());
                            return changed == null ? t : t.withValue(changed);
                        }
                        return t;
                    }
                }.visitNonNull(relocation, 0, cursor);
                changedAny = true;
                content.add(copy(moved, cursor));
            }
            return changedAny ? relocations.withContent(content) : relocations;
        }

        /**
         * A copy of the tag with its own ids, at the same indentation.
         */
        private static Xml.Tag copy(Xml.Tag tag, Cursor cursor) {
            return Xml.Tag.build(tag.withPrefix("").print(cursor)).withPrefix(tag.getPrefix());
        }

        /**
         * The Jackson 2 patterns for a Jackson 1 artifact pattern, {@code groupId[:artifactId[:type[:classifier]]]}:
         * the counterpart first, then, for an include, what the counterpart needs that the Jackson 1 artifact didn't.
         * A pattern of the whole group, or of a wildcard artifact, becomes one of the {@code com.fasterxml.jackson.core}
         * group. Null for a pattern that isn't of Jackson 1, or of a Jackson 1 artifact with no counterpart.
         */
        static @Nullable List<String> jackson2Patterns(String pattern, boolean include) {
            return jackson2Patterns(pattern, include, emptySet());
        }

        /**
         * As {@link #jackson2Patterns(String, boolean)}, where a pattern of the whole group, or of a wildcard artifact,
         * also becomes one of each of the given groups, those of the companion modules' counterparts the module
         * depends on.
         */
        static @Nullable List<String> jackson2Patterns(String pattern, boolean include, Set<String> groups) {
            String[] parts = pattern.split(":", -1);
            if (!CODEHAUS.equals(parts[0])) {
                return null;
            }
            if (parts.length == 1 || parts[1].contains("*") || parts[1].contains("?")) {
                String suffix = pattern.substring(CODEHAUS.length());
                List<String> patterns = new ArrayList<>();
                patterns.add(JACKSON2_CORE + suffix);
                for (String group : groups) {
                    patterns.add(group + suffix);
                }
                return patterns;
            }
            String suffix = pattern.substring(CODEHAUS.length() + 1 + parts[1].length());
            for (String[] artifact : ARTIFACTS) {
                if (artifact[0].equals(parts[1])) {
                    String counterpart = artifact[1] + ":" + artifact[2];
                    List<String> patterns = new ArrayList<>();
                    patterns.add(counterpart + suffix);
                    if (include) {
                        for (String also : ALSO_INCLUDED.getOrDefault(counterpart, emptyList())) {
                            patterns.add(also + suffix);
                        }
                    }
                    return patterns;
                }
            }
            return null;
        }

        /**
         * Jackson 1 subpackages whose Jackson 2 counterpart has another name, as the type migration moves them. A
         * subpackage not listed here, and a class or wildcard in the root package, moves to
         * {@code com.fasterxml.jackson.core}, where Jackson 2 keeps the streaming API.
         */
        private static final String[][] PACKAGES = {
                {"map", "databind"},
                {"node", "databind.node"},
                {"schema", "databind.jsonschema"},
                {"annotate", "annotation"},
                {"jaxrs", "jaxrs.json"},
                {"xc", "module.jaxb"},
                {"smile", "dataformat.smile"},
                {"mrbean", "module.mrbean"}
        };

        /**
         * The Jackson 2 package or class pattern for one of the {@code org.codehaus.jackson} package, in dotted or
         * slashed form, or null for any other. The package itself, alone or with a wildcard that reaches into its
         * subpackages, becomes {@code com.fasterxml.jackson}; a subpackage becomes its Jackson 2 counterpart.
         */
        static @Nullable String jackson2Package(String pattern) {
            for (String sep : new String[]{".", "/"}) {
                String codehaus = "org.codehaus.jackson".replace(".", sep);
                String fasterxml = "com.fasterxml.jackson".replace(".", sep);
                if (pattern.equals(codehaus) || pattern.equals(codehaus + sep + "**")) {
                    return fasterxml + pattern.substring(codehaus.length());
                }
                if (!pattern.startsWith(codehaus + sep)) {
                    continue;
                }
                String rest = pattern.substring(codehaus.length() + 1);
                int end = rest.indexOf(sep);
                String first = end < 0 ? rest : rest.substring(0, end);
                String tail = end < 0 ? "" : rest.substring(end);
                for (String[] pkg : PACKAGES) {
                    if (pkg[0].equals(first)) {
                        return fasterxml + sep + pkg[1].replace(".", sep) + tail;
                    }
                }
                return fasterxml + sep + "core" + sep + rest;
            }
            return null;
        }
    }

    /**
     * Removes the version from a dependency declaration of the artifact, in the {@code "group:artifact:version"} string
     * notation or in the map notation, {@code group: 'g', name: 'a', version: 'v'} in Groovy and
     * {@code group = "g", name = "a", version = "v"} in Kotlin.
     */
    private static class RemoveVersionOfGradleDependency extends JavaIsoVisitor<ExecutionContext> {
        private final String coordinates;

        RemoveVersionOfGradleDependency(String coordinates) {
            this.coordinates = coordinates;
        }

        @Override
        public J.Literal visitLiteral(J.Literal literal, ExecutionContext ctx) {
            J.Literal l = super.visitLiteral(literal, ctx);
            if (l.getValue() instanceof String && l.getValueSource() != null) {
                String value = (String) l.getValue();
                if (value.startsWith(coordinates + ":") && value.indexOf(':', coordinates.length() + 1) < 0) {
                    return l.withValue(coordinates)
                            .withValueSource(l.getValueSource().replace(value, coordinates));
                }
            }
            return l;
        }

        @Override
        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
            J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
            String group = null;
            String name = null;
            Expression version = null;
            for (Expression argument : m.getArguments()) {
                String key = mapKey(argument);
                if ("group".equals(key)) {
                    group = mapValue(argument);
                } else if ("name".equals(key)) {
                    name = mapValue(argument);
                } else if ("version".equals(key)) {
                    version = argument;
                }
            }
            if (version == null || !coordinates.equals(group + ":" + name)) {
                return m;
            }
            Expression removed = version;
            return m.withArguments(ListUtils.map(m.getArguments(), a -> a == removed ? null : a));
        }

        private static @Nullable String mapKey(Expression argument) {
            Expression key = null;
            if (argument instanceof G.MapEntry) {
                key = ((G.MapEntry) argument).getKey();
            } else if (argument instanceof J.Assignment) {
                key = ((J.Assignment) argument).getVariable();
            }
            if (key instanceof J.Literal && ((J.Literal) key).getValue() instanceof String) {
                return (String) ((J.Literal) key).getValue();
            }
            return key instanceof J.Identifier ? ((J.Identifier) key).getSimpleName() : null;
        }

        private static @Nullable String mapValue(Expression argument) {
            Expression value = argument instanceof G.MapEntry ? ((G.MapEntry) argument).getValue() :
                    argument instanceof J.Assignment ? ((J.Assignment) argument).getAssignment() : null;
            return value instanceof J.Literal && ((J.Literal) value).getValue() instanceof String ?
                    (String) ((J.Literal) value).getValue() : null;
        }
    }

    /**
     * Whether the classpath of a Maven scope holds the dependencies of another: compile holds every other scope, and
     * provided and runtime each hold test.
     */
    private static boolean holds(String broad, String narrow) {
        return broad.equals(narrow) || "compile".equals(broad) ||
               "test".equals(narrow) && ("provided".equals(broad) || "runtime".equals(broad));
    }

    /**
     * Adds the Jackson 2 artifact where the types it is for are used, and leaves alone the build files that already
     * declare it, where {@link AddDependency} would move the declared version to the newest release, and the modules
     * where an artifact that brings it is added to every source set that uses its types, where it would be added to a
     * narrower scope than that artifact brings it in, such as the test scope when only tests use it directly, and so
     * hide it from the main code. An artifact used in the main source set is available to every source set; one used
     * only in another source set, such as the tests, is available to that source set alone.
     */
    @Getter
    @EqualsAndHashCode(callSuper = false, exclude = "delegate")
    static class AddJackson2Dependency extends ScanningRecipe<AddJackson2Dependency.Accumulator> {
        private static final String MAIN = "main";

        private final String groupId;
        private final String artifactId;
        private final String version;
        private final String onlyIfUsing;
        private final List<String> notIfUsing;
        private final transient AddDependency delegate;

        AddJackson2Dependency(String groupId, String artifactId, String version, String onlyIfUsing, List<String> notIfUsing) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.version = version;
            this.onlyIfUsing = onlyIfUsing;
            this.notIfUsing = notIfUsing;
            this.delegate = addDependency(version);
        }

        private final String displayName = "Add a Jackson 2 dependency where its types are used";

        private final String description = "Adds the Jackson 2 artifact to the modules that use the types it is for and don't declare it.";

        @Override
        public String getInstanceNameSuffix() {
            return String.format("`%s:%s` if using `%s`", groupId, artifactId, onlyIfUsing);
        }

        static class Accumulator {
            AddDependency.@Nullable Accumulator delegate;

            /**
             * The source sets of each project that use the types this artifact is for.
             */
            final Map<JavaProject, Set<String>> using = new HashMap<>();

            /**
             * The source sets of each project that use the types of an artifact that brings this one.
             */
            final Map<JavaProject, Set<String>> broughtIn = new HashMap<>();

            /**
             * The Maven scope and the Gradle configuration of each project's own Jackson 1 declarations, as the build
             * files were before they changed, where they are to be kept for the Jackson 2 artifact.
             */
            final Map<JavaProject, String[]> declaredScopes = new HashMap<>();

            boolean isExcluded(JavaProject project) {
                Set<String> usedIn = using.get(project);
                Set<String> bringingIn = broughtIn.get(project);
                if (usedIn == null || bringingIn == null) {
                    return false;
                }
                if (bringingIn.contains(MAIN)) {
                    return true;
                }
                return bringingIn.containsAll(usedIn);
            }
        }

        @Override
        public Accumulator getInitialValue(ExecutionContext ctx) {
            Accumulator acc = new Accumulator();
            acc.delegate = delegate.getInitialValue(ctx);
            return acc;
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
            TreeVisitor<?, ExecutionContext> scanner = delegate.getScanner(requireNonNull(acc.delegate));
            return new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    scanner.visit(tree, ctx);
                    if (tree instanceof Xml.Document ||
                        tree instanceof SourceFile && IsBuildGradle.matches(((SourceFile) tree).getSourcePath())) {
                        SourceFile buildFile = (SourceFile) tree;
                        buildFile.getMarkers().findFirst(JavaProject.class).ifPresent(project -> {
                            String scope = declaredMavenScope(buildFile);
                            String configuration = declaredGradleConfiguration(buildFile);
                            if (scope != null || configuration != null) {
                                acc.declaredScopes.put(project, new String[]{scope, configuration});
                            }
                        });
                    }
                    if (tree instanceof JavaSourceFile) {
                        JavaProject project = tree.getMarkers().findFirst(JavaProject.class).orElse(null);
                        if (project != null) {
                            String sourceSet = tree.getMarkers().findFirst(JavaSourceSet.class)
                                    .map(JavaSourceSet::getName)
                                    .orElse(MAIN);
                            if (new UsesType<>(onlyIfUsing, true).visit(tree, ctx) != tree) {
                                acc.using.computeIfAbsent(project, p -> new HashSet<>()).add(sourceSet);
                            }
                            for (String type : notIfUsing) {
                                if (new UsesType<>(type, false).visit(tree, ctx) != tree) {
                                    acc.broughtIn.computeIfAbsent(project, p -> new HashSet<>()).add(sourceSet);
                                    break;
                                }
                            }
                        }
                    }
                    return tree;
                }
            };
        }

        @Override
        public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
            TreeVisitor<?, ExecutionContext> notExcluded = new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (tree instanceof SourceFile &&
                        !tree.getMarkers().findFirst(JavaProject.class).map(acc::isExcluded).orElse(false)) {
                        return SearchResult.found(tree);
                    }
                    return tree;
                }
            };
            Map<String, TreeVisitor<?, ExecutionContext>> byVersion = new HashMap<>();
            TreeVisitor<?, ExecutionContext> add = new TreeVisitor<Tree, ExecutionContext>() {
                @Override
                public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                    if (!(tree instanceof SourceFile)) {
                        return tree;
                    }
                    SourceFile sourceFile = (SourceFile) tree;
                    JavaProject project = sourceFile.getMarkers().findFirst(JavaProject.class).orElse(null);
                    if (project == null || isDeclaredForEverySourceSetUsing(sourceFile, acc.using.getOrDefault(project, emptySet()))) {
                        return tree;
                    }
                    String alignedVersion = alignedVersion(sourceFile, artifactId, version);
                    String[] declared = acc.declaredScopes.get(project);
                    String mavenScope = declared == null ? null : declared[0];
                    String gradleConfiguration = declared == null ? null : declared[1];
                    Tree t = byVersion.computeIfAbsent(alignedVersion + "|" + mavenScope + "|" + gradleConfiguration,
                                    v -> addDependency(alignedVersion, mavenScope, gradleConfiguration).getVisitor(requireNonNull(acc.delegate)))
                            .visit(tree, ctx);
                    if (t == tree && tree instanceof JavaSourceFile && IsBuildGradle.matches(sourceFile.getSourcePath())) {
                        // AddDependency adds nothing to a configuration whose classpaths another configuration
                        // gives the artifact, such as implementation when testImplementation declares it, though
                        // the compile classpath of the main code doesn't get it from there
                        t = addToGradleConfigurations(sourceFile, acc.using.getOrDefault(project, emptySet()),
                                alignedVersion, gradleConfiguration, ctx);
                    }
                    return t;
                }
            };
            return Preconditions.check(notExcluded, add);
        }

        private AddDependency addDependency(@Nullable String version) {
            return addDependency(version, null, null);
        }

        private AddDependency addDependency(@Nullable String version, @Nullable String scope, @Nullable String configuration) {
            return new AddDependency(groupId, artifactId, version, null, onlyIfUsing,
                    null, null, null, configuration, scope, null, null, null, true);
        }

        /**
         * Whether the build file already declares the artifact on the compile classpath of every source set that uses
         * the types it is for, where {@link AddDependency} has nothing to add, or would move the version of the
         * declaration, which a platform may decide, to the newest release. A declaration that is only on another
         * classpath, such as the tests' one when the main code uses the types, doesn't count: the artifact is added for
         * the source set that lacks it.
         */
        private boolean isDeclaredForEverySourceSetUsing(SourceFile sourceFile, Set<String> sourceSets) {
            MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
            GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
            if (maven == null && gradle == null) {
                return false;
            }
            if (sourceSets.isEmpty()) {
                // Nothing uses the types, so there is nothing to add; any declaration counts, as it did before
                return maven != null ? declaresInMaven(maven, Scope.Test) : declaresInGradle(gradle, null);
            }
            for (String sourceSet : sourceSets) {
                boolean declared = maven != null ?
                        MAIN.equals(sourceSet) ?
                                declaresInMaven(maven, Scope.Compile) || declaresInMaven(maven, Scope.Provided) :
                                declaresInMaven(maven, Scope.Test) :
                        declaresInGradle(gradle, MAIN.equals(sourceSet) ? "compileClasspath" : sourceSet + "CompileClasspath");
                if (!declared) {
                    return false;
                }
            }
            return true;
        }

        private Tree addToGradleConfigurations(SourceFile sourceFile, Set<String> sourceSets, @Nullable String version,
                                               @Nullable String declaredConfiguration, ExecutionContext ctx) {
            GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
            if (gradle == null) {
                return sourceFile;
            }
            // As AddDependency, nothing is added to a classpath that already gets the artifact, if only transitively
            List<String> configurations = new ArrayList<>();
            if (sourceSets.contains(MAIN) && !resolvesInGradle(gradle, "compileClasspath")) {
                configurations.add(declaredConfiguration != null ? declaredConfiguration : "implementation");
            } else if (!sourceSets.contains(MAIN)) {
                for (String sourceSet : sourceSets) {
                    if (!resolvesInGradle(gradle, sourceSet + "CompileClasspath")) {
                        configurations.add(declaredConfiguration != null ? declaredConfiguration : sourceSet + "Implementation");
                    }
                }
            }
            Tree t = sourceFile;
            for (String configuration : configurations) {
                if (gradle.getConfiguration(configuration) != null) {
                    t = new AddDependencyVisitor(groupId, artifactId, version, null, configuration, null, null,
                            new MavenMetadataFailures(this), AddJackson2Dependency::isTopLevel, null).visitNonNull(t, ctx);
                }
            }
            return t;
        }

        private boolean resolvesInGradle(GradleProject gradle, String classpath) {
            GradleDependencyConfiguration configuration = gradle.getConfiguration(classpath);
            return configuration == null || declaresInGradle(gradle, classpath) ||
                   configuration.findResolvedDependency(groupId, artifactId) != null;
        }

        private static boolean isTopLevel(Cursor cursor) {
            if (cursor.getValue() instanceof J.Block) {
                return cursor.getParentOrThrow().getValue() instanceof JavaSourceFile;
            }
            return cursor.getParentOrThrow().firstEnclosing(J.MethodInvocation.class) == null;
        }

        private boolean declaresInMaven(MavenResolutionResult maven, Scope scope) {
            for (ResolvedDependency d : maven.getDependencies().getOrDefault(scope, emptyList())) {
                if (d.isDirect() && groupId.equals(d.getGroupId()) && artifactId.equals(d.getArtifactId())) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Whether the classpath, or with none, any configuration, declares the artifact in itself or in a
         * configuration it extends.
         */
        private boolean declaresInGradle(GradleProject gradle, @Nullable String classpath) {
            List<GradleDependencyConfiguration> configurations;
            if (classpath == null) {
                configurations = gradle.getConfigurations();
            } else {
                GradleDependencyConfiguration configuration = gradle.getConfiguration(classpath);
                if (configuration == null) {
                    return false;
                }
                configurations = new ArrayList<>(configuration.allExtendsFrom());
                configurations.add(configuration);
            }
            for (GradleDependencyConfiguration configuration : configurations) {
                if (configuration.findRequestedDependency(groupId, artifactId) != null) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The scope of the module's own Jackson 1 declarations, where none of them is on the classpath its consumers
         * see: {@code provided}, or {@code test} when they are all in the test scope. The Jackson 2 artifact replacing
         * them belongs in that scope too, rather than in the one usage would put it in, which would make the module's
         * consumers pull it in. Null, so that usage decides, where Jackson 1 comes transitively or is declared in any
         * other scope.
         */
        private static @Nullable String declaredMavenScope(SourceFile sourceFile) {
            MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
            if (maven == null) {
                return null;
            }
            String declared = null;
            for (org.openrewrite.maven.tree.Dependency d : maven.getPom().getRequestedDependencies()) {
                if (!CODEHAUS.equals(d.getGroupId())) {
                    continue;
                }
                String scope = d.getScope() == null ? "compile" : d.getScope();
                if (!"provided".equals(scope) && !"test".equals(scope)) {
                    return null;
                }
                if (declared == null || "provided".equals(scope)) {
                    declared = scope;
                }
            }
            return declared;
        }

        /**
         * The configuration of the module's own Jackson 1 declarations, where they are all in one configuration that
         * only compiles against them, such as {@code compileOnly}, for the same reason as {@link #declaredMavenScope}.
         */
        private static @Nullable String declaredGradleConfiguration(SourceFile sourceFile) {
            GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
            if (gradle == null) {
                return null;
            }
            String declared = null;
            for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                if (configuration.isCanBeResolved()) {
                    // A classpath lists what the configurations it extends declare
                    continue;
                }
                for (org.openrewrite.maven.tree.Dependency d : configuration.getRequested()) {
                    if (!CODEHAUS.equals(d.getGroupId())) {
                        continue;
                    }
                    String name = configuration.getName();
                    if (!COMPILE_ONLY_CONFIGURATIONS.contains(name) || declared != null && !declared.equals(name)) {
                        return null;
                    }
                    declared = name;
                }
            }
            return declared;
        }

        private static final Set<String> COMPILE_ONLY_CONFIGURATIONS = new HashSet<>(Arrays.asList(
                "compileOnly", "compileOnlyApi", "testCompileOnly", "providedCompile", "provided"));

        /**
         * The version to add the artifact at: that of the Jackson 2 artifacts the build file already declares, as it is
         * written there, or the version option when it declares none. {@code jackson-annotations} doesn't share their
         * versions: since 2.20 it is versioned 2.20, 2.21 and so on, without their patch number, it has no
         * micro-patches such as 2.12.7.1, and before 2.10 it had only the first release of each minor version.
         * Null, for no version, where a Gradle build takes its Jackson 2 versions from the Jackson BOM.
         */
        static @Nullable String alignedVersion(SourceFile sourceFile, String artifactId, @Nullable String version) {
            return alignedVersion(sourceFile, artifactId, version, true);
        }

        /**
         * @param asWritten whether a Maven version is taken as the build file writes it, such as a property, or as it
         *                  resolves.
         */
        static @Nullable String alignedVersion(SourceFile sourceFile, String artifactId, @Nullable String version, boolean asWritten) {
            String aligned = alignedVersionAsDeclared(sourceFile, artifactId, version, asWritten);
            // A version below the one the migrated code needs, as written rather than through a property, which
            // UpgradeJackson2ToMinimumVersion upgrades where it is defined
            if (aligned != null && aligned.matches("\\d+(\\.\\d+)+") &&
                new Version(aligned).compareTo(new Version(MINIMUM_JACKSON_2)) < 0) {
                return MINIMUM_JACKSON_2_RELEASE;
            }
            return aligned;
        }

        private static @Nullable String alignedVersionAsDeclared(SourceFile sourceFile, String artifactId, @Nullable String version, boolean asWritten) {
            String[] others = null;
            String[] annotations = null;
            MavenResolutionResult maven = sourceFile.getMarkers().findFirst(MavenResolutionResult.class).orElse(null);
            if (maven != null) {
                for (List<ResolvedDependency> dependencies : maven.getDependencies().values()) {
                    for (ResolvedDependency d : dependencies) {
                        if (d.isDirect() && isJackson2(d.getGroupId(), d.getArtifactId()) && d.getRequested().getVersion() != null) {
                            String[] found = {asWritten ? d.getRequested().getVersion() : d.getVersion(), d.getVersion()};
                            if ("jackson-annotations".equals(d.getArtifactId())) {
                                annotations = newer(annotations, found);
                            } else {
                                others = newer(others, found);
                            }
                        }
                    }
                }
                if (others == null && annotations == null) {
                    // No direct, versioned Jackson 2 artifact: the version dependencyManagement gives jackson-core,
                    // jackson-databind or jackson-annotations, as the POM or its parent writes it (such as
                    // ${fasterxml.jackson.version}), or as an imported BOM resolves it. A module managed on its own,
                    // such as an old jackson-datatype-joda, doesn't decide the version of the Jackson 2 core
                    for (ResolvedManagedDependency managed : maven.getPom().getDependencyManagement()) {
                        if (!"com.fasterxml.jackson.core".equals(managed.getGroupId()) || managed.getVersion() == null) {
                            continue;
                        }
                        String written = managed.getRequestedBom() == null && managed.getRequested() != null &&
                                         managed.getRequested().getVersion() != null ?
                                managed.getRequested().getVersion() : managed.getVersion();
                        String[] found = {asWritten ? written : managed.getVersion(), managed.getVersion()};
                        if ("jackson-annotations".equals(managed.getArtifactId())) {
                            annotations = newer(annotations, found);
                        } else {
                            others = newer(others, found);
                        }
                    }
                }
            }
            GradleProject gradle = sourceFile.getMarkers().findFirst(GradleProject.class).orElse(null);
            if (gradle != null) {
                if (hasJacksonPlatform(gradle)) {
                    return null;
                }
                for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
                    for (org.openrewrite.maven.tree.Dependency d : configuration.getRequested()) {
                        if (isJackson2(d.getGroupId(), d.getArtifactId()) && d.getVersion() != null &&
                            d.getVersion().matches("\\d+(\\.\\d+)+")) {
                            String[] found = {d.getVersion(), d.getVersion()};
                            if ("jackson-annotations".equals(d.getArtifactId())) {
                                annotations = newer(annotations, found);
                            } else {
                                others = newer(others, found);
                            }
                        }
                    }
                }
            }
            if (!"jackson-annotations".equals(artifactId)) {
                if (others != null) {
                    return others[0];
                }
                if (annotations != null) {
                    return annotations[1].split("\\.").length == 2 ? annotations[1] + ".0" : annotations[0];
                }
                return version;
            }
            if (others == null) {
                return version;
            }
            String[] parts = others[1].split("\\.");
            try {
                int minor = parts.length < 2 ? -1 : Integer.parseInt(parts[1]);
                if (!"2".equals(parts[0]) || minor < 0) {
                    return version;
                }
                if (minor >= 20) {
                    return "2." + minor;
                }
                if (minor < 10) {
                    return "2." + minor + ".0";
                }
                return parts.length == 3 ? others[0] : parts[0] + "." + parts[1] + "." + parts[2];
            } catch (NumberFormatException e) {
                return version;
            }
        }

        /**
         * Whether the main compile classpath takes its Jackson 2 versions from the Jackson BOM, as a {@code platform} or
         * {@code enforcedPlatform}, in which case the artifact is added without a version, so that the platform
         * keeps deciding it.
         */
        private static boolean hasJacksonPlatform(GradleProject gradle) {
            GradleDependencyConfiguration classpath = gradle.getConfiguration("compileClasspath");
            if (classpath == null) {
                return false;
            }
            List<GradleDependencyConfiguration> configurations = new ArrayList<>(classpath.allExtendsFrom());
            configurations.add(classpath);
            for (GradleDependencyConfiguration configuration : configurations) {
                for (org.openrewrite.maven.tree.Dependency d : configuration.getRequested()) {
                    if ("com.fasterxml.jackson".equals(d.getGroupId()) && "jackson-bom".equals(d.getArtifactId())) {
                        return true;
                    }
                }
            }
            return false;
        }

        private static String[] newer(String @Nullable [] current, String[] found) {
            return current == null || new Version(found[1]).compareTo(new Version(current[1])) > 0 ? found : current;
        }

        private static boolean isJackson2(@Nullable String groupId, String artifactId) {
            return groupId != null && groupId.startsWith("com.fasterxml.jackson") && !artifactId.endsWith("-bom");
        }
    }
}
