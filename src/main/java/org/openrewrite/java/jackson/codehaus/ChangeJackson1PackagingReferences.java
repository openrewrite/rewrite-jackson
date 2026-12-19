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
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.xml.XmlIsoVisitor;
import org.openrewrite.xml.tree.Content;
import org.openrewrite.xml.tree.Xml;

import java.nio.file.Path;
import java.util.*;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;
import static java.util.Collections.singletonList;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.ARTIFACTS;
import static org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML.CODEHAUS;

/**
 * Carries the swap of the Jackson 1 artifacts into the packaging configuration of the modules the migration
 * changes, where the artifacts are named again: the {@code maven-shade-plugin}'s {@code <artifactSet>} and
 * {@code <filters>} and its relocations of the {@code org.codehaus.jackson} package, and the
 * {@code <dependencySet>} includes and excludes of {@code maven-assembly-plugin} descriptors. Left as they were,
 * they select nothing once the dependency is swapped, and the packaged artifact ships without Jackson 2, which
 * nothing at build time catches. The includes aren't transitive, so where an included Jackson 1 artifact is
 * replaced by one that needs others that it didn't, such as {@code jackson-databind}, which needs
 * {@code jackson-core} and {@code jackson-annotations}, those are included too.
 */
class ChangeJackson1PackagingReferences extends ScanningRecipe<Jackson1Modules> {
    private static final String JACKSON2_CORE = "com.fasterxml.jackson.core";

    /**
     * What a Jackson 2 artifact needs that its Jackson 1 counterpart didn't, so an include of it includes them too.
     */
    private static final Map<String, List<String>> ALSO_INCLUDED = new HashMap<>();

    static {
        ALSO_INCLUDED.put(JACKSON2_CORE + ":jackson-databind", Arrays.asList(
                JACKSON2_CORE + ":jackson-core", JACKSON2_CORE + ":jackson-annotations"));
        ALSO_INCLUDED.put("com.fasterxml.jackson.jaxrs:jackson-jaxrs-json-provider", Arrays.asList(
                "com.fasterxml.jackson.jaxrs:jackson-jaxrs-base", "com.fasterxml.jackson.module:jackson-module-jaxb-annotations"));
    }

    @Getter
    final String displayName = "Change Jackson 1 artifacts and packages named in shade and assembly configuration";

    @Getter
    final String description = "Changes the Jackson 1 artifacts that `maven-shade-plugin` artifact sets and filters and " +
                               "`maven-assembly-plugin` dependency sets include or exclude, and the `org.codehaus.jackson` " +
                               "package that shade relocations move, to their Jackson 2 counterparts, in the modules whose " +
                               "Jackson 1 dependencies the migration changes.";

    @Override
    public Jackson1Modules getInitialValue(ExecutionContext ctx) {
        return new Jackson1Modules();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Jackson1Modules acc) {
        return acc.scanner();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Jackson1Modules acc) {
        return new XmlIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                if (document.getRoot() == null) {
                    return document;
                }
                String root = document.getRoot().getName();
                boolean pom = document.getMarkers().findFirst(MavenResolutionResult.class).isPresent();
                if (!pom && !("assembly".equals(root) || "component".equals(root))) {
                    return document;
                }
                Path module = acc.moduleOf(document.getSourcePath());
                if (module == null || !acc.usedJackson1In(module)) {
                    return document;
                }
                getCursor().putMessage(KEEP, acc.keepingJackson1.contains(module));
                getCursor().putMessage(GROUPS, acc.companionGroups.getOrDefault(module, emptySet()));
                return super.visitDocument(document, ctx);
            }

            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                boolean keep = Boolean.TRUE.equals(getCursor().getNearestMessage(KEEP));
                Set<String> groups = getCursor().getNearestMessage(GROUPS, emptySet());
                Xml.Tag t = super.visitTag(tag, ctx);
                String parent = parentName();
                if (("includes".equals(t.getName()) || "excludes".equals(t.getName())) &&
                    ("artifactSet".equals(parent) && inShadePlugin() || "dependencySet".equals(parent))) {
                    return changeArtifactPatterns(t, "includes".equals(t.getName()), keep, groups);
                }
                if ("filters".equals(t.getName()) && inShadePlugin()) {
                    return changeFilters(t, keep, groups, getCursor());
                }
                if ("relocations".equals(t.getName()) && keep && inShadePlugin()) {
                    return addJackson2Relocations(t, getCursor());
                }
                if (!keep && "relocation".equals(t.getName()) && inShadePlugin()) {
                    Xml.Tag moved = relocated(t);
                    return moved == null ? t : moved;
                }
                return t;
            }

            private @Nullable String parentName() {
                Cursor parent = getCursor().getParentTreeCursor();
                return parent.getValue() instanceof Xml.Tag ? ((Xml.Tag) parent.getValue()).getName() : null;
            }

            private boolean inShadePlugin() {
                for (Cursor c = getCursor(); c != null; c = c.getParent()) {
                    if (c.getValue() instanceof Xml.Tag && "plugin".equals(((Xml.Tag) c.getValue()).getName())) {
                        return "maven-shade-plugin".equals(((Xml.Tag) c.getValue()).getChildValue("artifactId").orElse(null));
                    }
                }
                return false;
            }

        };
    }

    private static final String KEEP = "KEEP_JACKSON1";
    private static final String GROUPS = "COMPANION_GROUPS";

    /**
     * Changes the Jackson 1 artifact patterns of an {@code <includes>} or {@code <excludes>} list to their Jackson 2
     * counterparts. Where Jackson 1 stays on the module's classpath, the Jackson 2 patterns are added beside the
     * Jackson 1 ones, which keep selecting it.
     */
    private static Xml.Tag changeArtifactPatterns(Xml.Tag list, boolean includes, boolean keep, Set<String> groups) {
        if (list.getContent() == null) {
            return list;
        }
        Set<String> present = new HashSet<>();
        for (Xml.Tag child : list.getChildren()) {
            String value = child.getValue().orElse("").trim();
            present.add(value);
            if (!keep) {
                List<String> changed = jackson2Patterns(value, false, groups);
                if (changed != null) {
                    present.add(changed.get(0));
                }
            }
        }
        List<Content> content = new ArrayList<>(list.getContent().size());
        boolean changedAny = false;
        for (Content c : list.getContent()) {
            List<String> changed = c instanceof Xml.Tag ?
                    jackson2Patterns(((Xml.Tag) c).getValue().orElse("").trim(), includes, groups) : null;
            if (changed == null) {
                content.add(c);
                continue;
            }
            Xml.Tag child = (Xml.Tag) c;
            List<String> added = changed;
            if (keep) {
                content.add(child);
            } else {
                changedAny = true;
                content.add(child.withValue(changed.get(0)));
                added = changed.subList(1, changed.size());
            }
            for (String also : added) {
                if (present.add(also)) {
                    changedAny = true;
                    content.add(Xml.Tag.build("<" + child.getName() + ">" + also + "</" + child.getName() + ">")
                            .withPrefix(child.getPrefix()));
                }
            }
        }
        return changedAny ? list.withContent(content) : list;
    }

    /**
     * Changes the {@code <artifact>} of each shade {@code <filter>} of a Jackson 1 artifact to its Jackson 2
     * counterpart, with one more filter for each further counterpart, such as the companion modules' groups of a
     * pattern of the whole Jackson 1 group. Where Jackson 1 stays on the module's classpath, the filter of the
     * Jackson 1 artifact is kept and the Jackson 2 ones added after it.
     */
    private static Xml.Tag changeFilters(Xml.Tag filters, boolean keep, Set<String> groups, Cursor cursor) {
        if (filters.getContent() == null) {
            return filters;
        }
        Set<String> present = new HashSet<>();
        for (Xml.Tag filter : filters.getChildren()) {
            filter.getChildValue("artifact").ifPresent(a -> present.add(a.trim()));
        }
        List<Content> content = new ArrayList<>(filters.getContent().size());
        boolean changedAny = false;
        for (Content c : filters.getContent()) {
            List<String> changed = c instanceof Xml.Tag && "filter".equals(((Xml.Tag) c).getName()) ?
                    jackson2Patterns(((Xml.Tag) c).getChildValue("artifact").orElse("").trim(), false, groups) : null;
            if (changed == null) {
                content.add(c);
                continue;
            }
            Xml.Tag filter = (Xml.Tag) c;
            List<String> added = changed;
            if (keep) {
                content.add(filter);
            } else {
                changedAny = true;
                content.add(filter.withChildValue("artifact", changed.get(0)));
                added = changed.subList(1, changed.size());
            }
            for (String also : added) {
                if (present.add(also)) {
                    changedAny = true;
                    content.add(copy(filter.withChildValue("artifact", also), cursor));
                }
            }
        }
        return changedAny ? filters.withContent(content) : filters;
    }

    /**
     * Adds, after each shade {@code <relocation>} of a Jackson 1 package, one of its Jackson 2 counterpart to the
     * same {@code <shadedPattern>}, for a module that bundles both. Jackson 2's packages and classes don't share
     * names with Jackson 1's under the one shaded package.
     */
    private static Xml.Tag addJackson2Relocations(Xml.Tag relocations, Cursor cursor) {
        if (relocations.getContent() == null) {
            return relocations;
        }
        Set<String> present = new HashSet<>();
        for (Xml.Tag relocation : relocations.getChildren()) {
            relocation.getChildValue("pattern").ifPresent(p -> present.add(p.trim()));
        }
        List<Content> content = new ArrayList<>(relocations.getContent().size());
        boolean changedAny = false;
        for (Content c : relocations.getContent()) {
            content.add(c);
            if (!(c instanceof Xml.Tag) || !"relocation".equals(((Xml.Tag) c).getName())) {
                continue;
            }
            Xml.Tag relocation = (Xml.Tag) c;
            String pattern = jackson2Package(relocation.getChildValue("pattern").orElse("").trim());
            Xml.Tag moved = relocated(relocation);
            if (pattern == null || moved == null || !present.add(pattern)) {
                continue;
            }
            changedAny = true;
            content.add(copy(moved, cursor));
        }
        return changedAny ? relocations.withContent(content) : relocations;
    }

    /**
     * The relocation of the Jackson 2 counterparts of what a relocation of Jackson 1 classes moves, or null for one that
     * moves no Jackson 1 classes. A class pattern among its includes and excludes can have several counterparts, such
     * as the classes of the {@code org.codehaus.jackson} package, which Jackson 2 split between {@code jackson-core}
     * and {@code jackson-databind}.
     */
    private static Xml.@Nullable Tag relocated(Xml.Tag relocation) {
        String pattern = jackson2Package(relocation.getChildValue("pattern").orElse("").trim());
        if (pattern == null) {
            return null;
        }
        Xml.Tag moved = relocation.withChildValue("pattern", pattern);
        if (moved.getContent() == null) {
            return moved;
        }
        List<Content> content = new ArrayList<>(moved.getContent().size());
        for (Content c : moved.getContent()) {
            if (!(c instanceof Xml.Tag) || !("includes".equals(((Xml.Tag) c).getName()) || "excludes".equals(((Xml.Tag) c).getName())) ||
                ((Xml.Tag) c).getContent() == null) {
                content.add(c);
                continue;
            }
            Xml.Tag list = (Xml.Tag) c;
            List<Content> patterns = new ArrayList<>();
            for (Content p : list.getContent()) {
                List<String> changed = p instanceof Xml.Tag ? jackson2Packages(((Xml.Tag) p).getValue().orElse("").trim()) : emptyList();
                if (changed.isEmpty()) {
                    patterns.add(p);
                    continue;
                }
                Xml.Tag child = (Xml.Tag) p;
                patterns.add(child.withValue(changed.get(0)));
                for (String also : changed.subList(1, changed.size())) {
                    patterns.add(Xml.Tag.build("<" + child.getName() + ">" + also + "</" + child.getName() + ">")
                            .withPrefix(child.getPrefix()));
                }
            }
            content.add(list.withContent(patterns));
        }
        return moved.withContent(content);
    }

    /**
     * A copy of the tag with its own ids, at the same indentation.
     */
    private static Xml.Tag copy(Xml.Tag tag, Cursor cursor) {
        return Xml.Tag.build(tag.withPrefix("").print(cursor)).withPrefix(tag.getPrefix());
    }

    /**
     * The Jackson 2 patterns for a Jackson 1 artifact pattern, {@code groupId[:artifactId[:type[:classifier]]]}:
     * the counterpart first, then, for an include, what the counterpart needs that the Jackson 1 artifact didn't.
     * A pattern of the whole group, or of a wildcard artifact, becomes one of the {@code com.fasterxml.jackson.core}
     * group. Null for a pattern that isn't of Jackson 1, or of a Jackson 1 artifact with no counterpart.
     */
    static @Nullable List<String> jackson2Patterns(String pattern, boolean include) {
        return jackson2Patterns(pattern, include, emptySet());
    }

    /**
     * As {@link #jackson2Patterns(String, boolean)}, where a pattern of the whole group, or of a wildcard artifact,
     * also becomes one of each of the given groups, those of the companion modules' counterparts the module
     * depends on.
     */
    static @Nullable List<String> jackson2Patterns(String pattern, boolean include, Set<String> groups) {
        String[] parts = pattern.split(":", -1);
        if (!CODEHAUS.equals(parts[0])) {
            return null;
        }
        if (parts.length == 1 || parts[1].contains("*") || parts[1].contains("?")) {
            String suffix = pattern.substring(CODEHAUS.length());
            List<String> patterns = new ArrayList<>();
            patterns.add(JACKSON2_CORE + suffix);
            for (String group : groups) {
                patterns.add(group + suffix);
            }
            return patterns;
        }
        String suffix = pattern.substring(CODEHAUS.length() + 1 + parts[1].length());
        for (String[] artifact : ARTIFACTS) {
            if (artifact[0].equals(parts[1])) {
                String counterpart = artifact[1] + ":" + artifact[2];
                List<String> patterns = new ArrayList<>();
                patterns.add(counterpart + suffix);
                if (include) {
                    for (String also : ALSO_INCLUDED.getOrDefault(counterpart, emptyList())) {
                        patterns.add(also + suffix);
                    }
                }
                return patterns;
            }
        }
        return null;
    }

    /**
     * The Jackson 2 counterpart of a package or class pattern of the {@code org.codehaus.jackson} package, in dotted or
     * slashed form, as the migration moves its types, or null for any other. A package, alone or with {@code **},
     * becomes the package that holds the counterparts of all of its types; a class, its counterpart; and a package
     * with {@code *}, the first of the packages that hold the counterparts of its classes, which
     * {@link #jackson2Packages} gives all of.
     */
    static @Nullable String jackson2Package(String pattern) {
        List<String> packages = jackson2Packages(pattern);
        return packages.isEmpty() ? null : packages.get(0);
    }

    /**
     * Each Jackson 2 counterpart of a package or class pattern of the {@code org.codehaus.jackson} package, as
     * {@link Jackson2Counterparts} gives them from the migration's type changes, or none for any other.
     */
    static List<String> jackson2Packages(String pattern) {
        String sep = pattern.contains("/") ? "/" : ".";
        String dotted = pattern.replace('/', '.');
        if (!dotted.equals(CODEHAUS) && !dotted.startsWith(CODEHAUS + ".")) {
            return emptyList();
        }
        String type = Jackson2Counterparts.type(dotted);
        if (type != null) {
            return singletonList(type.replace(".", sep));
        }
        if (dotted.endsWith(".**")) {
            String pkg = Jackson2Counterparts.packageOfTree(dotted.substring(0, dotted.length() - 3));
            return pkg == null ? emptyList() : singletonList(pkg.replace(".", sep) + sep + "**");
        }
        if (dotted.endsWith(".*")) {
            List<String> patterns = new ArrayList<>();
            for (String pkg : Jackson2Counterparts.packagesOfClassesIn(dotted.substring(0, dotted.length() - 2))) {
                patterns.add(pkg.replace(".", sep) + sep + "*");
            }
            return patterns;
        }
        String pkg = Jackson2Counterparts.packageOfTree(dotted);
        return pkg == null ? emptyList() : singletonList(pkg.replace(".", sep));
    }
}
