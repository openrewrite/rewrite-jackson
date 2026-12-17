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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;

public class ReplaceISO8601UtilsFormat extends Recipe {

    private static final MethodMatcher FORMAT = new MethodMatcher("org.codehaus.jackson.map.util.ISO8601Utils format(java.util.Date)");
    private static final MethodMatcher FORMAT_MILLIS = new MethodMatcher("org.codehaus.jackson.map.util.ISO8601Utils format(java.util.Date, boolean)");

    @Getter
    final String displayName = "Format dates with `java.time` in place of Jackson 1's `ISO8601Utils`";

    @Getter
    final String description = "Jackson 2 deprecated `ISO8601Utils`. Replaces `ISO8601Utils.format(Date)` and " +
                               "`ISO8601Utils.format(Date, boolean)` with a literal `boolean` by `java.time` code that writes the " +
                               "same text, such as `2001-07-04T12:08:56Z` or `2001-07-04T12:08:56.235Z`, in UTC. Leaves the other " +
                               "`ISO8601Utils` methods to `FindJackson1TypesDeprecatedInJackson2` to mark.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new UsesMethod<>(FORMAT), new UsesMethod<>(FORMAT_MILLIS)), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                boolean millis;
                if (FORMAT.matches(m)) {
                    millis = false;
                } else if (FORMAT_MILLIS.matches(m) && m.getArguments().get(1) instanceof J.Literal &&
                           ((J.Literal) m.getArguments().get(1)).getValue() instanceof Boolean) {
                    millis = (Boolean) ((J.Literal) m.getArguments().get(1)).getValue();
                } else {
                    return m;
                }
                Expression date = m.getArguments().get(0);
                // The receiver of toInstant() needs parentheses unless it is a primary expression
                String receiver = date instanceof J.Identifier || date instanceof J.FieldAccess ||
                                  date instanceof J.MethodInvocation || date instanceof J.NewClass ||
                                  date instanceof J.Parentheses ? "#{any(java.util.Date)}" : "(#{any(java.util.Date)})";
                maybeRemoveImport("org.codehaus.jackson.map.util.ISO8601Utils");
                if (millis) {
                    maybeAddImport("java.time.ZoneOffset");
                    maybeAddImport("java.time.format.DateTimeFormatter");
                    return JavaTemplate.builder("DateTimeFormatter.ofPattern(\"yyyy-MM-dd'T'HH:mm:ss.SSS'Z'\").withZone(ZoneOffset.UTC).format(" +
                                                receiver + ".toInstant())")
                            .imports("java.time.ZoneOffset", "java.time.format.DateTimeFormatter")
                            .build()
                            .apply(getCursor(), m.getCoordinates().replace(), date);
                }
                maybeAddImport("java.time.temporal.ChronoUnit");
                return JavaTemplate.builder(receiver + ".toInstant().truncatedTo(ChronoUnit.SECONDS).toString()")
                        .imports("java.time.temporal.ChronoUnit")
                        .build()
                        .apply(getCursor(), m.getCoordinates().replace(), date);
            }
        });
    }
}
