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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.java.Assertions.java;

class MigrateJackson1ClassNamesInStringsTest implements RewriteTest {

    /// Spring's check whether a library is present, as code that supports either Jackson uses it.
    //language=java
    private static final String CLASS_UTILS = """
            package org.springframework.util;

            public abstract class ClassUtils {
                public static boolean isPresent(String className, ClassLoader classLoader) { return false; }
            }
            """;

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipe(new MigrateJackson1ClassNamesInStrings())
                .parser(JavaParser.fromJavaVersion().dependsOn(CLASS_UTILS));
    }

    @DocumentExample
    @Test
    void classNamesThatAreLoadedMove() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.springframework.util.ClassUtils;

                                class Detect {
                                    Class<?> mapper() throws ClassNotFoundException {
                                        return Class.forName("org.codehaus.jackson.map.ObjectMapper");
                                    }

                                    Class<?> node(ClassLoader loader) throws ClassNotFoundException {
                                        return loader.loadClass("org.codehaus.jackson.JsonNode");
                                    }

                                    boolean present() {
                                        return ClassUtils.isPresent("org.codehaus.jackson.map.ObjectMapper", Detect.class.getClassLoader());
                                    }
                                }
                                """,
                        """
                                import org.springframework.util.ClassUtils;

                                class Detect {
                                    Class<?> mapper() throws ClassNotFoundException {
                                        return Class.forName("com.fasterxml.jackson.databind.ObjectMapper");
                                    }

                                    Class<?> node(ClassLoader loader) throws ClassNotFoundException {
                                        return loader.loadClass("com.fasterxml.jackson.databind.JsonNode");
                                    }

                                    boolean present() {
                                        return ClassUtils.isPresent("com.fasterxml.jackson.databind.ObjectMapper", Detect.class.getClassLoader());
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void constantsNamingMovedClassesMove() {
        rewriteRun(
                //language=java
                java(
                        """
                                class Names {
                                    private static final String MAPPER = "org.codehaus.jackson.map.ObjectMapper";

                                    Class<?> mapper() throws ClassNotFoundException {
                                        return Class.forName(MAPPER);
                                    }

                                    boolean present() {
                                        return classIsPresent("org.codehaus.jackson.JsonGenerator");
                                    }

                                    boolean isMapper(Object o) {
                                        return o.getClass().getName().equals("org.codehaus.jackson.map.ObjectMapper");
                                    }

                                    private static boolean classIsPresent(String name) {
                                        try {
                                            Class.forName(name);
                                            return true;
                                        } catch (ClassNotFoundException e) {
                                            return false;
                                        }
                                    }
                                }
                                """,
                        """
                                class Names {
                                    private static final String MAPPER = "com.fasterxml.jackson.databind.ObjectMapper";

                                    Class<?> mapper() throws ClassNotFoundException {
                                        return Class.forName(MAPPER);
                                    }

                                    boolean present() {
                                        return classIsPresent("com.fasterxml.jackson.core.JsonGenerator");
                                    }

                                    boolean isMapper(Object o) {
                                        return o.getClass().getName().equals("com.fasterxml.jackson.databind.ObjectMapper");
                                    }

                                    private static boolean classIsPresent(String name) {
                                        try {
                                            Class.forName(name);
                                            return true;
                                        } catch (ClassNotFoundException e) {
                                            return false;
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void nestedClassesMoveWithTheClassThatHoldsThem() {
        rewriteRun(
                //language=java
                java(
                        """
                                class Names {
                                    Class<?> feature() throws ClassNotFoundException {
                                        return Class.forName("org.codehaus.jackson.JsonParser$Feature");
                                    }

                                    static final String FEATURE = "org.codehaus.jackson.JsonParser.Feature";
                                }
                                """,
                        """
                                class Names {
                                    Class<?> feature() throws ClassNotFoundException {
                                        return Class.forName("com.fasterxml.jackson.core.JsonParser$Feature");
                                    }

                                    static final String FEATURE = "com.fasterxml.jackson.core.JsonParser.Feature";
                                }
                                """
                )
        );
    }

    @Test
    void mavenCoordinatesAreLeftAlone() {
        rewriteRun(
                //language=java
                java(
                        """
                                import java.util.HashMap;
                                import java.util.Map;

                                class Bundles {
                                    static Bundle bundle() {
                                        return mavenBundle().groupId("org.codehaus.jackson").artifactId("jackson-core-asl");
                                    }

                                    static Bundle mapper() {
                                        return mavenBundle("org.codehaus.jackson", "jackson-mapper-asl");
                                    }

                                    static Map<String, String> coordinates() {
                                        Map<String, String> coordinates = new HashMap<>();
                                        coordinates.put("group", "org.codehaus.jackson");
                                        return coordinates;
                                    }

                                    static Bundle mavenBundle() {
                                        return new Bundle();
                                    }

                                    static Bundle mavenBundle(String groupId, String artifactId) {
                                        return new Bundle();
                                    }

                                    static class Bundle {
                                        Bundle groupId(String groupId) {
                                            return this;
                                        }

                                        Bundle artifactId(String artifactId) {
                                            return this;
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void buildScriptsAreLeftAlone() {
        rewriteRun(
                //language=groovy
                buildGradle(
                        """
                                plugins {
                                    id 'java'
                                }
                                repositories {
                                    mavenCentral()
                                }
                                def jacksonGroup = 'org.codehaus.jackson'
                                """
                )
        );
    }

    @Test
    void namesWithoutCounterpartAreMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                class Names {
                                    static final String MAPPER = "org.codehaus.jackson.map.ObjectMapper";
                                    static final String PACKAGE = "org.codehaus.jackson";

                                    Class<?> factory() throws ClassNotFoundException {
                                        return Class.forName("org.codehaus.jackson.map.ser.CustomSerializerFactory");
                                    }

                                    boolean unrelated(String name) {
                                        return name.startsWith("org.codehaus.groovy") || "org.codehaus.jacksonian".equals(name);
                                    }
                                }
                                """,
                        """
                                class Names {
                                    static final String MAPPER = "com.fasterxml.jackson.databind.ObjectMapper";
                                    static final String PACKAGE = /*~~(org.codehaus.jackson names Jackson 1, which the migration takes off the classpath: name the Jackson 2 package com.fasterxml.jackson here)~~>*/"org.codehaus.jackson";

                                    Class<?> factory() throws ClassNotFoundException {
                                        return Class.forName(/*~~(org.codehaus.jackson.map.ser.CustomSerializerFactory names Jackson 1, which the migration takes off the classpath: name the Jackson 2 class or package the code needs here)~~>*/"org.codehaus.jackson.map.ser.CustomSerializerFactory");
                                    }

                                    boolean unrelated(String name) {
                                        return name.startsWith("org.codehaus.groovy") || "org.codehaus.jacksonian".equals(name);
                                    }
                                }
                                """
                )
        );
    }
}
