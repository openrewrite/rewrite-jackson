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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.xml.tree.Xml;

/**
 * Marks what {@link WithoutOptionalJackson1} keeps the migration out of.
 */
class FindOptionalJackson1Dependencies extends Recipe {

    @Getter
    final String displayName = "Find optional Jackson Codehaus (legacy) dependencies";

    @Getter
    final String description = "Marks each Jackson 1 dependency a Maven module declares `<optional>`, which the " +
                               "migration to Jackson 2 leaves in place with the module's Jackson 1 code.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (isDependencyTag() &&
                    CodehausDependencyToFasterXML.CODEHAUS.equals(getResolutionResult().getPom().getValue(t.getChildValue("groupId").orElse(null))) &&
                    "true".equals(getResolutionResult().getPom().getValue(t.getChildValue("optional").orElse(null)))) {
                    return SearchResult.found(t, "This library offers Jackson 1 as an optional choice, most likely " +
                                                 "beside other JSON libraries, so the migration leaves this module and " +
                                                 "its Jackson 1 adapter on Jackson 1: drop Jackson 1 support, or keep it");
                }
                return t;
            }
        };
    }
}
