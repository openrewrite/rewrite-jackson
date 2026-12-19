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
import org.openrewrite.TreeVisitor;
import org.openrewrite.maven.AddManagedDependencyVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static java.util.Collections.emptyList;

/**
 * Maven takes the first of two versions of a dependency that are equally near. Where a dependency declared before
 * the swapped Jackson 1 artifact brings an older {@code jackson-core}, such as Elasticsearch 2.4, that one wins over
 * the {@code jackson-core} of the swapped {@code jackson-databind}, which then doesn't compile or run against it.
 * Gradle takes the newest version, so it doesn't need this.
 */
public class AlignJacksonCoreWithSwappedJackson2 extends ScanningRecipe<Set<Path>> {

    private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";

    @Getter
    final String displayName = "Align `jackson-core` with the Jackson 2 that replaces declared Jackson Codehaus (legacy)";

    @Getter
    final String description = "Runs after `CodehausDependencyToFasterXML`. In a Maven module that declared Jackson 1 " +
                               "and no Jackson 2, where another dependency brings an older `jackson-core` that Maven " +
                               "takes over the one of the swapped `jackson-databind`, manages `jackson-core` at the " +
                               "version of that `jackson-databind`, as Gradle would resolve it.";

    @Override
    public Set<Path> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<Path> swapped) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                boolean jackson1 = false;
                boolean jackson2 = false;
                for (ResolvedDependency dependency : getResolutionResult().getDependencies().getOrDefault(Scope.Test, emptyList())) {
                    if (dependency.isDirect()) {
                        jackson1 |= CodehausDependencyToFasterXML.CODEHAUS.equals(dependency.getGroupId());
                        jackson2 |= dependency.getGroupId().startsWith("com.fasterxml.jackson");
                    }
                }
                if (jackson1 && !jackson2) {
                    swapped.add(document.getSourcePath());
                }
                return document;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<Path> swapped) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                if (!swapped.contains(document.getSourcePath())) {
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
