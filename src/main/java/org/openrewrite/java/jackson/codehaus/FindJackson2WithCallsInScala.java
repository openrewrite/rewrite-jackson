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
import org.openrewrite.SourceFile;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.marker.SearchResult;

/**
 * Jackson 2 names several Jackson 1 methods {@code with}, such as {@code MapperConfig#withDateFormat}, which Scala
 * reserves as a keyword, so a call to it there needs the name in backticks.
 */
public class FindJackson2WithCallsInScala extends Recipe {

    @Getter
    final String displayName = "Find calls of Jackson 2 `with` methods in Scala";

    @Getter
    final String description = "Marks each call of a Jackson 2 method named `with` in Scala sources, where `with` is a " +
                               "keyword, so that the call compiles only with the name in backticks.";

    /**
     * Public, though the class is not, so that the YAML recipe that lists it constructs it as it does a public recipe.
     */
    public FindJackson2WithCallsInScala() {
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public boolean isAcceptable(SourceFile sourceFile, ExecutionContext ctx) {
                return sourceFile instanceof JavaSourceFile && sourceFile.getSourcePath().toString().endsWith(".scala");
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                JavaType.Method type = m.getMethodType();
                if (!"with".equals(m.getSimpleName()) || type == null ||
                    !type.getDeclaringType().getFullyQualifiedName().startsWith("com.fasterxml.jackson.")) {
                    return m;
                }
                return SearchResult.found(m, "Scala reserves `with` as a keyword, so this call doesn't compile: " +
                                             "write the method name in backticks, as `with`");
            }
        };
    }
}
