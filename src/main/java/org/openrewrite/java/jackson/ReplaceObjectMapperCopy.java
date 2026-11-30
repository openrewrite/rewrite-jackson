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
package org.openrewrite.java.jackson;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static java.util.Collections.singleton;

@Value
@EqualsAndHashCode(callSuper = false)
public class ReplaceObjectMapperCopy extends Recipe {

    private static final MethodMatcher COPY_MATCHER =
            new MethodMatcher("com.fasterxml.jackson.databind.ObjectMapper copy()", true);

    /**
     * Mutators that exist on a Jackson 2 {@code ObjectMapper} but, in Jackson 3, only on its builder.
     */
    private static final List<MethodMatcher> FEATURE_TOGGLE_MATCHERS = Arrays.asList(
            new MethodMatcher("com.fasterxml.jackson.databind.ObjectMapper enable(..)", true),
            new MethodMatcher("com.fasterxml.jackson.databind.ObjectMapper disable(..)", true),
            new MethodMatcher("com.fasterxml.jackson.databind.ObjectMapper configure(..)", true));

    String displayName = "Replace `ObjectMapper.copy()` with `rebuild().build()`";
    String description = "In Jackson 3, `ObjectMapper.copy()` was removed. Use `mapper.rebuild().build()` instead. " +
            "`enable`, `disable` and `configure` calls chained directly onto `copy()` are moved onto the builder, " +
            "as the built mapper is immutable.";
    Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                new UsesMethod<>(COPY_MATCHER),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        // `mapper.copy().enable(..).disable(..)` -> `mapper.rebuild().enable(..).disable(..).build()`
                        List<J.MethodInvocation> toggles = new ArrayList<>();
                        Expression current = method;
                        while (current instanceof J.MethodInvocation && isFeatureToggle((J.MethodInvocation) current)) {
                            toggles.add((J.MethodInvocation) current);
                            current = ((J.MethodInvocation) current).getSelect();
                        }
                        if (!toggles.isEmpty() && current instanceof J.MethodInvocation &&
                                COPY_MATCHER.matches((J.MethodInvocation) current) &&
                                ((J.MethodInvocation) current).getSelect() != null) {
                            Collections.reverse(toggles); // innermost (first applied) first
                            StringBuilder template = new StringBuilder("#{any(tools.jackson.databind.ObjectMapper)}.rebuild()");
                            List<Object> args = new ArrayList<>();
                            args.add(((J.MethodInvocation) current).getSelect());
                            for (J.MethodInvocation toggle : toggles) {
                                template.append('.').append(toggle.getSimpleName()).append('(');
                                boolean first = true;
                                for (Expression arg : toggle.getArguments()) {
                                    if (!first) {
                                        template.append(", ");
                                    }
                                    first = false;
                                    template.append("#{any()}");
                                    args.add(visitAndCast(arg, ctx));
                                }
                                template.append(')');
                            }
                            template.append(".build()");
                            return JavaTemplate
                                    .builder(template.toString())
                                    .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3"))
                                    .build()
                                    .apply(getCursor(), method.getCoordinates().replace(), args.toArray());
                        }

                        J.MethodInvocation mi = super.visitMethodInvocation(method, ctx);
                        if (!COPY_MATCHER.matches(mi) || mi.getSelect() == null) {
                            return mi;
                        }
                        return JavaTemplate
                                .builder("#{any(tools.jackson.databind.ObjectMapper)}.rebuild().build()")
                                .javaParser(JavaParser.fromJavaVersion().classpathFromResources(ctx, "jackson-core-3", "jackson-databind-3"))
                                .build()
                                .apply(getCursor(), mi.getCoordinates().replace(), mi.getSelect());
                    }
                }
        );
    }

    private static boolean isFeatureToggle(J.MethodInvocation mi) {
        for (MethodMatcher matcher : FEATURE_TOGGLE_MATCHERS) {
            if (matcher.matches(mi)) {
                return true;
            }
        }
        return false;
    }
}
