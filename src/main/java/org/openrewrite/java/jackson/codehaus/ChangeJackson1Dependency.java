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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.gradle.IsBuildGradle;
import org.openrewrite.java.dependencies.ChangeDependency;

import java.util.*;

import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;

/**
 * Changes a Jackson 1 dependency to its Jackson 2 counterpart, at the version of the Jackson 2 artifacts the build
 * file already declares, so that the swapped artifact, such as {@code jackson-jaxrs-json-provider}, resolves against
 * the {@code jackson-core} and {@code jackson-databind} it was built with, or with no version where a Maven
 * {@code dependencyManagement} or a Gradle Jackson BOM platform decides it. The version option is used only where
 * the build has no Jackson 2 artifact.
 */
@Getter
@EqualsAndHashCode(callSuper = false, exclude = "delegate")
class ChangeJackson1Dependency extends ScanningRecipe<ChangeDependency.Accumulator> {
    private final String oldArtifactId;
    private final String newGroupId;
    private final String newArtifactId;
    private final String version;
    private final transient ChangeDependency delegate;

    ChangeJackson1Dependency(String oldArtifactId, String newGroupId, String newArtifactId, String version) {
        this.oldArtifactId = oldArtifactId;
        this.newGroupId = newGroupId;
        this.newArtifactId = newArtifactId;
        this.version = version;
        this.delegate = changeDependency(version);
    }

    private final String displayName = "Change a Jackson 1 dependency to its Jackson 2 counterpart";

    private final String description = "Changes the Jackson 1 artifact to the Jackson 2 one, at the version of the " +
                                       "Jackson 2 artifacts the build already has.";

    @Override
    public String getInstanceNameSuffix() {
        return String.format("`%s:%s` to `%s:%s`", CODEHAUS, oldArtifactId, newGroupId, newArtifactId);
    }

    private ChangeDependency changeDependency(@Nullable String newVersion) {
        return new ChangeDependency(CODEHAUS, oldArtifactId, newGroupId, newArtifactId, newVersion, null, null, null);
    }

    @Override
    public ChangeDependency.Accumulator getInitialValue(ExecutionContext ctx) {
        return delegate.getInitialValue(ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(ChangeDependency.Accumulator acc) {
        return delegate.getScanner(acc);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(ChangeDependency.Accumulator acc) {
        Map<String, TreeVisitor<?, ExecutionContext>> byVersion = new HashMap<>();
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                String aligned = AddJackson2Dependency.alignedVersion((SourceFile) tree, newArtifactId, version, true);
                TreeVisitor<?, ExecutionContext> change;
                try {
                    // Under a Jackson BOM platform, the version is left out after the change
                    change = byVersion.computeIfAbsent(String.valueOf(aligned),
                            v -> changeDependency(aligned == null ? version : aligned).getVisitor(acc));
                } catch (IllegalStateException e) {
                    // ChangeDependencyGroupIdAndArtifactId takes no property it can't read as a version, such as
                    // ${com.fasterxml.jackson.version}, so the version the property resolves to is written instead
                    String resolved = AddJackson2Dependency.alignedVersion((SourceFile) tree, newArtifactId, version, false);
                    change = byVersion.computeIfAbsent(String.valueOf(resolved),
                            v -> changeDependency(resolved == null ? version : resolved).getVisitor(acc));
                }
                Tree t = change.visit(tree, ctx);
                if (aligned == null && t != tree && t instanceof SourceFile && IsBuildGradle.matches(((SourceFile) t).getSourcePath())) {
                    t = new RemoveVersionOfGradleDependency(newGroupId + ":" + newArtifactId).visit(t, ctx);
                }
                return t;
            }
        };
    }
}
