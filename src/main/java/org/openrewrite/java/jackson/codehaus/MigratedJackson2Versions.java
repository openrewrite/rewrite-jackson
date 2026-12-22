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

import org.jspecify.annotations.Nullable;
import org.openrewrite.SourceFile;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.GroupArtifact;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

import static org.openrewrite.java.jackson.codehaus.AlignJackson2AcrossMigratedModules.olderMinor;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;

/**
 * The {@code jackson-databind} each Maven module and Gradle project ends up with once {@link
 * CodehausDependencyToFasterXML} has run, worked out from the build as it was before. The recipes whose result depends
 * on it each scan into one of these, so that they agree.
 */
class MigratedJackson2Versions {

    /**
     * Stands for the version the migration gives the modules that move to the newest Jackson 2.
     */
    static final String NEWEST = "newest";

    private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";
    private static final String DATABIND = "jackson-databind";
    private static final String MINIMUM = "2.6.7";

    private static class Module {
        boolean gradle;
        @Nullable GroupArtifact id;
        @Nullable String managedDatabind;
        boolean springManaged;
        boolean declaresJackson1;
        boolean declaresOptionalJackson1;
        boolean declaresMapper;
        boolean reachesJackson1;
        @Nullable String declaredDatabind;
        @Nullable String reachedDatabind;
        final Set<GroupArtifact> mainDependencies = new HashSet<>();
    }

    private final Map<Path, Module> modules = new HashMap<>();
    private final Set<Path> jackson1Sources = new HashSet<>();
    private final Map<Path, @Nullable String> decided = new HashMap<>();

    void scan(SourceFile source) {
        if (source instanceof JavaSourceFile) {
            for (JavaType type : ((JavaSourceFile) source).getTypesInUse().getTypesInUse()) {
                if (type instanceof JavaType.FullyQualified &&
                    ((JavaType.FullyQualified) type).getFullyQualifiedName().startsWith(CODEHAUS + ".")) {
                    jackson1Sources.add(source.getSourcePath());
                    break;
                }
            }
            return;
        }
        Path dir = source.getSourcePath().getParent() == null ? Paths.get("") : source.getSourcePath().getParent();
        // A directory with two build files, such as a pom.xml beside a build.gradle, counts the first one scanned
        if (modules.containsKey(dir)) {
            return;
        }
        if (source instanceof Xml.Document) {
            source.getMarkers().findFirst(MavenResolutionResult.class).ifPresent(mrr -> modules.put(dir, maven(mrr)));
        } else if (source.getSourcePath().getFileName().toString().startsWith("build.gradle")) {
            source.getMarkers().findFirst(GradleProject.class).ifPresent(gradle -> modules.put(dir, gradle(gradle)));
        }
    }

    private static Module maven(MavenResolutionResult mrr) {
        Module m = new Module();
        m.id = new GroupArtifact(mrr.getPom().getGroupId(), mrr.getPom().getArtifactId());
        m.managedDatabind = mrr.getPom().getManagedVersion(JACKSON2_CORE, DATABIND, null, null);
        for (Map.Entry<Scope, List<ResolvedDependency>> scope : mrr.getDependencies().entrySet()) {
            for (ResolvedDependency dependency : scope.getValue()) {
                boolean jackson1 = CODEHAUS.equals(dependency.getGroupId());
                boolean databind = isDatabind(dependency);
                m.reachesJackson1 |= jackson1;
                if (databind && (m.reachedDatabind == null || olderMinor(dependency.getVersion(), m.reachedDatabind))) {
                    m.reachedDatabind = dependency.getVersion();
                }
                if (dependency.isDirect()) {
                    m.declaresJackson1 |= jackson1;
                    m.declaresOptionalJackson1 |= jackson1 && "true".equals(dependency.getRequested().getOptional());
                    m.declaresMapper |= jackson1 && dependency.getArtifactId().startsWith("jackson-mapper-");
                    if (databind) {
                        m.declaredDatabind = dependency.getVersion();
                    }
                }
                // A module that reaches another only on its test classpath keeps its own Jackson 2 for its main code
                if (scope.getKey() != Scope.Test) {
                    m.mainDependencies.add(new GroupArtifact(dependency.getGroupId(), dependency.getArtifactId()));
                }
            }
        }
        return m;
    }

    private static Module gradle(GradleProject gradle) {
        Module m = new Module();
        m.gradle = true;
        m.id = new GroupArtifact(gradle.getGroup(), gradle.getName());
        m.springManaged = LeaveJackson2VersionsToSpringDependencyManagement.appliesSpringDependencyManagement(gradle);
        for (GradleDependencyConfiguration configuration : gradle.getConfigurations()) {
            for (Dependency requested : configuration.getRequested()) {
                if (CODEHAUS.equals(requested.getGroupId())) {
                    m.declaresJackson1 = true;
                    m.declaresMapper |= requested.getArtifactId().startsWith("jackson-mapper-");
                }
            }
            boolean main = !configuration.getName().toLowerCase().startsWith("test");
            for (ResolvedDependency resolved : configuration.getResolved()) {
                collect(m, resolved, main, new HashSet<>());
            }
        }
        return m;
    }

    private static void collect(Module m, ResolvedDependency dependency, boolean main, Set<ResolvedDependency> seen) {
        if (!seen.add(dependency)) {
            return;
        }
        m.reachesJackson1 |= CODEHAUS.equals(dependency.getGroupId());
        if (isDatabind(dependency) && (m.reachedDatabind == null || olderMinor(dependency.getVersion(), m.reachedDatabind))) {
            m.reachedDatabind = dependency.getVersion();
        }
        if (main) {
            m.mainDependencies.add(new GroupArtifact(dependency.getGroupId(), dependency.getArtifactId()));
        }
        for (ResolvedDependency child : dependency.getDependencies()) {
            collect(m, child, main, seen);
        }
    }

    private static boolean isDatabind(ResolvedDependency dependency) {
        return JACKSON2_CORE.equals(dependency.getGroupId()) && DATABIND.equals(dependency.getArtifactId());
    }

    /**
     * The {@code jackson-databind} that the module holding this source file, or this build file, ends up with:
     * {@link #NEWEST}, a version, or {@code null} where the migration gives it none.
     */
    @Nullable
    String databindOf(Path sourcePath) {
        Path dir = moduleDirOf(sourcePath);
        if (dir == null) {
            return NEWEST;
        }
        if (!decided.containsKey(dir)) {
            decided.put(dir, decide(dir, modules.get(dir), true));
        }
        return decided.get(dir);
    }

    /**
     * Whether a Maven module depends on another module of the build that moves to the newest Jackson 2, outside its
     * tests, with no {@code jackson-databind} managed for it, so that Maven's nearest wins would mix the two.
     */
    boolean dependsOnModuleMovingToNewest(Path pom) {
        Path dir = moduleDirOf(pom);
        Module m = dir == null ? null : modules.get(dir);
        return m != null && !m.gradle && m.managedDatabind == null && dependsOnModuleMovingToNewest(m);
    }

    /**
     * The {@code jackson-databind} of the module itself, or with {@code itself} false the one it brings the modules
     * that depend on it, leaving out what it gets from other modules of the build in turn.
     */
    private @Nullable String decide(Path dir, Module m, boolean itself) {
        // WithoutOptionalJackson1 leaves such a module as it is
        if (m.declaresOptionalJackson1) {
            return m.declaredDatabind != null ? m.declaredDatabind : m.reachedDatabind;
        }
        if (m.gradle ? m.springManaged && m.reachedDatabind != null : m.managedDatabind != null) {
            return m.gradle ? m.reachedDatabind : m.declaredDatabind != null ? m.declaredDatabind : m.managedDatabind;
        }
        // A swapped artifact other than jackson-databind leaves the jackson-databind declared beside it, or one that
        // reaches the module some other way, though the modules that depend on this one still get the newest Jackson 2
        // the swapped artifact brings
        if (m.declaresJackson1 && (m.gradle || m.declaresMapper || m.declaredDatabind == null && m.reachedDatabind == null || !itself)) {
            return NEWEST;
        }
        if (itself && dependsOnModuleMovingToNewest(m)) {
            return NEWEST;
        }
        String databind = m.declaredDatabind != null ? m.declaredDatabind : m.reachedDatabind;
        if (databind != null) {
            return m.reachesJackson1 && olderMinor(databind, "2.6") ? MINIMUM : databind;
        }
        return m.reachesJackson1 && hasJackson1Sources(dir) ? NEWEST : null;
    }

    private boolean dependsOnModuleMovingToNewest(Module m) {
        for (Map.Entry<Path, Module> other : modules.entrySet()) {
            Module o = other.getValue();
            if (o != m && o.id != null && !o.id.equals(m.id) && m.mainDependencies.contains(o.id) &&
                NEWEST.equals(decide(other.getKey(), o, false))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasJackson1Sources(Path dir) {
        for (Path source : jackson1Sources) {
            if (dir.equals(moduleDirOf(source))) {
                return true;
            }
        }
        return false;
    }

    private @Nullable Path moduleDirOf(Path sourcePath) {
        Path module = null;
        int depth = -1;
        for (Path dir : modules.keySet()) {
            boolean root = dir.toString().isEmpty();
            int dirDepth = root ? 0 : dir.getNameCount();
            if ((root || sourcePath.startsWith(dir)) && dirDepth > depth) {
                module = dir;
                depth = dirDepth;
            }
        }
        return module;
    }
}
