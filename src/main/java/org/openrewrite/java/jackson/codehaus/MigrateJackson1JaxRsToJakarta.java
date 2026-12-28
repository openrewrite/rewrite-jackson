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
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.dependencies.ChangeDependency;
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;

import java.util.*;

import static java.util.Collections.newSetFromMap;

/**
 * The Jackson 2 counterparts of Jackson 1's {@code jackson-jaxrs} and {@code jackson-xc} are built on {@code javax.ws.rs}
 * and {@code javax.xml.bind}, which a Jakarta EE 9+ or Spring Boot 3+ application doesn't have, so that, for example,
 * the {@code jackson-module-jaxb-annotations} that {@code jackson-jaxrs-json-provider} brings fails to load with
 * {@code NoClassDefFoundError: javax/xml/bind/annotation/XmlElement}. Jackson 2 has Jakarta counterparts of both.
 */
public class MigrateJackson1JaxRsToJakarta extends ScanningRecipe<MigrateJackson1JaxRsToJakarta.Accumulator> {

    /**
     * Each Jackson 1 companion artifact, its Jakarta counterpart, and the API whose namespace decides between them.
     */
    private static final String[][] DEPENDENCIES = {
            {"jackson-jaxrs", "com.fasterxml.jackson.jakarta.rs", "jackson-jakarta-rs-json-provider", "ws.rs"},
            {"jackson-xc", "com.fasterxml.jackson.module", "jackson-module-jakarta-xmlbind-annotations", "xml.bind"}
    };

    private static final String[][] TYPES = {
            {"org.codehaus.jackson.jaxrs.Annotations", "com.fasterxml.jackson.jakarta.rs.cfg.Annotations", "ws.rs"},
            {"org.codehaus.jackson.jaxrs.JacksonJaxbJsonProvider", "com.fasterxml.jackson.jakarta.rs.json.JacksonXmlBindJsonProvider", "ws.rs"},
            {"org.codehaus.jackson.jaxrs.JacksonJsonProvider", "com.fasterxml.jackson.jakarta.rs.json.JacksonJsonProvider", "ws.rs"},
            {"org.codehaus.jackson.jaxrs.JsonMappingExceptionMapper", "com.fasterxml.jackson.jakarta.rs.base.JsonMappingExceptionMapper", "ws.rs"},
            {"org.codehaus.jackson.jaxrs.JsonParseExceptionMapper", "com.fasterxml.jackson.jakarta.rs.base.JsonParseExceptionMapper", "ws.rs"},
            {"org.codehaus.jackson.jaxrs.MapperConfigurator", "com.fasterxml.jackson.jakarta.rs.json.JsonMapperConfigurator", "ws.rs"},
            {"org.codehaus.jackson.xc.DataHandlerJsonDeserializer", "com.fasterxml.jackson.module.jakarta.xmlbind.deser.DataHandlerDeserializer", "xml.bind"},
            {"org.codehaus.jackson.xc.DataHandlerJsonSerializer", "com.fasterxml.jackson.module.jakarta.xmlbind.ser.DataHandlerSerializer", "xml.bind"}
    };

    /**
     * The artifacts that hold the JAX-RS ({@code ws.rs}) or JAXB ({@code xml.bind}) API, and the major version from
     * which each holds it in the {@code jakarta} namespace, or none where it is always {@code javax}.
     */
    private static final String[][] API_ARTIFACTS = {
            {"ws.rs", "jakarta.ws.rs", "jakarta.ws.rs-api", "3"},
            {"ws.rs", "javax.ws.rs", "javax.ws.rs-api", null},
            {"ws.rs", "javax.ws.rs", "jsr311-api", null},
            {"ws.rs", "com.sun.jersey", "jersey-core", null},
            {"ws.rs", "org.jboss.resteasy", "jaxrs-api", null},
            {"ws.rs", "org.jboss.spec.javax.ws.rs", "*", null},
            {"ws.rs", "org.apache.geronimo.specs", "geronimo-jaxrs_*", null},
            {"xml.bind", "jakarta.xml.bind", "jakarta.xml.bind-api", "3"},
            {"xml.bind", "javax.xml.bind", "jaxb-api", null},
            {"xml.bind", "org.jboss.spec.javax.xml.bind", "*", null}
    };

    /**
     * Where neither API reaches the module, artifacts whose versions from these on hold the {@code jakarta} namespace
     * tell a Jakarta EE 9 or Spring Boot 3 application.
     */
    private static final String[][] JAKARTA_PLATFORM_ARTIFACTS = {
            {"jakarta.servlet", "jakarta.servlet-api", "5"},
            {"jakarta.annotation", "jakarta.annotation-api", "2"},
            {"org.springframework", "spring-core", "6"}
    };

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) JAX-RS and JAXB support to Jackson's Jakarta modules";

    @Getter
    final String description = "In a module whose JAX-RS API is on the `jakarta` namespace, replaces `org.codehaus.jackson:jackson-jaxrs` with " +
                               "`jackson-jakarta-rs-json-provider` and `jackson-xc` with " +
                               "`jackson-module-jakarta-xmlbind-annotations` where its JAXB API is, and moves their types " +
                               "there, rather than to the `javax` based counterparts that the rest of the migration " +
                               "chooses. Where the API doesn't reach the module, such as in a Spring Boot 3 " +
                               "application, decides by whether the module is on Jakarta EE 9 or Spring 6.";

    public static class Accumulator {
        final List<ChangeDependency> changes = new ArrayList<>();
        final List<ChangeDependency.Accumulator> accumulators = new ArrayList<>();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        Accumulator acc = new Accumulator();
        for (String[] dependency : DEPENDENCIES) {
            ChangeDependency change = new ChangeDependency(CodehausDependencyToFasterXML.CODEHAUS, dependency[0],
                    dependency[1], dependency[2], "2.x", null, null, null);
            acc.changes.add(change);
            acc.accumulators.add(change.getInitialValue(ctx));
        }
        return acc;
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    for (int i = 0; i < acc.changes.size(); i++) {
                        if (!isJakartaBuild((SourceFile) tree, DEPENDENCIES[i][3])) {
                            continue;
                        }
                        TreeVisitor<?, ExecutionContext> scanner = acc.changes.get(i).getScanner(acc.accumulators.get(i));
                        if (scanner.isAcceptable((SourceFile) tree, ctx)) {
                            scanner.visit(tree, ctx);
                        }
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof JavaSourceFile) {
                    Tree t = tree;
                    for (String[] type : TYPES) {
                        // Few files use these types, so look through the whole classpath only for those that do
                        Tree changed = new ChangeType(type[0], type[1], true).getVisitor().visit(t, ctx);
                        if (changed != t && onJakartaClasspath((JavaSourceFile) tree, type[2])) {
                            t = changed;
                        }
                    }
                    return t;
                }
                if (tree instanceof SourceFile) {
                    Tree t = tree;
                    for (int i = 0; i < acc.changes.size(); i++) {
                        if (!isJakartaBuild((SourceFile) tree, DEPENDENCIES[i][3])) {
                            continue;
                        }
                        TreeVisitor<?, ExecutionContext> visitor = acc.changes.get(i).getVisitor(acc.accumulators.get(i));
                        if (visitor.isAcceptable((SourceFile) t, ctx)) {
                            t = visitor.visit(t, ctx);
                        }
                    }
                    return t;
                }
                return tree;
            }
        };
    }

    /**
     * Whether the API's types on the classpath are in the {@code jakarta} namespace, or, where it has neither the
     * {@code javax} nor the {@code jakarta} ones, whether those of Jakarta EE 9 are.
     */
    private static boolean onJakartaClasspath(JavaSourceFile cu, String api) {
        Optional<JavaSourceSet> sourceSet = cu.getMarkers().findFirst(JavaSourceSet.class);
        if (!sourceSet.isPresent()) {
            return false;
        }
        boolean javax = false;
        boolean jakarta = false;
        boolean jakartaPlatform = false;
        for (JavaType.FullyQualified type : sourceSet.get().getClasspath()) {
            String name = type.getFullyQualifiedName();
            javax |= name.startsWith("javax." + api + ".");
            jakarta |= name.startsWith("jakarta." + api + ".");
            jakartaPlatform |= name.startsWith("jakarta.servlet.") || name.startsWith("jakarta.annotation.");
        }
        return !javax && (jakarta || jakartaPlatform);
    }

    private static boolean isJakartaBuild(SourceFile sourceFile, String api) {
        List<ResolvedDependency> dependencies = new ArrayList<>();
        Optional<MavenResolutionResult> mrr = sourceFile.getMarkers().findFirst(MavenResolutionResult.class);
        if (mrr.isPresent()) {
            for (List<ResolvedDependency> resolved : mrr.get().getDependencies().values()) {
                dependencies.addAll(resolved);
            }
        } else {
            Optional<GradleProject> gradleProject = sourceFile.getMarkers().findFirst(GradleProject.class);
            if (!gradleProject.isPresent()) {
                return false;
            }
            Set<ResolvedDependency> seen = newSetFromMap(new IdentityHashMap<>());
            for (GradleDependencyConfiguration configuration : gradleProject.get().getConfigurations()) {
                Deque<ResolvedDependency> queue = new ArrayDeque<>(configuration.getResolved());
                while (!queue.isEmpty()) {
                    ResolvedDependency dependency = queue.pop();
                    if (seen.add(dependency)) {
                        dependencies.add(dependency);
                        queue.addAll(dependency.getDependencies());
                    }
                }
            }
        }
        boolean javax = false;
        boolean jakarta = false;
        boolean jakartaPlatform = false;
        for (ResolvedDependency dependency : dependencies) {
            for (String[] artifact : API_ARTIFACTS) {
                if (api.equals(artifact[0]) && artifact[1].equals(dependency.getGroupId()) &&
                    StringUtils.matchesGlob(dependency.getArtifactId(), artifact[2])) {
                    if (artifact[3] != null && atLeast(dependency.getVersion(), artifact[3])) {
                        jakarta = true;
                    } else {
                        javax = true;
                    }
                }
            }
            for (String[] artifact : JAKARTA_PLATFORM_ARTIFACTS) {
                if (artifact[0].equals(dependency.getGroupId()) && artifact[1].equals(dependency.getArtifactId()) &&
                    atLeast(dependency.getVersion(), artifact[2])) {
                    jakartaPlatform = true;
                }
            }
        }
        return !javax && (jakarta || jakartaPlatform);
    }

    private static boolean atLeast(String version, String major) {
        try {
            return Integer.parseInt(version.split("[.-]", 2)[0]) >= Integer.parseInt(major);
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
