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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.JavadocVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.Javadoc;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static java.util.Collections.singleton;
import static org.openrewrite.Tree.randomId;
import static org.openrewrite.java.jackson.JacksonMappers.BUILT_IN_MODULES;

public class RemoveUnusedBuiltInModuleImports extends Recipe {

    @Getter
    final String displayName = "Remove unused imports of modules built-in to Jackson 3";

    @Getter
    final String description = "Jackson 3 removes the `ParameterNamesModule`, `Jdk8Module`, `JavaTimeModule` and `JSR310Module` classes, " +
            "so an import of one of them no longer compiles, even when only Javadoc refers to it. This recipe removes the imports " +
            "that no code uses, along with any `@see` tags for these classes, and turns `{@link}` tags for them into `{@code}`.";

    @Getter
    final Set<String> tags = singleton("jackson-3");

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(BUILT_IN_MODULES.stream().map(module -> new UsesType<>(module, false)).toArray(TreeVisitor[]::new)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public @Nullable J preVisit(J tree, ExecutionContext ctx) {
                        stopAfterPreVisit();
                        if (!(tree instanceof JavaSourceFile)) {
                            return tree;
                        }
                        Set<String> unused = new HashSet<>(BUILT_IN_MODULES);
                        unused.removeAll(new FindModulesUsedInCode().reduce(tree, new HashSet<>()));
                        unused.forEach(this::maybeRemoveImport);
                        return new RemoveJavadocReferences(unused).visit(tree, ctx);
                    }
                });
    }

    private static class FindModulesUsedInCode extends JavaIsoVisitor<Set<String>> {
        @Override
        public J.Import visitImport(J.Import import_, Set<String> used) {
            return import_;
        }

        @Override
        public J.Identifier visitIdentifier(J.Identifier identifier, Set<String> used) {
            for (String module : BUILT_IN_MODULES) {
                if (TypeUtils.isOfClassType(identifier.getType(), module)) {
                    used.add(module);
                }
            }
            return identifier;
        }

        @Override
        protected JavadocVisitor<Set<String>> getJavadocVisitor() {
            return new JavadocVisitor<Set<String>>(this) {
                @Override
                public @Nullable Javadoc visit(@Nullable Tree tree, Set<String> used) {
                    return (Javadoc) tree;
                }
            };
        }
    }

    private static class RemoveJavadocReferences extends JavaIsoVisitor<ExecutionContext> {
        private final Set<String> modules;

        private RemoveJavadocReferences(Set<String> modules) {
            this.modules = modules;
        }

        @Override
        protected JavadocVisitor<ExecutionContext> getJavadocVisitor() {
            return new JavadocVisitor<ExecutionContext>(this) {
                @Override
                public @Nullable Javadoc visitDocComment(Javadoc.DocComment javadoc, ExecutionContext ctx) {
                    Javadoc.DocComment d = (Javadoc.DocComment) super.visitDocComment(javadoc, ctx);
                    if (d.getBody().stream().noneMatch(this::isRemovedTag)) {
                        return d;
                    }
                    List<Javadoc> body = new ArrayList<>();
                    for (Javadoc element : d.getBody()) {
                        if (!isRemovedTag(element)) {
                            body.add(element);
                            continue;
                        }
                        // Remove the whole line of the tag, which can itself hold the line breaks after it
                        if (!body.isEmpty() && isBlankText(body.get(body.size() - 1))) {
                            body.remove(body.size() - 1);
                        }
                        if (!body.isEmpty()) {
                            Javadoc previous = withoutLastLineBreak(body.remove(body.size() - 1));
                            if (previous != null) {
                                body.add(previous);
                            }
                        }
                        for (Javadoc trailing : ((Javadoc.See) element).getReference()) {
                            if (trailing instanceof Javadoc.LineBreak) {
                                body.add(trailing);
                            }
                        }
                    }
                    if (body.stream().allMatch(e -> e instanceof Javadoc.LineBreak || isBlankText(e))) {
                        return null;
                    }
                    // No blank line at the end, where it separated the description from the removed tag
                    while (body.size() > 1 && body.get(body.size() - 1) instanceof Javadoc.LineBreak &&
                           body.get(body.size() - 2) instanceof Javadoc.LineBreak) {
                        body.remove(body.size() - 2);
                    }
                    return d.withBody(body);
                }

                @Override
                public Javadoc visitLink(Javadoc.Link link, ExecutionContext ctx) {
                    if (!refersToModule(link.getTreeReference())) {
                        return super.visitLink(link, ctx);
                    }
                    List<Javadoc> text = link.getLabel().isEmpty() ?
                            ListUtils.concat(link.getSpaceBeforeTree(), new Javadoc.Text(randomId(), Markers.EMPTY,
                                    link.getTreeReference().print(getCursor()))) :
                            link.getLabel();
                    return new Javadoc.Literal(randomId(), link.getMarkers(), true, text, link.getEndBrace());
                }

                private boolean isRemovedTag(Javadoc element) {
                    return element instanceof Javadoc.See && refersToModule(((Javadoc.See) element).getTreeReference());
                }
            };
        }

        private boolean refersToModule(Javadoc.@Nullable Reference reference) {
            if (reference == null || reference.getTree() == null) {
                return false;
            }
            Set<String> referenced = new FindModulesUsedInCode().reduce(reference.getTree(), new HashSet<>());
            return referenced.stream().anyMatch(modules::contains);
        }

        private static boolean isBlankText(Javadoc element) {
            return element instanceof Javadoc.Text && StringUtils.isBlank(((Javadoc.Text) element).getText());
        }

        // A tag without a description, such as `@param name`, holds the line break after it
        private static @Nullable Javadoc withoutLastLineBreak(Javadoc element) {
            List<Javadoc> lineBreaks = new JavadocVisitor<List<Javadoc>>(new JavaVisitor<>()) {
                @Override
                public Javadoc visitLineBreak(Javadoc.LineBreak lineBreak, List<Javadoc> found) {
                    found.add(lineBreak);
                    return lineBreak;
                }
            }.reduce(element, new ArrayList<>());
            if (lineBreaks.isEmpty()) {
                return element;
            }
            Javadoc last = lineBreaks.get(lineBreaks.size() - 1);
            return new JavadocVisitor<Integer>(new JavaVisitor<>()) {
                @Override
                public @Nullable Javadoc visitLineBreak(Javadoc.LineBreak lineBreak, Integer p) {
                    return lineBreak == last ? null : lineBreak;
                }
            }.visit(element, 0);
        }
    }
}
