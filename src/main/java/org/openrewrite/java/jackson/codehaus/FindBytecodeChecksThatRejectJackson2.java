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
import org.openrewrite.*;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.Plugin;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedPom;
import org.openrewrite.semver.LatestRelease;
import org.openrewrite.xml.tree.Xml;

import java.util.HashSet;
import java.util.Set;

/**
 * Jackson 2 is Java 8 bytecode from 2.13 on ({@code jackson-core} from 2.14, {@code jackson-annotations} from 2.20),
 * which the extra enforcer rule {@code enforceBytecodeVersion} rejects where a build caps its dependencies below Java 8,
 * as the parents of Jenkins plugins do with {@code java.level} 7. Raising that cap raises what the build runs on, so it
 * is marked rather than changed.
 */
class FindBytecodeChecksThatRejectJackson2 extends Recipe {

    private static final int JAVA_8 = 8;

    @Getter
    final String displayName = "Find bytecode checks that reject Jackson 2's Java 8 classes";

    @Getter
    final String description = "Marks the Jackson 2 dependencies of a Maven module that are Java 8 bytecode, where the " +
                               "enforcer's `enforceBytecodeVersion` rule allows only older bytecode.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Nullable
            Check check;

            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                check = Check.of(getResolutionResult().getPom());
                return check == null ? document : super.visitDocument(document, ctx);
            }

            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (check == null || !"dependency".equals(t.getName()) || !inDependencies() ||
                    !t.getChildValue("groupId").map(g -> g.startsWith("com.fasterxml.jackson")).orElse(false) ||
                    check.ignoredScopes.contains(t.getChildValue("scope").orElse("compile"))) {
                    return t;
                }
                ResolvedDependency dependency = findDependency(t);
                if (dependency == null || !isJava8(dependency.getArtifactId(), dependency.getVersion())) {
                    return t;
                }
                return SearchResult.found(t, check.message());
            }

            /**
             * Whether the tag is among the dependencies of the project or a profile, not those of a plugin or the
             * dependency management.
             */
            private boolean inDependencies() {
                Cursor dependencies = getCursor().getParentTreeCursor();
                if (!(dependencies.getValue() instanceof Xml.Tag) ||
                    !"dependencies".equals(((Xml.Tag) dependencies.getValue()).getName())) {
                    return false;
                }
                Object owner = dependencies.getParentTreeCursor().getValue();
                return owner instanceof Xml.Tag &&
                       ("project".equals(((Xml.Tag) owner).getName()) || "profile".equals(((Xml.Tag) owner).getName()));
            }
        };
    }

    private static boolean isJava8(String artifactId, String version) {
        String java8Since = "jackson-core".equals(artifactId) ? "2.14" :
                "jackson-annotations".equals(artifactId) ? "2.20" : "2.13";
        return new LatestRelease(null).compare(null, version, java8Since) >= 0;
    }

    private static class Check {
        final String allowed;
        final Set<String> ignoredScopes = new HashSet<>();

        Check(String allowed) {
            this.allowed = allowed;
        }

        String message() {
            return "This version of Jackson is Java 8 bytecode, but the build's `enforceBytecodeVersion` rule allows " +
                   "at most " + allowed + ". Raise the build to Java 8, or exclude Jackson 2 from the rule.";
        }

        /**
         * The {@code enforceBytecodeVersion} rule of the module's enforcer where it allows only bytecode older than
         * Java 8, or null.
         */
        static @Nullable Check of(ResolvedPom pom) {
            if ("true".equals(pom.getValue("${enforcer.skip}"))) {
                return null;
            }
            for (Plugin plugin : pom.getPlugins()) {
                if (!"maven-enforcer-plugin".equals(plugin.getArtifactId()) || skips(pom, plugin.getConfiguration())) {
                    continue;
                }
                Check check = of(pom, plugin.getConfiguration());
                if (check != null) {
                    return check;
                }
                for (Plugin.Execution execution : plugin.getExecutions()) {
                    if (!skips(pom, execution.getConfiguration()) && (check = of(pom, execution.getConfiguration())) != null) {
                        return check;
                    }
                }
            }
            return null;
        }

        private static boolean skips(ResolvedPom pom, @Nullable JsonNode configuration) {
            return configuration != null && configuration.has("skip") &&
                   "true".equals(pom.getValue(configuration.get("skip").asText()));
        }

        private static @Nullable Check of(ResolvedPom pom, @Nullable JsonNode configuration) {
            JsonNode rule = configuration == null ? null : configuration.findValue("enforceBytecodeVersion");
            if (rule == null) {
                return null;
            }
            String allowed = null;
            if (rule.has("maxJdkVersion")) {
                String jdk = pom.getValue(rule.get("maxJdkVersion").asText());
                Integer major = jdk == null ? null : parse(jdk.startsWith("1.") ? jdk.substring(2) : jdk);
                allowed = major != null && major < JAVA_8 ? "Java " + major : null;
            } else if (rule.has("maxJavaMajorVersionNumber")) {
                String classVersion = pom.getValue(rule.get("maxJavaMajorVersionNumber").asText());
                Integer major = classVersion == null ? null : parse(classVersion);
                allowed = major != null && major < 44 + JAVA_8 ? "class file version " + major : null;
            }
            if (allowed == null) {
                return null;
            }
            Check check = new Check(allowed);
            for (JsonNode scope : rule.findValues("ignoredScope")) {
                if (scope.isArray()) {
                    scope.forEach(s -> check.ignoredScopes.add(s.asText()));
                } else {
                    check.ignoredScopes.add(scope.asText());
                }
            }
            return check;
        }

        private static @Nullable Integer parse(String number) {
            try {
                return Integer.parseInt(number.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }
}
