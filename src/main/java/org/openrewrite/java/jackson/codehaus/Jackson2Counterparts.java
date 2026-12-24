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

import org.jspecify.annotations.Nullable;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.yaml.YamlIsoVisitor;
import org.openrewrite.yaml.YamlParser;
import org.openrewrite.yaml.tree.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.*;

import static java.util.Collections.unmodifiableMap;

/**
 * The Jackson 2 counterpart of each Jackson 1 type, as the {@code ChangeType} steps of the migration move them, read
 * from the recipes that hold those steps, so that what else names the types, such as shade relocations, follows the
 * same moves. Names of nested types are kept with {@code $}, as the recipes write them.
 */
final class Jackson2Counterparts {

    private static final String RECIPES = "/META-INF/rewrite/codehaus-to-fasterxml.yml";

    private static volatile @Nullable Map<String, String> types;

    private Jackson2Counterparts() {
    }

    /**
     * Each Jackson 1 type and the Jackson 2 type the migration moves it to.
     */
    static Map<String, String> types() {
        Map<String, String> t = types;
        if (t == null) {
            synchronized (Jackson2Counterparts.class) {
                t = types;
                if (t == null) {
                    t = types = unmodifiableMap(load());
                }
            }
        }
        return t;
    }

    private static Map<String, String> load() {
        String recipes;
        try (InputStream in = Jackson2Counterparts.class.getResourceAsStream(RECIPES)) {
            if (in == null) {
                throw new IllegalStateException("Missing " + RECIPES);
            }
            recipes = StringUtils.readFully(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, String> found = new LinkedHashMap<>();
        YamlIsoVisitor<Map<String, String>> changeTypes = new YamlIsoVisitor<Map<String, String>>() {
            @Override
            public Yaml.Mapping visitMapping(Yaml.Mapping mapping, Map<String, String> f) {
                String oldType = null;
                String newType = null;
                for (Yaml.Mapping.Entry entry : mapping.getEntries()) {
                    if (entry.getValue() instanceof Yaml.Scalar) {
                        String value = ((Yaml.Scalar) entry.getValue()).getValue();
                        if ("oldFullyQualifiedTypeName".equals(entry.getKey().getValue())) {
                            oldType = value;
                        } else if ("newFullyQualifiedTypeName".equals(entry.getKey().getValue())) {
                            newType = value;
                        }
                    }
                }
                if (oldType != null && newType != null && oldType.startsWith("org.codehaus.jackson.")) {
                    f.put(oldType, newType);
                }
                return super.visitMapping(mapping, f);
            }
        };
        new YamlParser().parse(recipes).forEach(document -> changeTypes.visit(document, found));
        return found;
    }

    /**
     * The Jackson 2 type the migration moves the Jackson 1 type to, given with {@code $} or {@code .} before a nested
     * type, or null.
     */
    static @Nullable String type(String jackson1) {
        String normalized = jackson1.replace('$', '.');
        for (Map.Entry<String, String> type : types().entrySet()) {
            if (type.getKey().replace('$', '.').equals(normalized)) {
                return type.getValue();
            }
        }
        return null;
    }

    /**
     * The Jackson 2 package that holds the counterparts of every Jackson 1 type in the package or its subpackages: the
     * longest package their counterparts have in common. Null where the migration moves no type of the package.
     */
    static @Nullable String packageOfTree(String jackson1Package) {
        List<String> packages = new ArrayList<>();
        for (Map.Entry<String, String> type : types().entrySet()) {
            if (type.getKey().startsWith(jackson1Package + ".")) {
                packages.add(packageOf(type.getValue()));
            }
        }
        return packages.isEmpty() ? null : commonPackage(packages);
    }

    /**
     * The Jackson 2 packages that hold the counterparts of the Jackson 1 types of the package itself, not of its
     * subpackages.
     */
    static Set<String> packagesOfClassesIn(String jackson1Package) {
        Set<String> packages = new TreeSet<>();
        for (Map.Entry<String, String> type : types().entrySet()) {
            if (packageOf(type.getKey()).equals(jackson1Package)) {
                packages.add(packageOf(type.getValue()));
            }
        }
        return packages;
    }

    private static String packageOf(String type) {
        String outer = type.contains("$") ? type.substring(0, type.indexOf('$')) : type;
        return outer.substring(0, outer.lastIndexOf('.'));
    }

    private static String commonPackage(List<String> packages) {
        String[] common = packages.get(0).split("\\.");
        int length = common.length;
        for (String pkg : packages) {
            String[] segments = pkg.split("\\.");
            int i = 0;
            while (i < length && i < segments.length && common[i].equals(segments[i])) {
                i++;
            }
            length = i;
        }
        return String.join(".", Arrays.asList(common).subList(0, length));
    }
}
