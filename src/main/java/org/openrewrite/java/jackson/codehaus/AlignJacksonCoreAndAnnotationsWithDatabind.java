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
import org.openrewrite.maven.AddDependencyVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedManagedDependency;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.maven.tree.Version;
import org.openrewrite.xml.tree.Xml;

import java.util.*;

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
class AlignJacksonCoreAndAnnotationsWithDatabind extends ScanningRecipe<Jackson1Modules> {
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
                        d = (Xml.Document) new AddDependencyVisitor(CORE, artifactId, aligned, null,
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
