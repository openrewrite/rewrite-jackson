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
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.trait.GradleDependency;
import org.openrewrite.groovy.tree.G;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.Pom;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.xml.tree.Xml;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static java.util.Collections.emptySet;

/**
 * Libraries that serialize the application's objects with Jackson 1 at runtime keep doing so after the migration, and
 * read only the Jackson 1 annotations, which the migration replaces with Jackson 2 ones.
 */
public class FindLibrariesThatStillSerializeWithJackson1 extends Recipe {

    private static final String SERIALIZES = "Serializes with Jackson 1, so it ignores the Jackson 2 annotations the " +
                                             "migration moves the code to: ";

    @Getter
    final String displayName = "Find libraries that still serialize with Jackson Codehaus (legacy)";

    @Getter
    final String description = "Marks the dependencies on libraries that serialize the application's objects with " +
                               "Jackson 1, such as RESTEasy's `resteasy-jackson-provider`, Jersey 1's `jersey-json`, " +
                               "Spring HATEOAS before 0.4 and Dubbo's REST protocol. They ignore the Jackson 2 " +
                               "annotations that the migration moves the code to, so, for example, a " +
                               "`@JsonIgnoreProperties` or `@JsonTypeInfo` no longer applies, until they are replaced " +
                               "with their Jackson 2 counterparts.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        TreeVisitor<?, ExecutionContext> maven = new MavenIsoVisitor<ExecutionContext>() {
                    @Override
                    public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                        Xml.Tag t = super.visitTag(tag, ctx);
                        if (isDependencyTag()) {
                            ResolvedDependency dependency = findDependency(t);
                            Set<String> modules = new HashSet<>();
                            for (Pom pom : getResolutionResult().getProjectPoms().values()) {
                                modules.add(pom.getGroupId() + ":" + pom.getArtifactId());
                            }
                            String message = dependency == null ? null : message(dependency, modules);
                            if (message != null) {
                                return SearchResult.found(t, message);
                            }
                        }
                        return t;
                    }
                };
        TreeVisitor<?, ExecutionContext> gradle = new GradleDependency.Matcher().asVisitor((dependency, ctx) -> {
            String message = message(dependency.getResolvedDependency(), emptySet());
            return message == null ? dependency.getTree() : SearchResult.found(dependency.getTree(), message);
        });
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    if (maven.isAcceptable((SourceFile) tree, ctx)) {
                        return maven.visit(tree, ctx);
                    }
                    if (tree instanceof G.CompilationUnit) {
                        return gradle.visit(tree, ctx);
                    }
                }
                return tree;
            }
        };
    }

    /**
     * @param modules The {@code groupId:artifactId} of each module of the build. Dubbo's own modules that depend on its
     *                REST protocol are left alone, as the protocol's own dependency on RESTEasy's provider is marked.
     */
    private static @Nullable String message(ResolvedDependency dependency, Set<String> modules) {
        String message = message(dependency.getGroupId(), dependency.getArtifactId(), dependency.getVersion());
        if (message == null) {
            message = dubboRestMessage(dependency, modules);
        }
        if (message != null) {
            return message;
        }
        // Spring Data REST serializes the application's entities through the Spring HATEOAS it brings in, and
        // Dubbo's REST protocol the application's services through RESTEasy's Jackson 1 provider, where libraries
        // such as Hadoop bring in Jersey 1's or RESTEasy's Jackson 1 support for their own use.
        List<ResolvedDependency> brought = new ArrayList<>();
        brought.add(dependency.findDependency("org.springframework.hateoas", "spring-hateoas"));
        brought.add(dependency.findDependency("org.apache.dubbo", "dubbo-rpc-rest"));
        brought.add(dependency.findDependency("com.alibaba", "dubbo-rpc-rest"));
        for (ResolvedDependency library : brought) {
            if (library == null) {
                continue;
            }
            message = message(library.getGroupId(), library.getArtifactId(), library.getVersion());
            if (message == null) {
                message = dubboRestMessage(library, modules);
            }
            if (message != null) {
                return "Brings in " + library.getGroupId() + ":" + library.getArtifactId() + ":" + library.getVersion() +
                       ", which s" + message.substring(1);
            }
        }
        return null;
    }

    private static @Nullable String dubboRestMessage(ResolvedDependency dependency, Set<String> modules) {
        if ("dubbo-rpc-rest".equals(dependency.getArtifactId()) &&
            !modules.contains(dependency.getGroupId() + ":" + dependency.getArtifactId()) &&
            dependency.findDependency("org.jboss.resteasy", "resteasy-jackson-provider") != null) {
            return SERIALIZES + "Dubbo's REST protocol, through RESTEasy's Jackson provider; replace that with " +
                   "resteasy-jackson2-provider";
        }
        return null;
    }

    private static @Nullable String message(@Nullable String groupId, String artifactId, @Nullable String version) {
        String library;
        if ("org.jboss.resteasy".equals(groupId) && "resteasy-jackson-provider".equals(artifactId)) {
            library = "RESTEasy's Jackson provider; replace it with resteasy-jackson2-provider";
        } else if ("com.sun.jersey".equals(groupId) && "jersey-json".equals(artifactId)) {
            library = "Jersey 1's JSON support; register Jackson 2's JacksonJsonProvider from jackson-jaxrs-json-provider instead";
        } else if ("org.springframework.hateoas".equals(groupId) && "spring-hateoas".equals(artifactId) &&
                   version != null && version.startsWith("0.") && minor(version) < 4) {
            library = "Spring HATEOAS before 0.4; upgrade it to a version built on Jackson 2";
        } else {
            return null;
        }
        return SERIALIZES + library;
    }

    private static int minor(String version) {
        String[] parts = version.split("[.-]");
        try {
            return parts.length > 1 ? Integer.parseInt(parts[1]) : Integer.MAX_VALUE;
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }
}
