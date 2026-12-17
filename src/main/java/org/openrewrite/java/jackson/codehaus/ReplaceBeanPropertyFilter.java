/*
 * Copyright 2026 the original author or authors.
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
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.TypeTree;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

public class ReplaceBeanPropertyFilter extends Recipe {

    static final String BEAN_PROPERTY_FILTER = "org.codehaus.jackson.map.ser.BeanPropertyFilter";

    private static final MethodMatcher FIND_FILTER = new MethodMatcher("org.codehaus.jackson.map.ser.FilterProvider findFilter(java.lang.Object)", true);

    @Getter
    final String displayName = "Replace Jackson 1's `BeanPropertyFilter` by `PropertyFilter`";

    @Getter
    final String description = "Jackson 2 deprecated `BeanPropertyFilter` and the `FilterProvider` and `SimpleFilterProvider` " +
                               "methods that take or return one. Moves each reference to Jackson 1's `BeanPropertyFilter` to " +
                               "Jackson 2's `PropertyFilter`, which `SimpleBeanPropertyFilter` implements, and replaces " +
                               "`FilterProvider.findFilter(id)` by `findPropertyFilter(id, null)`. Leaves the source files that " +
                               "implement `BeanPropertyFilter` alone, since a class of their own that implements `PropertyFilter` " +
                               "has more methods to write: `FindJackson1TypesDeprecatedInJackson2` marks those.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.and(new UsesType<>(BEAN_PROPERTY_FILTER, false), Preconditions.not(new ImplementsBeanPropertyFilter())),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        if (FIND_FILTER.matches(m) && m.getSelect() != null) {
                            // Jackson 1 has no findPropertyFilter, so the template names Jackson 2's FilterProvider,
                            // which the migration moves the receiver to next
                            m = JavaTemplate.builder("#{any(com.fasterxml.jackson.databind.ser.FilterProvider)}.findPropertyFilter(#{any(java.lang.Object)}, null)")
                                    .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-annotations-2", "jackson-core-2", "jackson-databind-2"))
                                    .build()
                                    .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), m.getArguments().get(0));
                        }
                        return m;
                    }

                    @Override
                    public @Nullable J visit(@Nullable Tree tree, ExecutionContext ctx) {
                        J j = super.visit(tree, ctx);
                        if (tree instanceof JavaSourceFile && j != null) {
                            j = (J) new ChangeType(BEAN_PROPERTY_FILTER, "com.fasterxml.jackson.databind.ser.PropertyFilter", false)
                                    .getVisitor().visitNonNull(j, ctx);
                        }
                        return j;
                    }
                });
    }

    /**
     * Finds the source files that declare a class implementing Jackson 1's {@code BeanPropertyFilter}.
     */
    static class ImplementsBeanPropertyFilter extends JavaIsoVisitor<ExecutionContext> {
        @Override
        public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
            if (classDecl.getImplements() != null) {
                for (TypeTree type : classDecl.getImplements()) {
                    if (TypeUtils.isOfClassType(type.getType(), BEAN_PROPERTY_FILTER)) {
                        return SearchResult.found(classDecl);
                    }
                }
            }
            return super.visitClassDeclaration(classDecl, ctx);
        }

        @Override
        public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
            if (newClass.getBody() != null && newClass.getClazz() != null &&
                TypeUtils.isOfClassType(newClass.getClazz().getType(), BEAN_PROPERTY_FILTER)) {
                return SearchResult.found(newClass);
            }
            return super.visitNewClass(newClass, ctx);
        }
    }
}
