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
 * {@code jackson-datatype-joda} asks for, and a build that checks its dependencies' versions fails. Whether the
 * {@code jackson-datatype-joda} works on the older joda-time isn't something the migration can tell, so it marks it.
 */
class FindJodaTimeOlderThanJacksonDatatypeJodaNeeds extends Recipe {

    @Getter
    final String displayName = "Find joda-time older than `jackson-datatype-joda` needs";

    @Getter
    final String description = "Marks a `jackson-datatype-joda` dependency where the module resolves a joda-time older " +
                               "than the one that `jackson-datatype-joda` release depends on.";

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
                if (datatype == null) {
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
                                             "check of dependency versions fails: raise joda-time to " + needed +
                                             ", or make sure this jackson-datatype-joda works with joda-time " + resolved);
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
