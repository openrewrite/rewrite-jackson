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
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.Plugin;
import org.openrewrite.semver.LatestRelease;
import org.openrewrite.xml.tree.Xml;

/**
 * The {@code maven-plugin-plugin} reads the classes of a plugin's dependencies with ASM, and releases before 3.8.2
 * bundle an ASM that fails on the Java 21 classes in the multi-release jars of the newest Jackson 2. Upgrading it across
 * that many releases can change the plugin descriptor, so it is marked rather than upgraded.
 */
class FindPluginToolsThatCantReadJackson2 extends ScanningRecipe<MigratedJackson2Versions> {

    private static final String READS_JAVA_21 = "3.8.2";

    @Getter
    final String displayName = "Find `maven-plugin-plugin` releases that can't read the newest Jackson 2";

    @Getter
    final String description = "Marks a `maven-plugin-plugin` older than 3.8.2 in a Maven plugin module that moves to " +
                               "the newest Jackson 2, whose Java 21 classes its ASM can't read.";

    @Override
    public MigratedJackson2Versions getInitialValue(ExecutionContext ctx) {
        return new MigratedJackson2Versions();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(MigratedJackson2Versions jackson2) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    jackson2.scan((SourceFile) tree);
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(MigratedJackson2Versions jackson2) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                // It reads the dependencies' classes only to build the descriptor of a plugin
                if (!"maven-plugin".equals(getResolutionResult().getPom().getPackaging()) ||
                    !MigratedJackson2Versions.NEWEST.equals(jackson2.databindOf(document.getSourcePath()))) {
                    return document;
                }
                return super.visitDocument(document, ctx);
            }

            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (!isPluginTag("org.apache.maven.plugins", "maven-plugin-plugin")) {
                    return t;
                }
                String version = t.getChildValue("version").orElseGet(() -> {
                    Plugin managed = findManagedPlugin(t);
                    return managed == null ? null : managed.getVersion();
                });
                version = version == null ? null : getResolutionResult().getPom().getValue(version);
                if (version == null || new LatestRelease(null).compare(null, version, READS_JAVA_21) >= 0) {
                    return t;
                }
                return SearchResult.found(t, "`maven-plugin-plugin` " + version + " can't read the Java 21 classes in " +
                                             "the newest Jackson 2, which fails the build. Upgrade it to " +
                                             READS_JAVA_21 + " or newer.");
            }
        };
    }
}
