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
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.dependencies.ChangeDependency;
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;

import java.util.*;

/**
 * The Jackson 2 counterparts of Jackson 1's {@code jackson-jaxrs} and {@code jackson-xc} are built on {@code javax.ws.rs}
 * and {@code javax.xml.bind}, which a Jakarta EE 9+ or Spring Boot 3+ application doesn't have, so that, for example,
 * the {@code jackson-module-jaxb-annotations} that {@code jackson-jaxrs-json-provider} brings fails to load with
 * {@code NoClassDefFoundError: javax/xml/bind/annotation/XmlElement}. Jackson 2 has Jakarta counterparts of both.
 */
public class MigrateJackson1JaxRsToJakarta extends ScanningRecipe<MigrateJackson1JaxRsToJakarta.Accumulator> {

    private static final String[][] DEPENDENCIES = {
            {"jackson-jaxrs", "com.fasterxml.jackson.jakarta.rs", "jackson-jakarta-rs-json-provider"},
            {"jackson-xc", "com.fasterxml.jackson.module", "jackson-module-jakarta-xmlbind-annotations"}
    };

    private static final String[][] TYPES = {
            {"org.codehaus.jackson.jaxrs.Annotations", "com.fasterxml.jackson.jakarta.rs.cfg.Annotations"},
            {"org.codehaus.jackson.jaxrs.JacksonJaxbJsonProvider", "com.fasterxml.jackson.jakarta.rs.json.JacksonXmlBindJsonProvider"},
            {"org.codehaus.jackson.jaxrs.JacksonJsonProvider", "com.fasterxml.jackson.jakarta.rs.json.JacksonJsonProvider"},
            {"org.codehaus.jackson.jaxrs.JsonMappingExceptionMapper", "com.fasterxml.jackson.jakarta.rs.base.JsonMappingExceptionMapper"},
            {"org.codehaus.jackson.jaxrs.JsonParseExceptionMapper", "com.fasterxml.jackson.jakarta.rs.base.JsonParseExceptionMapper"},
            {"org.codehaus.jackson.jaxrs.MapperConfigurator", "com.fasterxml.jackson.jakarta.rs.json.JsonMapperConfigurator"},
            {"org.codehaus.jackson.xc.DataHandlerJsonDeserializer", "com.fasterxml.jackson.module.jakarta.xmlbind.deser.DataHandlerDeserializer"},
            {"org.codehaus.jackson.xc.DataHandlerJsonSerializer", "com.fasterxml.jackson.module.jakarta.xmlbind.ser.DataHandlerSerializer"}
    };

    /**
     * Artifacts whose versions from these on hold the {@code jakarta} namespace.
     */
    private static final String[][] JAKARTA_ARTIFACTS = {
            {"jakarta.ws.rs", "jakarta.ws.rs-api", "3"},
            {"jakarta.xml.bind", "jakarta.xml.bind-api", "3"},
            {"jakarta.servlet", "jakarta.servlet-api", "5"},
            {"jakarta.annotation", "jakarta.annotation-api", "2"},
            {"org.springframework", "spring-core", "6"}
    };

    @Getter
    final String displayName = "Migrate Jackson Codehaus (legacy) JAX-RS and JAXB support to Jackson's Jakarta modules";

    @Getter
    final String description = "In a module on the `jakarta` namespace, such as a Jakarta EE 9 or Spring Boot 3 " +
                               "application, replaces `org.codehaus.jackson:jackson-jaxrs` with " +
                               "`jackson-jakarta-rs-json-provider` and `jackson-xc` with " +
                               "`jackson-module-jakarta-xmlbind-annotations`, and moves their types there, rather than " +
                               "to the `javax` based counterparts that the rest of the migration chooses.";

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
                if (tree instanceof SourceFile && isJakartaBuild((SourceFile) tree)) {
                    for (int i = 0; i < acc.changes.size(); i++) {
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
                if (tree instanceof JavaSourceFile && onJakartaClasspath((JavaSourceFile) tree)) {
                    Tree t = tree;
                    for (String[] type : TYPES) {
                        t = new ChangeType(type[0], type[1], true).getVisitor().visit(t, ctx);
                    }
                    return t;
                }
                if (tree instanceof SourceFile && isJakartaBuild((SourceFile) tree)) {
                    Tree t = tree;
                    for (int i = 0; i < acc.changes.size(); i++) {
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

    private static boolean onJakartaClasspath(JavaSourceFile cu) {
        Optional<JavaSourceSet> sourceSet = cu.getMarkers().findFirst(JavaSourceSet.class);
        if (!sourceSet.isPresent()) {
            return false;
        }
        for (JavaType.FullyQualified type : sourceSet.get().getClasspath()) {
            String name = type.getFullyQualifiedName();
            if (name.startsWith("jakarta.ws.rs.") || name.startsWith("jakarta.servlet.") ||
                name.startsWith("jakarta.xml.bind.") || name.startsWith("jakarta.annotation.")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJakartaBuild(SourceFile sourceFile) {
        Optional<MavenResolutionResult> mrr = sourceFile.getMarkers().findFirst(MavenResolutionResult.class);
        if (mrr.isPresent()) {
            for (List<ResolvedDependency> dependencies : mrr.get().getDependencies().values()) {
                for (ResolvedDependency dependency : dependencies) {
                    if (isJakarta(dependency)) {
                        return true;
                    }
                }
            }
            return false;
        }
        Optional<GradleProject> gradleProject = sourceFile.getMarkers().findFirst(GradleProject.class);
        if (gradleProject.isPresent()) {
            Set<ResolvedDependency> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (GradleDependencyConfiguration configuration : gradleProject.get().getConfigurations()) {
                Deque<ResolvedDependency> queue = new ArrayDeque<>(configuration.getResolved());
                while (!queue.isEmpty()) {
                    ResolvedDependency dependency = queue.pop();
                    if (!seen.add(dependency)) {
                        continue;
                    }
                    if (isJakarta(dependency)) {
                        return true;
                    }
                    queue.addAll(dependency.getDependencies());
                }
            }
        }
        return false;
    }

    private static boolean isJakarta(ResolvedDependency dependency) {
        for (String[] artifact : JAKARTA_ARTIFACTS) {
            if (artifact[0].equals(dependency.getGroupId()) && artifact[1].equals(dependency.getArtifactId())) {
                String major = dependency.getVersion().split("[.-]", 2)[0];
                try {
                    return Integer.parseInt(major) >= Integer.parseInt(artifact[2]);
                } catch (NumberFormatException e) {
                    return false;
                }
            }
        }
        return false;
    }
}
