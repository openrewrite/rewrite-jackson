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

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenDownloadingException;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.internal.MavenPomDownloader;
import org.openrewrite.maven.tree.*;
import org.openrewrite.semver.LatestRelease;
import org.openrewrite.xml.tree.Xml;

import static java.util.Collections.emptyList;

/**
 * Where a module pins joda-time, as through its parent's management, the pin wins over the newer joda-time that
 * {@code jackson-datatype-joda} asks for. A build that checks its dependencies' versions then fails, and no
 * {@code jackson-datatype-joda} of the Jackson 2 line asks for a joda-time as old as such pins, so this marks it.
 * Builds without such a check resolve the pinned joda-time and are left alone.
 */
public class FindJodaTimeOlderThanJacksonDatatypeJodaNeeds extends Recipe {

    @Getter
    final String displayName = "Find joda-time older than `jackson-datatype-joda` needs";

    @Getter
    final String description = "Marks a `jackson-datatype-joda` dependency where the module resolves a joda-time older " +
                               "than the one that `jackson-datatype-joda` release depends on, and its build fails on " +
                               "such a conflict of dependency versions.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (!isDependencyTag("com.fasterxml.jackson.datatype", "jackson-datatype-joda")) {
                    return t;
                }
                ResolvedDependency datatype = findDependency(t);
                if (datatype == null || !failsOnDependencyVersionConflicts(getResolutionResult().getPom())) {
                    return t;
                }
                String resolved = null;
                for (ResolvedDependency jodaTime : getResolutionResult().findDependencies("joda-time", "joda-time", null)) {
                    resolved = jodaTime.getVersion();
                }
                String needed = jodaTimeOf(datatype, ctx);
                if (resolved == null || needed == null || new LatestRelease(null).compare(null, resolved, needed) >= 0) {
                    return t;
                }
                return SearchResult.found(t, "jackson-datatype-joda " + datatype.getVersion() + " depends on joda-time " +
                                             needed + ", but this module resolves joda-time " + resolved + ", which a " +
                                             "check of dependency versions in this build fails: raise joda-time to " + needed +
                                             ", or make sure this jackson-datatype-joda works with joda-time " + resolved);
            }

            /**
             * Whether the build runs a check that fails when a dependency resolves older than another asks for.
             */
            private boolean failsOnDependencyVersionConflicts(ResolvedPom pom) {
                for (Plugin plugin : pom.getPlugins()) {
                    if (plugin.getArtifactId().contains("dependency-versions-check")) {
                        if ("true".equals(plugin.getConfigurationStringValue("failBuildInCaseOfConflict"))) {
                            return true;
                        }
                    } else if ("maven-enforcer-plugin".equals(plugin.getArtifactId())) {
                        if (hasUpperBoundRule(plugin.getConfiguration())) {
                            return true;
                        }
                        for (Plugin.Execution execution : plugin.getExecutions()) {
                            if (hasUpperBoundRule(execution.getConfiguration())) {
                                return true;
                            }
                        }
                    }
                }
                return false;
            }

            private boolean hasUpperBoundRule(@Nullable JsonNode configuration) {
                return configuration != null &&
                       (configuration.findParent("requireUpperBoundDeps") != null ||
                        configuration.findParent("dependencyConvergence") != null);
            }

            /**
             * The joda-time that the POM of this {@code jackson-datatype-joda} release depends on.
             */
            private @Nullable String jodaTimeOf(ResolvedDependency datatype, ExecutionContext ctx) {
                MavenResolutionResult mrr = getResolutionResult();
                // The run's own Maven settings: with those the module recorded, the Moderne CLI has no repository to try
                MavenPomDownloader downloader = new MavenPomDownloader(mrr.getProjectPoms(), ctx);
                try {
                    ResolvedPom pom = downloader.download(datatype.getGav().asGroupArtifactVersion(), null, mrr.getPom(),
                                    mrr.getPom().getRepositories())
                            .resolve(emptyList(), downloader, mrr.getPom().getRepositories(), ctx);
                    for (Dependency dependency : pom.getRequestedDependencies()) {
                        if ("joda-time".equals(pom.getValue(dependency.getGroupId())) &&
                            "joda-time".equals(pom.getValue(dependency.getArtifactId()))) {
                            return pom.getValue(dependency.getVersion());
                        }
                    }
                } catch (MavenDownloadingException e) {
                    return null;
                }
                return null;
            }
        };
    }
}
