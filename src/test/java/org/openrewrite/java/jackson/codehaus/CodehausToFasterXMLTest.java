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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Issue;
import org.openrewrite.Recipe;
import org.openrewrite.internal.RecipeIntrospectionUtils;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.scala.ScalaParser;
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeQualityValidation.ParserTypes;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.maven.Assertions.pomXml;
import static org.openrewrite.scala.Assertions.scala;
import static org.openrewrite.test.RewriteTest.fromRuntimeClasspath;
import static org.openrewrite.xml.Assertions.xml;

class CodehausToFasterXMLTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML")
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl",
                        "jackson-mapper-asl",
                        "jackson-xc",
                        "jackson-jaxrs-1",
                        "jackson-smile",
                        "jackson-mrbean",
                        "jackson-annotations-2",
                        "jackson-core-2",
                        "jackson-databind-2",
                        "jackson-jaxrs-base",
                        "jackson-jaxrs-json-provider",
                        "jackson-module-jaxb-annotations",
                        "jackson-dataformat-smile-2",
                        "jackson-module-mrbean",
                        "jackson-datatype-joda",
                        "joda-time"));
    }

    @DocumentExample
    @Test
    void onlyJsonSerializeInclusion() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Test {
                                    private static ObjectMapper initializeObjectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        return mapper.setSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonInclude;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    private static ObjectMapper initializeObjectMapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        return mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void serializationConfigEnums() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.ObjectMapper;

                                import static org.codehaus.jackson.map.SerializationConfig.Feature.WRAP_ROOT_VALUE;

                                class Test {
                                    void foo(){
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.configure(WRAP_ROOT_VALUE, true);
                                        mapper.configure(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.DeserializationFeature;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import static com.fasterxml.jackson.databind.SerializationFeature.WRAP_ROOT_VALUE;

                                class Test {
                                    void foo(){
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.configure(WRAP_ROOT_VALUE, true);
                                        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void jsonNodeAccessors() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.ObjectNode;

                                import java.util.Iterator;

                                class Test {
                                    String read(JsonNode node, ObjectNode object) {
                                        Iterator<String> names = object.getFieldNames();
                                        int count = node.get("count").getIntValue() + node.path("total").getValueAsInt(0);
                                        return node.get("name").getTextValue() + node.getPath("id").getValueAsText() + names.next() + count;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.node.ObjectNode;

                                import java.util.Iterator;

                                class Test {
                                    String read(JsonNode node, ObjectNode object) {
                                        Iterator<String> names = object.fieldNames();
                                        int count = node.get("count").intValue() + node.path("total").asInt(0);
                                        return node.get("name").textValue() + node.path("id").asText() + names.next() + count;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void getValueAsTextNullCheckKeepsItsMeaning() {
        rewriteRun(
                // ChangeType keeps the flags of Jackson 1's isContainerNode, which Jackson 2 makes final
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String read(JsonNode node) {
                                        if (node.get("id").getValueAsText() == null) {
                                            return null;
                                        }
                                        return node.get("id").getValueAsText();
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonNode;

                                class Test {
                                    String read(JsonNode node) {
                                        if (node.get("id").isContainerNode()) {
                                            return null;
                                        }
                                        return node.get("id").asText();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void propertyNamingStrategies() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.PropertyNamingStrategy;

                                class Test {
                                    ObjectMapper snake() {
                                        return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategy.CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES);
                                    }
                                    ObjectMapper lower() {
                                        return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategy.LowerCaseWithUnderscoresStrategy());
                                    }
                                    static class Upper extends PropertyNamingStrategy.PropertyNamingStrategyBase {
                                        @Override
                                        public String translate(String name) {
                                            return name.toUpperCase();
                                        }
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.PropertyNamingStrategies;

                                class Test {
                                    ObjectMapper snake() {
                                        return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);
                                    }
                                    ObjectMapper lower() {
                                        return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategies.SnakeCaseStrategy());
                                    }
                                    static class Upper extends PropertyNamingStrategies.NamingBase {
                                        @Override
                                        public String translate(String name) {
                                            return name.toUpperCase();
                                        }
                                    }
                                }
                                """
                )
        );
    }

    //language=java
    private static final String NAMING_STRATEGIES_OF_JACKSON_1 = """
            import org.codehaus.jackson.map.ObjectMapper;
            import org.codehaus.jackson.map.PropertyNamingStrategy;

            class Test {
                ObjectMapper snake() {
                    return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategy.CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES);
                }
                ObjectMapper lower() {
                    return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategy.LowerCaseWithUnderscoresStrategy());
                }
                static class Upper extends PropertyNamingStrategy.PropertyNamingStrategyBase {
                    @Override
                    public String translate(String name) {
                        return name.toUpperCase();
                    }
                }
            }
            """;

    private static String bootParentWithJackson1(String bootVersion) {
        //language=xml
        return """
                <project>
                    <modelVersion>4.0.0</modelVersion>
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>%s</version>
                    </parent>
                    <groupId>com.mycompany.app</groupId>
                    <artifactId>my-app</artifactId>
                    <version>1</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.codehaus.jackson</groupId>
                            <artifactId>jackson-mapper-asl</artifactId>
                            <version>1.9.13</version>
                        </dependency>
                    </dependencies>
                </project>
                """.formatted(bootVersion);
    }

    @Test
    void propertyNamingStrategyTakesTheNamesOfJackson2Between27And211() {
        rewriteRun(
                // The names are those of Jackson 2 below 2.12, which the parser's newer jackson-databind doesn't have
                spec -> spec.typeValidationOptions(TypeValidation.none())
                        .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;
                                        import com.fasterxml.jackson.databind.PropertyNamingStrategy;

                                        class Test {
                                            ObjectMapper snake() {
                                                return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategy.SNAKE_CASE);
                                            }
                                            ObjectMapper lower() {
                                                return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategy.SnakeCaseStrategy());
                                            }
                                            static class Upper extends PropertyNamingStrategy.PropertyNamingStrategyBase {
                                                @Override
                                                public String translate(String name) {
                                                    return name.toUpperCase();
                                                }
                                            }
                                        }
                                        """
                        )),
                        // Spring Boot 1.5 manages jackson-databind 2.8
                        pomXml(bootParentWithJackson1("1.5.22.RELEASE"), spec -> spec.after(actual -> assertThat(actual).containsPattern("<artifactId>jackson-databind</artifactId>\\s*</dependency>").actual()))
                )
        );
    }

    @Test
    void propertyNamingStrategyTakesTheNamesOfTheJackson2ThatReachesAModuleSwappingOnlyJacksonCore() {
        rewriteRun(
                spec -> spec.typeValidationOptions(TypeValidation.none())
                        .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;
                                        import com.fasterxml.jackson.databind.PropertyNamingStrategy;

                                        class Test {
                                            ObjectMapper snake() {
                                                return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategy.SNAKE_CASE);
                                            }
                                            ObjectMapper lower() {
                                                return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategy.SnakeCaseStrategy());
                                            }
                                            static class Upper extends PropertyNamingStrategy.PropertyNamingStrategyBase {
                                                @Override
                                                public String translate(String name) {
                                                    return name.toUpperCase();
                                                }
                                            }
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-core-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <!-- Brings jackson-mapper-asl -->
                                                <dependency>
                                                    <groupId>com.sun.jersey</groupId>
                                                    <artifactId>jersey-json</artifactId>
                                                    <version>1.19</version>
                                                </dependency>
                                                <!-- Brings jackson-databind 2.9.5, which stays -->
                                                <dependency>
                                                    <groupId>io.swagger</groupId>
                                                    <artifactId>swagger-core</artifactId>
                                                    <version>1.5.20</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual).doesNotContain("<artifactId>jackson-databind</artifactId>").actual())
                        )
                )
        );
    }

    @Test
    void classMigrationOnItsOwnGivesNamingStrategiesNamesTheNewestJackson2Has() {
        rewriteRun(
                spec -> spec.recipeFromResources("org.openrewrite.java.jackson.CodehausClassesToFasterXML"),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1, spec -> spec.after(actual -> assertThat(actual)
                                .contains("PropertyNamingStrategies.SNAKE_CASE", "PropertyNamingStrategies.SnakeCaseStrategy",
                                        "PropertyNamingStrategies.NamingBase")
                                .doesNotContain("CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES").actual()))),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void recipesTheYamlListsConstructWithoutFallingBackToJackson() {
        for (Class<?> recipe : List.of(OutsideJackson1Packages.class, WithoutOptionalJackson1.class,
                MigratePropertyNamingStrategy.class)) {
            assertThat(RecipeIntrospectionUtils.constructRecipe(recipe)).isInstanceOf(recipe);
        }
    }

    @Test
    void optionalJackson1AdapterOfALibraryOfSeveralJsonLibrariesStaysOnJackson1AndIsMarked() {
        rewriteRun(
                // As in dbunit-plus, rest-assert and jsonpath-debs
                mavenProject("my-lib",
                        //language=java
                        srcMainJava(
                                java(
                                        """
                                                import org.codehaus.jackson.map.ObjectMapper;

                                                class Jackson1Parser {
                                                    Object parse(String json) throws Exception {
                                                        return new ObjectMapper().readValue(json, Object.class);
                                                    }
                                                }
                                                """,
                                        """
                                                /*~~(Jackson 1 is optional in this module or one it depends on, most likely one of several JSON libraries, so the migration leaves this file on Jackson 1: drop it, or keep it)~~>*/import org.codehaus.jackson.map.ObjectMapper;

                                                class Jackson1Parser {
                                                    Object parse(String json) throws Exception {
                                                        return new ObjectMapper().readValue(json, Object.class);
                                                    }
                                                }
                                                """
                                ),
                                java(
                                        """
                                                class Parsers {
                                                    static boolean jackson1() {
                                                        try {
                                                            Class.forName("org.codehaus.jackson.map.ObjectMapper");
                                                            return true;
                                                        } catch (ClassNotFoundException e) {
                                                            return false;
                                                        }
                                                    }
                                                }
                                                """,
                                        """
                                                class Parsers {
                                                    static boolean jackson1() {
                                                        try {
                                                            Class.forName(/*~~(Jackson 1 is optional in this module or one it depends on, most likely one of several JSON libraries, so the migration leaves the Jackson 1 adapter this loads in place: drop it, or keep it)~~>*/"org.codehaus.jackson.map.ObjectMapper");
                                                            return true;
                                                        } catch (ClassNotFoundException e) {
                                                            return false;
                                                        }
                                                    }
                                                }
                                                """
                                )
                        ),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-lib</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.google.code.gson</groupId>
                                                    <artifactId>gson</artifactId>
                                                    <version>2.10.1</version>
                                                    <optional>true</optional>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-lib</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.google.code.gson</groupId>
                                                    <artifactId>gson</artifactId>
                                                    <version>2.10.1</version>
                                                    <optional>true</optional>
                                                </dependency>
                                                <!--~~(This library offers Jackson 1 as an optional choice, most likely beside other JSON libraries, so the migration leaves this module and its Jackson 1 adapter on Jackson 1: drop Jackson 1 support, or keep it)~~>--><dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void parentManagingAnOptionalJackson1KeepsManagingIt() {
        rewriteRun(
                // As in jsonpath-debs and rest-assert, the optional Jackson 1 takes its version from the parent, and in
                // rest-assert another module brings it to the optional one's adapter for its tests
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>parent</artifactId>
                                    <version>1</version>
                                    <packaging>pom</packaging>
                                    <modules>
                                        <module>my-lib</module>
                                        <module>my-lib-tests</module>
                                    </modules>
                                    <properties>
                                        <jackson.version>1.9.13</jackson.version>
                                    </properties>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>org.codehaus.jackson</groupId>
                                                <artifactId>jackson-mapper-asl</artifactId>
                                                <version>${jackson.version}</version>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                </project>
                                """
                ),
                mavenProject("my-lib",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Jackson1Parser {
                                            Object parse(String json) throws Exception {
                                                return new ObjectMapper().readValue(json, Object.class);
                                            }
                                        }
                                        """,
                                """
                                        /*~~(Jackson 1 is optional in this module or one it depends on, most likely one of several JSON libraries, so the migration leaves this file on Jackson 1: drop it, or keep it)~~>*/import org.codehaus.jackson.map.ObjectMapper;

                                        class Jackson1Parser {
                                            Object parse(String json) throws Exception {
                                                return new ObjectMapper().readValue(json, Object.class);
                                            }
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <artifactId>my-lib</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <artifactId>my-lib</artifactId>
                                            <dependencies>
                                                <!--~~(This library offers Jackson 1 as an optional choice, most likely beside other JSON libraries, so the migration leaves this module and its Jackson 1 adapter on Jackson 1: drop Jackson 1 support, or keep it)~~>--><dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                ),
                mavenProject("my-lib-tests",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <artifactId>my-lib-tests</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>my-lib</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <!-- Brings my-lib's adapter its Jackson 1 in the tests -->
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <scope>test</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void moduleBesideAnOptionalJackson1GetsAVersionItsParentNoLongerManages() {
        rewriteRun(
                // The parent stays on Jackson 1 for the module that declares it optional, so the other module's swapped
                // jackson-databind can't take its version from the parent
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>parent</artifactId>
                                    <version>1</version>
                                    <packaging>pom</packaging>
                                    <modules>
                                        <module>my-lib</module>
                                        <module>my-app</module>
                                    </modules>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>org.codehaus.jackson</groupId>
                                                <artifactId>jackson-mapper-asl</artifactId>
                                                <version>1.9.13</version>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                </project>
                                """
                ),
                mavenProject("my-lib",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Jackson1Parser {
                                            Object parse(String json) throws Exception {
                                                return new ObjectMapper().readValue(json, Object.class);
                                            }
                                        }
                                        """,
                                spec -> spec.after(actual -> actual)
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <artifactId>my-lib</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                ),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Parser {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Parser {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <artifactId>my-app</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom)
                                        .containsOnlyOnce("<artifactId>jackson-databind</artifactId>")
                                        .containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>").actual())
                        )
                )
        );
    }

    @Test
    void jacksonDatatypeJodaNeedingANewerJodaTimeThanTheParentPinsIsMarked() {
        rewriteRun(
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                // As in meteo, whose parent pins joda-time 2.0 and checks the versions of the dependencies in the build
                mavenProject("core",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;
                                        import org.joda.time.DateTime;

                                        class Events {
                                            ObjectMapper mapper = new ObjectMapper();
                                            DateTime at;
                                        }
                                        """,
                                spec -> spec.after(actual -> actual)
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>com.ning</groupId>
                                                <artifactId>metrics.base-pom</artifactId>
                                                <version>0.0.20</version>
                                            </parent>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>core</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom).containsPattern("<!--~~\\(jackson-datatype-joda 2\\.\\d+\\.\\d+ depends on joda-time [\\d.]+, " +
                                        "but this module resolves joda-time 2\\.0, [^)]*\\)~~>--><dependency>\\s*" +
                                        "<groupId>com\\.fasterxml\\.jackson\\.datatype</groupId>\\s*" +
                                        "<artifactId>jackson-datatype-joda</artifactId>").actual())
                        )
                )
        );
    }

    @Test
    void jacksonDatatypeJodaNeedingANewerJodaTimeIsNotMarkedWhereTheBuildChecksNoVersions() {
        rewriteRun(
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                // As in openmrs-module-htmlformentry, whose management pins joda-time 2.12.5 and whose build checks no
                // dependency versions, so the pinned joda-time resolves and its tests pass
                mavenProject("api",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;
                                        import org.joda.time.DateTime;

                                        class Events {
                                            ObjectMapper mapper = new ObjectMapper();
                                            DateTime at;
                                        }
                                        """,
                                spec -> spec.after(actual -> actual)
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>api</artifactId>
                                            <version>1</version>
                                            <dependencyManagement>
                                                <dependencies>
                                                    <dependency>
                                                        <groupId>joda-time</groupId>
                                                        <artifactId>joda-time</artifactId>
                                                        <version>2.12.5</version>
                                                    </dependency>
                                                </dependencies>
                                            </dependencyManagement>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom).contains("<artifactId>jackson-datatype-joda</artifactId>").doesNotContain("~~").actual())
                        )
                )
        );
    }

    @Test
    void withCallInScalaIsMarked() {
        rewriteRun(
                spec -> spec.parser(ScalaParser.builder().classpathFromResource(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"))
                        .typeValidationOptions(TypeValidation.none())
                        .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                // As in thron-sdk-java, where Scala's `with` keyword leaves a plain call of it not compiling
                //language=scala
                scala(
                        """
                                import org.codehaus.jackson.map.ObjectMapper
                                import java.text.SimpleDateFormat

                                object JacksonConfigurator {
                                  val mapper: ObjectMapper = {
                                    val m = new ObjectMapper()
                                    val sc = m.getSerializationConfig.withDateFormat(new SimpleDateFormat("yyyy-MM-dd"))
                                    m.setSerializationConfig(sc)
                                    m
                                  }
                                }
                                """,
                        spec -> spec.after(actual -> assertThat(actual).containsPattern("/\\*~~\\(Scala reserves `with` as a keyword[^)]*\\)~~>\\*/m\\.getSerializationConfig\\.with\\(").actual())
                )
        );
    }

    @Test
    void customSerializerFactoryOfAnOptionalJackson1AdapterStaysOnJackson1() {
        rewriteRun(
                // Every recipe of the migration leaves such a module alone, those that move Jackson 1 code of their own too
                mavenProject("my-lib",
                        //language=java
                        srcMainJava(
                                java(
                                        """
                                                import org.codehaus.jackson.map.ObjectMapper;
                                                import org.codehaus.jackson.map.ser.CustomSerializerFactory;
                                                import org.codehaus.jackson.map.ser.ToStringSerializer;

                                                class Jackson1Mapper {
                                                    static ObjectMapper mapper() {
                                                        ObjectMapper objectMapper = new ObjectMapper();
                                                        CustomSerializerFactory serializerFactory = new CustomSerializerFactory();
                                                        serializerFactory.addSpecificMapping(Long.class, ToStringSerializer.instance);
                                                        objectMapper.setSerializerFactory(serializerFactory);
                                                        return objectMapper;
                                                    }
                                                }
                                                """,
                                        """
                                                %1$simport org.codehaus.jackson.map.ObjectMapper;
                                                %1$simport org.codehaus.jackson.map.ser.CustomSerializerFactory;
                                                %1$simport org.codehaus.jackson.map.ser.ToStringSerializer;

                                                class Jackson1Mapper {
                                                    static ObjectMapper mapper() {
                                                        ObjectMapper objectMapper = new ObjectMapper();
                                                        CustomSerializerFactory serializerFactory = new CustomSerializerFactory();
                                                        serializerFactory.addSpecificMapping(Long.class, ToStringSerializer.instance);
                                                        objectMapper.setSerializerFactory(serializerFactory);
                                                        return objectMapper;
                                                    }
                                                }
                                                """.formatted("/*~~(Jackson 1 is optional in this module or one it depends on, most likely one of several JSON libraries, so the migration leaves this file on Jackson 1: drop it, or keep it)~~>*/")
                                )
                        ),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-lib</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                    <optional>true</optional>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                )
        );
    }

    @Test
    void propertyNamingStrategyKeepsItsNamesBelowJackson27() {
        rewriteRun(
                spec -> spec.typeValidationOptions(TypeValidation.none())
                        .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;
                                        import com.fasterxml.jackson.databind.PropertyNamingStrategy;

                                        class Test {
                                            ObjectMapper snake() {
                                                return new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategy.CAMEL_CASE_TO_LOWER_CASE_WITH_UNDERSCORES);
                                            }
                                            ObjectMapper lower() {
                                                return new ObjectMapper().setPropertyNamingStrategy(new PropertyNamingStrategy.LowerCaseWithUnderscoresStrategy());
                                            }
                                            static class Upper extends PropertyNamingStrategy.PropertyNamingStrategyBase {
                                                @Override
                                                public String translate(String name) {
                                                    return name.toUpperCase();
                                                }
                                            }
                                        }
                                        """
                        )),
                        // Spring Boot 1.3 manages jackson-databind 2.6
                        pomXml(bootParentWithJackson1("1.3.8.RELEASE"), spec -> spec.after(actual -> actual))
                )
        );
    }

    @Test
    void propertyNamingStrategiesWhereDeclaredJackson2Below212IsMergedIntoTheSwappedOne() {
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1, spec -> spec.after(actual -> assertThat(actual).contains("PropertyNamingStrategies.SNAKE_CASE",
                                "PropertyNamingStrategies.SnakeCaseStrategy", "PropertyNamingStrategies.NamingBase").actual()))),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.6.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual).doesNotContain("2.6.7").actual())
                        )
                )
        );
    }

    @Test
    void propertyNamingStrategiesWhereAModuleIsAlignedWithASiblingMovingToTheNewestJackson2() {
        rewriteRun(
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>parent</artifactId>
                                    <version>1</version>
                                    <packaging>pom</packaging>
                                    <modules>
                                        <module>m</module>
                                        <module>c</module>
                                    </modules>
                                </project>
                                """
                ),
                mavenProject("m",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <modelVersion>4.0.0</modelVersion>
                                            <artifactId>m</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.sun.jersey</groupId>
                                                    <artifactId>jersey-json</artifactId>
                                                    <version>1.19</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                ),
                mavenProject("c",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1, spec -> spec.after(actual -> assertThat(actual).contains("PropertyNamingStrategies.SNAKE_CASE",
                                "PropertyNamingStrategies.SnakeCaseStrategy", "PropertyNamingStrategies.NamingBase").actual()))),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <modelVersion>4.0.0</modelVersion>
                                            <artifactId>c</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>m</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.swagger</groupId>
                                                    <artifactId>swagger-core</artifactId>
                                                    <version>1.5.20</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // c takes the newest jackson-databind that m gets, and is aligned with it
                                spec -> spec.after(actual -> assertThat(actual).contains("<artifactId>jackson-annotations</artifactId>").actual())
                        )
                )
        );
    }

    @Test
    void propertyNamingStrategiesWhereTheModuleGetsTheNewestJackson2() {
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(NAMING_STRATEGIES_OF_JACKSON_1, spec -> spec.after(actual -> assertThat(actual).contains("PropertyNamingStrategies.SNAKE_CASE",
                                "PropertyNamingStrategies.SnakeCaseStrategy", "PropertyNamingStrategies.NamingBase").actual()))),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.9.10</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                )
        );
    }

    @Test
    void copyOfJackson1SourceAndTheCodeThatUsesItStayOnJackson1AndAreMarked() {
        rewriteRun(
                // As in WorldWindJava, an Ant build with Jackson 1's source copied in and no Jackson 1 artifact
                //language=java
                java(
                        """
                                package org.codehaus.jackson.util;

                                import org.codehaus.jackson.JsonParser;

                                public class JsonParserDelegate {
                                    protected JsonParser delegate;

                                    public JsonParserDelegate(JsonParser d) {
                                        delegate = d;
                                    }
                                }
                                """,
                        """
                                /*~~(This is a copy of Jackson 1's own source, which the migration leaves in place, though it no longer compiles where it needs the Jackson 1 artifacts the migration removes: remove it, or port what it changes to Jackson 2 by hand)~~>*/package org.codehaus.jackson.util;

                                import org.codehaus.jackson.JsonParser;

                                public class JsonParserDelegate {
                                    protected JsonParser delegate;

                                    public JsonParserDelegate(JsonParser d) {
                                        delegate = d;
                                    }
                                }
                                """,
                        spec -> spec.path("src/org/codehaus/jackson/util/JsonParserDelegate.java")
                ),
                //language=java
                java(
                        """
                                package gov.nasa.json;

                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.util.JsonParserDelegate;

                                class Lenient extends JsonParserDelegate {
                                    Lenient(JsonParser d) {
                                        super(d);
                                    }
                                }
                                """,
                        """
                                package gov.nasa.json;

                                /*~~(This file uses a copy of Jackson 1's own source, which the migration leaves in place, so it leaves this file on Jackson 1 too)~~>*/import org.codehaus.jackson.JsonParser;
                                /*~~(This file uses a copy of Jackson 1's own source, which the migration leaves in place, so it leaves this file on Jackson 1 too)~~>*/import org.codehaus.jackson.util.JsonParserDelegate;

                                class Lenient extends JsonParserDelegate {
                                    Lenient(JsonParser d) {
                                        super(d);
                                    }
                                }
                                """,
                        spec -> spec.path("src/gov/nasa/json/Lenient.java")
                )
        );
    }

    @Test
    void privateFieldWithoutGetterStaysInTheJson() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                public class Probe {
                                    @JsonSerialize(include = JsonSerialize.Inclusion.NON_NULL)
                                    private String hidden;
                                    public String visible;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonInclude;
                                import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                public class Probe {
                                    @JsonInclude(value = JsonInclude.Include.NON_NULL)
                                    @JsonSerialize
                                    private String hidden;
                                    public String visible;
                                }
                                """
                )
        );
    }

    @Test
    void propertyOrderKeepsItsFormatting() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.annotate.JsonPropertyOrder;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;
                                import org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion;

                                @JsonPropertyOrder({ "access_token", "refresh_token" })
                                @JsonSerialize(include = Inclusion.NON_EMPTY)
                                public class AccessToken {
                                    public String access_token;
                                    public String refresh_token;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonInclude;
                                import com.fasterxml.jackson.annotation.JsonPropertyOrder;

                                @JsonInclude(value = JsonInclude.Include.NON_EMPTY)
                                @JsonPropertyOrder({ "access_token", "refresh_token" })
                                public class AccessToken {
                                    public String access_token;
                                    public String refresh_token;
                                }
                                """
                )
        );
    }

    @Test
    void streamingAndMapperTypes() {
        rewriteRun(
                // the calls keep the exceptions their Jackson 1 methods declare, where a parse against Jackson 2 gives that method's own
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder()
                        .parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonFactory;
                                import org.codehaus.jackson.JsonParser;
                                import org.codehaus.jackson.annotate.JsonAutoDetect;
                                import org.codehaus.jackson.annotate.JsonMethod;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonView;
                                import org.codehaus.jackson.type.JavaType;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.util.List;

                                class Test {
                                    @JsonView(Test.class)
                                    String name;

                                    void configure(ObjectMapper mapper) throws Exception {
                                        mapper.setVisibility(JsonMethod.FIELD, JsonAutoDetect.Visibility.ANY);
                                        JsonFactory factory = mapper.getJsonFactory();
                                        factory.enableParserFeature(JsonParser.Feature.ALLOW_COMMENTS);
                                        JsonParser parser = factory.createJsonParser("{}");
                                        parser.disableFeature(JsonParser.Feature.AUTO_CLOSE_SOURCE);
                                        String json = mapper.defaultPrettyPrintingWriter().writeValueAsString(name);
                                        JavaType type = mapper.getTypeFactory().constructType(String.class);
                                        TypeReference<List<String>> reference = new TypeReference<List<String>>() {
                                        };
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonAutoDetect;
                                import com.fasterxml.jackson.annotation.JsonView;
                                import com.fasterxml.jackson.annotation.PropertyAccessor;
                                import com.fasterxml.jackson.core.JsonFactory;
                                import com.fasterxml.jackson.core.JsonParser;
                                import com.fasterxml.jackson.core.type.TypeReference;
                                import com.fasterxml.jackson.databind.JavaType;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import java.util.List;

                                class Test {
                                    @JsonView(Test.class)
                                    String name;

                                    void configure(ObjectMapper mapper) throws Exception {
                                        mapper.setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY);
                                        JsonFactory factory = mapper.getFactory();
                                        factory.enable(JsonParser.Feature.ALLOW_COMMENTS);
                                        JsonParser parser = factory.createParser("{}");
                                        parser.disable(JsonParser.Feature.AUTO_CLOSE_SOURCE);
                                        String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(name);
                                        JavaType type = mapper.getTypeFactory().constructType(String.class);
                                        TypeReference<List<String>> reference = new TypeReference<List<String>>() {
                                        };
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void relocatedSerializerBaseClasses() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.deser.StdDeserializer;
                                import org.codehaus.jackson.map.ser.std.SerializerBase;

                                class Money {
                                    abstract static class Serializer extends SerializerBase<Money> {
                                        Serializer() {
                                            super(Money.class);
                                        }
                                    }

                                    abstract static class Deserializer extends StdDeserializer<Money> {
                                        Deserializer() {
                                            super(Money.class);
                                        }
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
                                import com.fasterxml.jackson.databind.ser.std.StdSerializer;

                                class Money {
                                    abstract static class Serializer extends StdSerializer<Money> {
                                        Serializer() {
                                            super(Money.class);
                                        }
                                    }

                                    abstract static class Deserializer extends StdDeserializer<Money> {
                                        Deserializer() {
                                            super(Money.class);
                                        }
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void nestedTypesRelocatedOutOfTheirOuterType() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.deser.std.StdDeserializer;
                                import org.codehaus.jackson.map.ser.StdSerializers;

                                class Test {
                                    StdDeserializer.BigDecimalDeserializer deserializer = new StdDeserializer.BigDecimalDeserializer();
                                    StdSerializers.BooleanSerializer serializer = new StdSerializers.BooleanSerializer(true);
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.deser.std.NumberDeserializers;
                                import com.fasterxml.jackson.databind.ser.std.BooleanSerializer;

                                class Test {
                                    NumberDeserializers.BigDecimalDeserializer deserializer = new NumberDeserializers.BigDecimalDeserializer();
                                    BooleanSerializer serializer = new BooleanSerializer(true);
                                }
                                """
                )
        );
    }

    @Test
    void wildcardImport() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.*;

                                class Test {
                                    ObjectMapper mapper;
                                    JsonSerializer<String> serializer;
                                    TypeSerializer typeSerializer;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonSerializer;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.jsontype.TypeSerializer;

                                class Test {
                                    ObjectMapper mapper;
                                    JsonSerializer<String> serializer;
                                    TypeSerializer typeSerializer;
                                }
                                """
                )
        );
    }

    @Test
    void everyTargetTypeExistsInJackson2() throws Exception {
        assertTargetTypesExist("org.openrewrite.java.jackson.CodehausClassesToFasterXML", 300,
                "jackson-annotations-2", "jackson-core-2", "jackson-databind-2", "jackson-module-jaxb-annotations");
    }

    @Test
    void everyCompanionModuleTargetTypeExistsInJackson2() throws Exception {
        assertTargetTypesExist("org.openrewrite.java.jackson.CodehausModulesToFasterXML", 24,
                "jackson-jaxrs-base", "jackson-jaxrs-json-provider", "jackson-module-jaxb-annotations",
                "jackson-dataformat-smile-2", "jackson-module-mrbean");
    }

    @Test
    void everyJodaTargetTypeExistsInJackson2() throws Exception {
        assertTargetTypesExist("org.openrewrite.java.jackson.codehaus.MigrateJodaSerializers", 7,
                "jackson-datatype-joda");
    }

    private static void assertTargetTypesExist(String recipe, int atLeast, String... artifacts) throws Exception {
        List<String> types = targetTypes(fromRuntimeClasspath(recipe)).toList();
        assertThat(types).hasSizeGreaterThanOrEqualTo(atLeast);
        var jars = JavaParser.dependenciesFromResources(new InMemoryExecutionContext(), artifacts);
        URL[] jackson2 = new URL[jars.size()];
        for (var i = 0; i < jars.size(); i++) {
            jackson2[i] = jars.get(i).toUri().toURL();
        }
        try (var loader = new URLClassLoader(jackson2, null)) {
            assertThat(types).filteredOn(type -> loader.getResource(type.replace('.', '/') + ".class") == null).isEmpty();
        }
    }

    private static Stream<String> targetTypes(Recipe recipe) {
        if (recipe instanceof Recipe.DelegatingRecipe delegatingRecipe) {
            return targetTypes(delegatingRecipe.getDelegate());
        }
        return recipe instanceof ChangeType changeType ?
                Stream.of(changeType.getNewFullyQualifiedTypeName()) :
                recipe.getRecipeList().stream().flatMap(CodehausToFasterXMLTest::targetTypes);
    }

    @Test
    void jsonSerializeWithoutArgumentsKeepsThePrivateFieldAProperty() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.annotate.JsonSerialize;

                                class Test {
                                    @JsonSerialize
                                    private String field;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                class Test {
                                    @JsonSerialize
                                    private String field;
                                }
                                """
                )
        );
    }

    @Test
    void dataInputStreamStaysOnTheStreamOverload() {
        rewriteRun(
                // the call keeps the exceptions its Jackson 1 method declares, where a parse against Jackson 2 gives that method's own
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                import java.io.DataInputStream;
                                import java.io.IOException;

                                class Streams {
                                    String read(ObjectMapper mapper, DataInputStream in) throws IOException {
                                        return mapper.readValue(in, String.class);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import java.io.DataInputStream;
                                import java.io.IOException;
                                import java.io.InputStream;

                                class Streams {
                                    String read(ObjectMapper mapper, DataInputStream in) throws IOException {
                                        return mapper.readValue((InputStream) in, String.class);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void streamsOfOtherLibrariesThatAreAlsoDataStreamsAreCast() {
        rewriteRun(
                // the calls keep the exceptions their Jackson 1 methods declare, where a parse against Jackson 2 gives those methods' own
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                // Netty's ByteBufOutputStream and ChannelBufferInputStream are streams that also implement DataOutput and
                // DataInput, which nicksellen/reka and cgbystrom/sockjs-netty pass to Jackson
                //language=java
                java(
                        """
                                package io.netty.buffer;

                                import java.io.DataOutput;
                                import java.io.OutputStream;

                                public abstract class ByteBufOutputStream extends OutputStream implements DataOutput {
                                }
                                """
                ),
                //language=java
                java(
                        """
                                package org.jboss.netty.buffer;

                                import java.io.DataInput;
                                import java.io.InputStream;

                                public abstract class ChannelBufferInputStream extends InputStream implements DataInput {
                                }
                                """
                ),
                //language=java
                java(
                        """
                                import io.netty.buffer.ByteBufOutputStream;
                                import org.codehaus.jackson.JsonEncoding;
                                import org.codehaus.jackson.JsonFactory;
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.jboss.netty.buffer.ChannelBufferInputStream;

                                import java.io.IOException;

                                class Codec {
                                    JsonGenerator writer(JsonFactory factory, ByteBufOutputStream out) throws IOException {
                                        return factory.createJsonGenerator(out, JsonEncoding.UTF8);
                                    }

                                    String[] read(ObjectMapper mapper, ChannelBufferInputStream in) throws IOException {
                                        return mapper.readValue(in, String[].class);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.core.JsonEncoding;
                                import com.fasterxml.jackson.core.JsonFactory;
                                import com.fasterxml.jackson.core.JsonGenerator;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import io.netty.buffer.ByteBufOutputStream;
                                import org.jboss.netty.buffer.ChannelBufferInputStream;

                                import java.io.IOException;
                                import java.io.InputStream;
                                import java.io.OutputStream;

                                class Codec {
                                    JsonGenerator writer(JsonFactory factory, ByteBufOutputStream out) throws IOException {
                                        return factory.createGenerator((OutputStream) out, JsonEncoding.UTF8);
                                    }

                                    String[] read(ObjectMapper mapper, ChannelBufferInputStream in) throws IOException {
                                        return mapper.readValue((InputStream) in, String[].class);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void classNamesInStringsOfFilesWithoutJackson1Types() {
        rewriteRun(
                // yadickson/jsonpath-debs loads Jackson 1 by name, which fails once the migration takes it off the classpath
                //language=java
                java(
                        """
                                class JsonProviders {
                                    boolean jacksonPresent() {
                                        try {
                                            Class.forName("org.codehaus.jackson.map.ObjectMapper");
                                            return true;
                                        } catch (ClassNotFoundException e) {
                                            return false;
                                        }
                                    }
                                }
                                """,
                        """
                                class JsonProviders {
                                    boolean jacksonPresent() {
                                        try {
                                            Class.forName("com.fasterxml.jackson.databind.ObjectMapper");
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
    void bareFullyQualifiedJsonSerializeMovesToJackson2() {
        rewriteRun(
                // Jackson 2's @JsonSerialize also makes a private field a property, as Jackson 1's did
                //language=java
                java(
                        """
                                class Bean {
                                    @org.codehaus.jackson.map.annotate.JsonSerialize
                                    private String field;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                class Bean {
                                    @JsonSerialize
                                    private String field;
                                }
                                """
                )
        );
    }

    @Test
    void jodaModuleIsRegisteredOnMappersOfModuleThatDependsOnJoda() {
        rewriteRun(
                // ChangeType leaves Jackson 1's exceptions among those the method type says writeValueAsString throws
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;
                                        import org.joda.time.DateTime;

                                        class Mapper {
                                            private static final ObjectMapper MAPPER = new ObjectMapper();

                                            String write(DateTime value) throws Exception {
                                                return MAPPER.writeValueAsString(value);
                                            }
                                        }
                                        """,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;
                                        import com.fasterxml.jackson.datatype.joda.JodaModule;
                                        import org.joda.time.DateTime;

                                        class Mapper {
                                            private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JodaModule());

                                            String write(DateTime value) throws Exception {
                                                return MAPPER.writeValueAsString(value);
                                            }
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                    <version>2.12.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual).contains("<artifactId>jackson-databind</artifactId>", "<artifactId>jackson-datatype-joda</artifactId>")
                                        .doesNotContain("org.codehaus.jackson").actual()))
                )
        );
    }

    @Test
    void treeReadsAndFactoryMethodsWithJackson2Names() {
        rewriteRun(
                // the renamed treeToValue keeps the JsonNode parameter of Jackson 1's readValue, where Jackson 2's takes a TreeNode
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import java.io.File;

                                import org.codehaus.jackson.JsonEncoding;
                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Test {
                                    String[] read(ObjectMapper mapper, JsonNode node, File file) throws Exception {
                                        JsonGenerator generator = mapper.getJsonFactory().createJsonGenerator(file, JsonEncoding.UTF8);
                                        return mapper.readValue(node, String[].class);
                                    }
                                }
                                """,
                        """
                                import java.io.File;

                                import com.fasterxml.jackson.core.JsonEncoding;
                                import com.fasterxml.jackson.core.JsonGenerator;
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    String[] read(ObjectMapper mapper, JsonNode node, File file) throws Exception {
                                        JsonGenerator generator = mapper.getFactory().createGenerator(file, JsonEncoding.UTF8);
                                        return mapper.treeToValue(node, String[].class);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void treeReadAsJavaTypeUsesReaderFor() {
        // not treeToValue(TreeNode, JavaType), which Jackson 2 only added in 2.13
        rewriteRun(
                // ChangeType leaves Jackson 1's JsonProcessingException among the exceptions the method type says it throws
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.JavaType;

                                class Test {
                                    Object read(ObjectMapper mapper, JsonNode node) throws java.io.IOException {
                                        JavaType type = mapper.getTypeFactory().constructType(String.class);
                                        return mapper.readValue(node, type);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JavaType;
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    Object read(ObjectMapper mapper, JsonNode node) throws java.io.IOException {
                                        JavaType type = mapper.getTypeFactory().constructType(String.class);
                                        return mapper.readerFor(type).readValue(node);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void treeReadAsTypeReferenceKeepsCheckedIOException() {
        rewriteRun(
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import java.io.IOException;
                                import java.util.Collections;
                                import java.util.List;

                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                class Test {
                                    List<String> read(ObjectMapper mapper, JsonNode node) {
                                        try {
                                            List<String> names = mapper.readValue(node, new TypeReference<List<String>>() {});
                                            return names;
                                        } catch (IOException e) {
                                            return Collections.emptyList();
                                        }
                                    }
                                }
                                """,
                        """
                                import java.io.IOException;
                                import java.util.Collections;
                                import java.util.List;

                                import com.fasterxml.jackson.core.type.TypeReference;
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    List<String> read(ObjectMapper mapper, JsonNode node) {
                                        try {
                                            List<String> names = mapper.readerFor(new TypeReference<List<String>>() {}).readValue(node);
                                            return names;
                                        } catch (IOException e) {
                                            return Collections.emptyList();
                                        }
                                    }
                                }
                                """,
                        spec -> spec.afterRecipe(cu -> {
                            // The read the try block holds still throws the IOException its catch clause names
                            var reads = new JavaIsoVisitor<List<String>>() {
                                @Override
                                public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, List<String> found) {
                                    if ("readValue".equals(method.getSimpleName())) {
                                        assertThat(method.getMethodType()).isNotNull();
                                        assertThat(method.getMethodType().getThrownExceptions())
                                                .anyMatch(e -> TypeUtils.isAssignableTo("java.io.IOException", e));
                                        found.add(method.toString());
                                    }
                                    return super.visitMethodInvocation(method, found);
                                }
                            }.reduce(cu, new ArrayList<String>());
                            assertThat(reads).hasSize(1);
                        })
                )
        );
    }

    @Test
    void settingsOfOneDirectionStayOnItAndWriteNullPropertiesBecomesInclusion() {
        rewriteRun(
                // the rewritten calls keep the method types of Jackson 1's config methods, which Jackson 2 overloads
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;

                                import java.text.SimpleDateFormat;

                                class Test {
                                    void configure(ObjectMapper mapper) {
                                        mapper.getDeserializationConfig().setDateFormat(new SimpleDateFormat("yyyy-MM-dd"));
                                        mapper.configure(DeserializationConfig.Feature.AUTO_DETECT_FIELDS, false);
                                        mapper.configure(SerializationConfig.Feature.WRITE_NULL_PROPERTIES, false);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonInclude;
                                import com.fasterxml.jackson.databind.MapperFeature;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import java.text.SimpleDateFormat;

                                class Test {
                                    void configure(ObjectMapper mapper) {
                                        mapper.setConfig(mapper.getDeserializationConfig().with(new SimpleDateFormat("yyyy-MM-dd")));
                                        mapper.setConfig(mapper.getDeserializationConfig().without(MapperFeature.AUTO_DETECT_FIELDS));
                                        mapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void staticTypeFactoryMethodsBecomeInstanceMethods() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.type.TypeFactory;
                                import org.codehaus.jackson.type.JavaType;

                                import java.util.List;

                                class Types {
                                    JavaType list = TypeFactory.collectionType(List.class, String.class);
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JavaType;
                                import com.fasterxml.jackson.databind.type.TypeFactory;

                                import java.util.List;

                                class Types {
                                    JavaType list = TypeFactory.defaultInstance().constructCollectionType(List.class, String.class);
                                }
                                """
                )
        );
    }

    @Test
    void explicitTypeArgumentsOfReadValueOfTreeAreKept() {
        rewriteRun(
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import java.util.List;

                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                class Test {
                                    int count(ObjectMapper mapper, JsonNode node) throws Exception {
                                        return mapper.<List<String>>readValue(node, new TypeReference<List<String>>() {}).size();
                                    }
                                }
                                """,
                        """
                                import java.util.List;

                                import com.fasterxml.jackson.core.type.TypeReference;
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    int count(ObjectMapper mapper, JsonNode node) throws Exception {
                                        return mapper.readerFor(new TypeReference<List<String>>() {}).<List<String>>readValue(node).size();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void objectNodePutOfNodeBecomesReplace() {
        rewriteRun(
                // the calls keep the method types of Jackson 1's ObjectNode, whose put of a value returns nothing
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;
                                import org.codehaus.jackson.node.ObjectNode;

                                import java.util.Map;

                                class Test {
                                    JsonNode copy(ObjectNode target, JsonNode value, Map<String, JsonNode> values, ObjectNode other) {
                                        target.put("name", "value");
                                        target.putAll(values);
                                        target.putAll(other);
                                        return target.put("node", value);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonNode;
                                import com.fasterxml.jackson.databind.node.ObjectNode;

                                import java.util.Map;

                                class Test {
                                    JsonNode copy(ObjectNode target, JsonNode value, Map<String, JsonNode> values, ObjectNode other) {
                                        target.put("name", "value");
                                        target.setAll(values);
                                        target.setAll(other);
                                        return target.replace("node", value);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void typesWhoseCounterpartIsDeprecatedAreMarked() {
        rewriteRun(
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.annotate.JsonSerialize;
                                import org.codehaus.jackson.map.ext.JodaSerializers;
                                import org.codehaus.jackson.xc.DomElementJsonSerializer;
                                import org.joda.time.DateMidnight;

                                class Test {
                                    @JsonSerialize(using = JodaSerializers.DateMidnightSerializer.class)
                                    DateMidnight day;

                                    DomElementJsonSerializer serializer = new DomElementJsonSerializer();
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.annotation.JsonSerialize;
                                import org.codehaus.jackson.map.ext.JodaSerializers;
                                import org.codehaus.jackson.xc.DomElementJsonSerializer;
                                import org.joda.time.DateMidnight;

                                class Test {
                                    @JsonSerialize(using = /*~~(Joda deprecated DateMidnight, and jackson-datatype-joda its serializers with it: hold the value in a LocalDate or DateTime, and register com.fasterxml.jackson.datatype.joda.JodaModule with ObjectMapper.registerModule)~~>*/JodaSerializers.DateMidnightSerializer.class)
                                    DateMidnight day;

                                    /*~~(Jackson 2 deprecated its counterpart in jackson-module-jaxb-annotations: write the DOM element with a serializer of your own, or as XML text with com.fasterxml.jackson.databind.ext.DOMSerializer, which changes the JSON)~~>*/DomElementJsonSerializer serializer = new /*~~(Jackson 2 deprecated its counterpart in jackson-module-jaxb-annotations: write the DOM element with a serializer of your own, or as XML text with com.fasterxml.jackson.databind.ext.DOMSerializer, which changes the JSON)~~>*/DomElementJsonSerializer();
                                }
                                """
                )
        );
    }

    @Test
    void callOfAnotherLibrarysJackson1ApiIsMarkedAfterTheMigration() {
        rewriteRun(
                // the marked call doesn't compile against the library, which ChangeType moves to Jackson 2 in the call's type
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build())
                        .parser(JavaParser.fromJavaVersion()
                                .classpathFromResources(new InMemoryExecutionContext(),
                                        "jackson-core-asl",
                                        "jackson-mapper-asl",
                                        "jackson-annotations-2",
                                        "jackson-core-2",
                                        "jackson-databind-2")
                                //language=java
                                .dependsOn("""
                                        package org.apache.avro;

                                        import org.codehaus.jackson.JsonNode;

                                        public class Schema {
                                            public JsonNode getJsonProp(String name) { return null; }
                                        }
                                        """)),
                //language=java
                java(
                        """
                                import org.apache.avro.Schema;
                                import org.codehaus.jackson.JsonNode;

                                class Props {
                                    JsonNode prop(Schema schema) {
                                        return schema.getJsonProp("x");
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.JsonNode;
                                import org.apache.avro.Schema;

                                class Props {
                                    JsonNode prop(Schema schema) {
                                        return /*~~(org.apache.avro.Schema.getJsonProp is declared with the Jackson 1 type org.codehaus.jackson.JsonNode, which stays Jackson 1 while the code around it moves to Jackson 2, so this code no longer compiles after the migration: upgrade the library that declares it to a version built on Jackson 2, or convert between the Jackson 1 and Jackson 2 types here, such as through their JSON text)~~>*/schema.getJsonProp("x");
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void readOfRawTypeReferenceIsCastToTheTypeItReturned() {
        rewriteRun(
                // ChangeType keeps the Jackson 1 signature's raw parameter and thrown exceptions in the moved call's type
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.type.TypeReference;

                                import java.io.IOException;

                                class PublicUtil {
                                    private static final ObjectMapper objectMapper = new ObjectMapper();

                                    public static <T> T strToObject(String str, TypeReference valueTypeRef) throws IOException {
                                        return objectMapper.readValue(str, valueTypeRef);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.core.type.TypeReference;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                import java.io.IOException;

                                class PublicUtil {
                                    private static final ObjectMapper objectMapper = new ObjectMapper();

                                    public static <T> T strToObject(String str, TypeReference valueTypeRef) throws IOException {
                                        return (T) objectMapper.readValue(str, valueTypeRef);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void dependencyClassBuiltOnJackson1IsMarkedAfterTheMigration() {
        rewriteRun(
                // the marked argument doesn't compile against Jackson 2's SimpleModule, which is what the marker is for
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build())
                        .parser(JavaParser.fromJavaVersion()
                                .classpathFromResources(new InMemoryExecutionContext(),
                                        "jackson-core-asl",
                                        "jackson-mapper-asl",
                                        "jackson-annotations-2",
                                        "jackson-core-2",
                                        "jackson-databind-2")
                                //language=java
                                .dependsOn(
                                        """
                                                package com.acme.lib;
                                                public class Route {}
                                                """,
                                        """
                                                package com.acme.lib;
                                                import org.codehaus.jackson.JsonParser;
                                                import org.codehaus.jackson.map.DeserializationContext;
                                                import org.codehaus.jackson.map.JsonDeserializer;
                                                public class RouteDeserializer extends JsonDeserializer<Route> {
                                                    @Override
                                                    public Route deserialize(JsonParser p, DeserializationContext ctxt) {
                                                        return null;
                                                    }
                                                }
                                                """
                                )),
                //language=java
                java(
                        """
                                import com.acme.lib.Route;
                                import com.acme.lib.RouteDeserializer;
                                import org.codehaus.jackson.Version;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.module.SimpleModule;

                                class Endpoints {
                                    void configure(ObjectMapper objectMapper) {
                                        SimpleModule module = new SimpleModule("RouteDeserializer", Version.unknownVersion());
                                        module.addDeserializer(Route.class, new RouteDeserializer());
                                        objectMapper.registerModule(module);
                                    }
                                }
                                """,
                        """
                                import com.acme.lib.Route;
                                import com.acme.lib.RouteDeserializer;
                                import com.fasterxml.jackson.core.Version;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.module.SimpleModule;

                                class Endpoints {
                                    void configure(ObjectMapper objectMapper) {
                                        SimpleModule module = new SimpleModule("RouteDeserializer", Version.unknownVersion());
                                        module.addDeserializer(Route.class, /*~~(com.acme.lib.RouteDeserializer is built on Jackson 1 (it extends org.codehaus.jackson.map.JsonDeserializer), and Jackson 2 can't use it: upgrade the dependency that declares it to a version built on Jackson 2, or replace it with a class of your own)~~>*/new RouteDeserializer());
                                        objectMapper.registerModule(module);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void featuresThatJackson2MovedToMapperFeature() {
        rewriteRun(
                // the configure calls keep the method types of Jackson 1's configure(Feature, boolean), which Jackson 2 overloads
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;

                                class Test {
                                    void configure(ObjectMapper mapper) {
                                        mapper.configure(SerializationConfig.Feature.AUTO_DETECT_GETTERS, false);
                                        mapper.configure(SerializationConfig.Feature.INDENT_OUTPUT, true);
                                        mapper.configure(DeserializationConfig.Feature.AUTO_DETECT_SETTERS, false);
                                        mapper.configure(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.DeserializationFeature;
                                import com.fasterxml.jackson.databind.MapperFeature;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;

                                class Test {
                                    void configure(ObjectMapper mapper) {
                                        mapper.setConfig(mapper.getSerializationConfig().without(MapperFeature.AUTO_DETECT_GETTERS));
                                        mapper.configure(SerializationFeature.INDENT_OUTPUT, true);
                                        mapper.setConfig(mapper.getDeserializationConfig().without(MapperFeature.AUTO_DETECT_SETTERS));
                                        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void configMutatorsBecomeJackson2MapperMethods() {
        rewriteRun(
                // the calls keep the method types of Jackson 1's ObjectMapper methods, which Jackson 2 overloads
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.DeserializationConfig;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializationConfig;

                                import java.io.OutputStream;
                                import java.text.SimpleDateFormat;

                                class Test {
                                    void read(String json) throws Exception {
                                        SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ");
                                        ObjectMapper objectMapper = new ObjectMapper();
                                        objectMapper.getSerializationConfig().setDateFormat(simpleDateFormat);
                                        objectMapper.getDeserializationConfig().disable(DeserializationConfig.Feature.FAIL_ON_UNKNOWN_PROPERTIES);
                                    }

                                    void write(OutputStream out, Object value) throws Exception {
                                        ObjectMapper mapper = new ObjectMapper();
                                        SerializationConfig serializationConfig = mapper.getSerializationConfig();
                                        serializationConfig.enable(SerializationConfig.Feature.WRITE_DATES_AS_TIMESTAMPS);
                                        serializationConfig.set(SerializationConfig.Feature.AUTO_DETECT_GETTERS, false);
                                        mapper.setSerializationConfig(serializationConfig);
                                        mapper.writeValue(out, value);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.DeserializationFeature;
                                import com.fasterxml.jackson.databind.MapperFeature;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializationFeature;

                                import java.io.OutputStream;
                                import java.text.SimpleDateFormat;

                                class Test {
                                    void read(String json) throws Exception {
                                        SimpleDateFormat simpleDateFormat = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ");
                                        ObjectMapper objectMapper = new ObjectMapper();
                                        objectMapper.setConfig(objectMapper.getSerializationConfig().with(simpleDateFormat));
                                        objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
                                    }

                                    void write(OutputStream out, Object value) throws Exception {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.enable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                                        mapper.setConfig(mapper.getSerializationConfig().without(MapperFeature.AUTO_DETECT_GETTERS));
                                        mapper.writeValue(out, value);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void mixInsOnOneMapperConfigAreMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                class JsonMetadataParser {
                                    private final ObjectMapper objectMapper = new ObjectMapper();

                                    JsonMetadataParser() {
                                        objectMapper.getDeserializationConfig().addMixInAnnotations(MetadataType.class, MetadataTypeMixin.class);
                                        objectMapper.getDeserializationConfig().addMixInAnnotations(ListMetadataType.class, ListMetadataTypeMixin.class);
                                    }

                                    static class MetadataType {}

                                    static class MetadataTypeMixin {}

                                    static class ListMetadataType {}

                                    static class ListMetadataTypeMixin {}
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class JsonMetadataParser {
                                    private final ObjectMapper objectMapper = new ObjectMapper();

                                    JsonMetadataParser() {
                                        /*~~(Jackson 2's DeserializationConfig is immutable and has no addMixInAnnotations: Jackson 2's mix-ins apply to serialization and deserialization alike, so where that is meant, call ObjectMapper.addMixIn(Class<?>, Class<?>) on the mapper)~~>*/objectMapper.getDeserializationConfig().addMixInAnnotations(MetadataType.class, MetadataTypeMixin.class);
                                        /*~~(Jackson 2's DeserializationConfig is immutable and has no addMixInAnnotations: Jackson 2's mix-ins apply to serialization and deserialization alike, so where that is meant, call ObjectMapper.addMixIn(Class<?>, Class<?>) on the mapper)~~>*/objectMapper.getDeserializationConfig().addMixInAnnotations(ListMetadataType.class, ListMetadataTypeMixin.class);
                                    }

                                    static class MetadataType {}

                                    static class MetadataTypeMixin {}

                                    static class ListMetadataType {}

                                    static class ListMetadataTypeMixin {}
                                }
                                """
                )
        );
    }

    @Test
    void configWithAnnotationIntrospectorSetOnMapper() {
        rewriteRun(
                // the renamed methods keep the parameter and return types of Jackson 1's setDeserializationConfig and withAnnotationIntrospector
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.AnnotationIntrospector;
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Test {
                                    void configure(ObjectMapper mapper, AnnotationIntrospector introspector) {
                                        mapper.setDeserializationConfig(mapper.getDeserializationConfig().withAnnotationIntrospector(introspector));
                                        mapper.setSerializationConfig(mapper.getSerializationConfig().withAnnotationIntrospector(introspector));
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.AnnotationIntrospector;
                                import com.fasterxml.jackson.databind.ObjectMapper;

                                class Test {
                                    void configure(ObjectMapper mapper, AnnotationIntrospector introspector) {
                                        mapper.setConfig(mapper.getDeserializationConfig().with(introspector));
                                        mapper.setConfig(mapper.getSerializationConfig().with(introspector));
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void companionModuleTypes() {
        rewriteRun(
                // the ObjectMapper move keeps the void that Jackson 1's registerModule returns, where Jackson 2's returns the mapper
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.jaxrs.JacksonJsonProvider;
                                import org.codehaus.jackson.jaxrs.JsonMappingExceptionMapper;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.mrbean.MrBeanModule;
                                import org.codehaus.jackson.smile.SmileFactory;
                                import org.codehaus.jackson.smile.SmileGenerator;

                                class Test {
                                    void configure() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new MrBeanModule());
                                        JacksonJsonProvider provider = new JacksonJsonProvider(mapper);
                                        Class<?> mapperClass = JsonMappingExceptionMapper.class;
                                        SmileFactory smile = new SmileFactory();
                                        smile.configure(SmileGenerator.Feature.WRITE_HEADER, true);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.dataformat.smile.SmileFactory;
                                import com.fasterxml.jackson.dataformat.smile.SmileGenerator;
                                import com.fasterxml.jackson.jaxrs.base.JsonMappingExceptionMapper;
                                import com.fasterxml.jackson.jaxrs.json.JacksonJsonProvider;
                                import com.fasterxml.jackson.module.mrbean.MrBeanModule;

                                class Test {
                                    void configure() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new MrBeanModule());
                                        JacksonJsonProvider provider = new JacksonJsonProvider(mapper);
                                        Class<?> mapperClass = JsonMappingExceptionMapper.class;
                                        SmileFactory smile = new SmileFactory();
                                        smile.configure(SmileGenerator.Feature.WRITE_HEADER, true);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void jodaSerializersInAnnotations() {
        rewriteRun(
                // the annotation attributes keep the type arguments of the Jackson 1 JsonSerializer and JsonDeserializer
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder()
                        .parserTypedTrees(ParserTypes.Erasure).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.annotate.JsonDeserialize;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;
                                import org.codehaus.jackson.map.ext.JodaDeserializers.LocalDateDeserializer;
                                import org.codehaus.jackson.map.ext.JodaSerializers.DateTimeSerializer;
                                import org.codehaus.jackson.map.ext.JodaSerializers.LocalDateSerializer;
                                import org.joda.time.DateTime;
                                import org.joda.time.LocalDate;

                                class Classified {
                                    @JsonSerialize(using = DateTimeSerializer.class)
                                    private DateTime created;

                                    @JsonSerialize(using = LocalDateSerializer.class)
                                    @JsonDeserialize(using = LocalDateDeserializer.class)
                                    private LocalDate day;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
                                import com.fasterxml.jackson.databind.annotation.JsonSerialize;
                                import com.fasterxml.jackson.datatype.joda.deser.LocalDateDeserializer;
                                import com.fasterxml.jackson.datatype.joda.ser.DateTimeSerializer;
                                import com.fasterxml.jackson.datatype.joda.ser.LocalDateSerializer;
                                import org.joda.time.DateTime;
                                import org.joda.time.LocalDate;

                                class Classified {
                                    @JsonSerialize(using = DateTimeSerializer.class)
                                    private DateTime created;

                                    @JsonSerialize(using = LocalDateSerializer.class)
                                    @JsonDeserialize(using = LocalDateDeserializer.class)
                                    private LocalDate day;
                                }
                                """
                )
        );
    }

    @Test
    void customSerializerFactoryToSimpleModule() {
        rewriteRun(
                // the ObjectMapper move keeps the void that Jackson 1's registerModule returns, and the calls keep the exceptions
                // their Jackson 1 methods declare
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import java.io.IOException;
                                import java.util.Date;

                                import org.codehaus.jackson.JsonGenerator;
                                import org.codehaus.jackson.map.JsonSerializer;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.SerializerProvider;
                                import org.codehaus.jackson.map.ser.CustomSerializerFactory;

                                class CustomObjectMapper extends ObjectMapper {
                                    CustomObjectMapper() {
                                        CustomSerializerFactory factory = new CustomSerializerFactory();
                                        factory.addGenericMapping(Date.class, new JsonSerializer<Date>() {
                                            @Override
                                            public void serialize(Date value, JsonGenerator gen, SerializerProvider provider) throws IOException {
                                                gen.writeNumber(value.getTime());
                                            }
                                        });
                                        this.setSerializerFactory(factory);
                                    }
                                }
                                """,
                        """
                                import java.io.IOException;
                                import java.util.Date;

                                import com.fasterxml.jackson.core.JsonGenerator;
                                import com.fasterxml.jackson.core.Version;
                                import com.fasterxml.jackson.databind.JsonSerializer;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.databind.SerializerProvider;
                                import com.fasterxml.jackson.databind.module.SimpleModule;

                                class CustomObjectMapper extends ObjectMapper {
                                    CustomObjectMapper() {
                                        SimpleModule factory = new SimpleModule("CustomObjectMapper", Version.unknownVersion());
                                        factory.addSerializer(Date.class, new JsonSerializer<Date>() {
                                            @Override
                                            public void serialize(Date value, JsonGenerator gen, SerializerProvider provider) throws IOException {
                                                gen.writeNumber(value.getTime());
                                            }
                                        });
                                        this.registerModule(factory);
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void jodaSerializersOnCustomSerializerFactoryToJodaModule() {
        rewriteRun(
                // the ObjectMapper move keeps the void that Jackson 1's registerModule returns
                spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.ext.JodaSerializers;
                                import org.codehaus.jackson.map.ser.CustomSerializerFactory;
                                import org.joda.time.DateTime;

                                class JsonConfig {
                                    ObjectMapper mapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        CustomSerializerFactory factory = new CustomSerializerFactory();
                                        factory.addSpecificMapping(DateTime.class, new JodaSerializers.DateTimeSerializer());
                                        mapper.setSerializerFactory(factory);
                                        return mapper;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.datatype.joda.JodaModule;

                                class JsonConfig {
                                    ObjectMapper mapper() {
                                        ObjectMapper mapper = new ObjectMapper();
                                        mapper.registerModule(new JodaModule());
                                        return mapper;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void springXmlBeanClass() {
        rewriteRun(
                //language=xml
                xml(
                        """
                                <beans xmlns="http://www.springframework.org/schema/beans"
                                       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                       xsi:schemaLocation="http://www.springframework.org/schema/beans https://www.springframework.org/schema/beans/spring-beans.xsd">
                                    <bean id="objectMapper" class="org.codehaus.jackson.map.ObjectMapper"/>
                                    <bean id="jsonFactory" class="org.codehaus.jackson.JsonFactory"/>
                                </beans>
                                """,
                        """
                                <beans xmlns="http://www.springframework.org/schema/beans"
                                       xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                                       xsi:schemaLocation="http://www.springframework.org/schema/beans https://www.springframework.org/schema/beans/spring-beans.xsd">
                                    <bean id="objectMapper" class="com.fasterxml.jackson.databind.ObjectMapper"/>
                                    <bean id="jsonFactory" class="com.fasterxml.jackson.core.JsonFactory"/>
                                </beans>
                                """
                )
        );
    }

    @Test
    void typesWithoutJackson2CounterpartKeepTheirNamesAndAreMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.ext.JodaSerializers;
                                import org.codehaus.jackson.map.ser.CustomSerializerFactory;

                                class Test {
                                    ObjectMapper mapper = new ObjectMapper();
                                    CustomSerializerFactory factory = new CustomSerializerFactory();
                                    Class<?> serializers = JodaSerializers.class;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import org.codehaus.jackson.map.ext.JodaSerializers;
                                import org.codehaus.jackson.map.ser.CustomSerializerFactory;

                                class Test {
                                    ObjectMapper mapper = new ObjectMapper();
                                    /*~~(Jackson 2 has no CustomSerializerFactory: add the serializers to a com.fasterxml.jackson.databind.module.SimpleModule with addSerializer and register it with ObjectMapper.registerModule; addSerializer also applies to subclasses, where addSpecificMapping did not, so override findSerializer of the module's SimpleSerializers to keep a mapping exact)~~>*/CustomSerializerFactory factory = new /*~~(Jackson 2 has no CustomSerializerFactory: add the serializers to a com.fasterxml.jackson.databind.module.SimpleModule with addSerializer and register it with ObjectMapper.registerModule; addSerializer also applies to subclasses, where addSpecificMapping did not, so override findSerializer of the module's SimpleSerializers to keep a mapping exact)~~>*/CustomSerializerFactory();
                                    Class<?> serializers = /*~~(Jackson 2 handles Joda types in jackson-datatype-joda: register com.fasterxml.jackson.datatype.joda.JodaModule with ObjectMapper.registerModule, or name its serializers in com.fasterxml.jackson.datatype.joda.ser and .deser)~~>*/JodaSerializers.class;
                                }
                                """
                )
        );
    }

    @Nested
    class ClassAnnotations {
        @Test
        void doublyAnnotatedWithJackson1AndJackson2TypeInfo() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    @org.codehaus.jackson.annotate.JsonTypeInfo(use = org.codehaus.jackson.annotate.JsonTypeInfo.Id.NAME)
                                    @org.codehaus.jackson.annotate.JsonSubTypes({@org.codehaus.jackson.annotate.JsonSubTypes.Type(value = Cat.class)})
                                    @com.fasterxml.jackson.annotation.JsonTypeInfo(use = com.fasterxml.jackson.annotation.JsonTypeInfo.Id.NAME)
                                    @com.fasterxml.jackson.annotation.JsonSubTypes({@com.fasterxml.jackson.annotation.JsonSubTypes.Type(value = Cat.class)})
                                    class Animal {
                                        @org.codehaus.jackson.annotate.JsonIgnore
                                        @com.fasterxml.jackson.annotation.JsonIgnore
                                        String secret;
                                    }
                                    class Cat extends Animal {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.annotation.JsonIgnore;
                                    import com.fasterxml.jackson.annotation.JsonSubTypes;
                                    import com.fasterxml.jackson.annotation.JsonTypeInfo;

                                    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME)
                                    @JsonSubTypes({@JsonSubTypes.Type(value = Cat.class)})
                                    class Animal {
                                        @JsonIgnore
                                        String secret;
                                    }
                                    class Cat extends Animal {
                                    }
                                    """
                    )
            );
        }

        @Test
        void retainOriginalAnnotationToo() {
            rewriteRun(
                    // the `using` argument keeps the codehaus attribute's `Class<? extends JsonSerializer<?>>`, where the fasterxml one bounds `Class` by the raw `JsonSerializer`
                    spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder()
                            .parserTypedTrees(ParserTypes.Erasure).build()),
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.map.annotate.JsonSerialize;
                                    import org.codehaus.jackson.map.JsonSerializer.None;
                                    import static org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion.NON_NULL;

                                    @JsonSerialize(include = NON_NULL, using = None.class)
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.annotation.JsonInclude;
                                    import com.fasterxml.jackson.databind.JsonSerializer.None;
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @JsonInclude(value = JsonInclude.Include.NON_NULL)
                                    @JsonSerialize(using = None.class)
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void retainOtherAnnotationArguments() {
            rewriteRun(
                    // the `using` argument keeps the codehaus attribute's `Class<? extends JsonSerializer<?>>`, where the fasterxml one bounds `Class` by the raw `JsonSerializer`
                    spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder()
                            .parserTypedTrees(ParserTypes.Erasure).build()),
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.map.annotate.JsonSerialize;
                                    import org.codehaus.jackson.map.JsonSerializer.None;

                                    @JsonSerialize(using = None.class)
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.databind.JsonSerializer.None;
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @JsonSerialize(using = None.class)
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void doublyAnnotatedCodehausIncludeExtractedToJsonInclude() {
            // Both codehaus and fasterxml `@JsonSerialize(include = NON_NULL)` on the same target.
            // The codehaus side's `include` is lifted into `@JsonInclude(NON_NULL)`, the now-empty
            // codehaus annotation is removed, and the fasterxml `@JsonSerialize(include = ...)`
            // is left for the Jackson 2-3 chain's `JsonSerializeIncludeToJsonInclude` to handle.
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.map.annotate.JsonSerialize;
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @org.codehaus.jackson.map.annotate.JsonSerialize(include = org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion.NON_NULL)
                                    @com.fasterxml.jackson.databind.annotation.JsonSerialize(include = com.fasterxml.jackson.databind.annotation.JsonSerialize.Inclusion.NON_NULL)
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.annotation.JsonInclude;
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @JsonInclude(value = JsonInclude.Include.NON_NULL)
                                    @JsonSerialize(include = JsonSerialize.Inclusion.NON_NULL)
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void doublyAnnotatedCodehausUsingTransferredBeforeRemove() {
            // Regression for the previous chain order: `RemoveDoublyAnnotatedCodehausAnnotations`
            // ran before `TransferJsonSerializeArgumentsFromCodehausToFasterXML`, which dropped the
            // codehaus annotation before its `using = ...` could be moved to the fasterxml side.
            // The reorder runs the transfer first.
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import com.fasterxml.jackson.databind.JsonSerializer.None;

                                    @org.codehaus.jackson.map.annotate.JsonSerialize(using = org.codehaus.jackson.map.JsonSerializer.None.class)
                                    @com.fasterxml.jackson.databind.annotation.JsonSerialize
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.databind.JsonSerializer;
                                    import com.fasterxml.jackson.databind.JsonSerializer.None;
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @JsonSerialize(using = JsonSerializer.None.class)
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void doublyAnnotatedCodehausAsAndTypingTransferredBeforeRemove() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import static org.codehaus.jackson.map.annotate.JsonSerialize.Typing.STATIC;

                                    @org.codehaus.jackson.map.annotate.JsonSerialize(as = String.class, keyAs = String.class, contentAs = String.class, typing = STATIC)
                                    @com.fasterxml.jackson.databind.annotation.JsonSerialize
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    import static com.fasterxml.jackson.databind.annotation.JsonSerialize.Typing.STATIC;

                                    @JsonSerialize(as = String.class, keyAs = String.class, contentAs = String.class, typing = STATIC)
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void doublyAnnotatedCodehausNoClassNotTransferred() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    @org.codehaus.jackson.map.annotate.JsonSerialize(as = org.codehaus.jackson.map.annotate.NoClass.class)
                                    @com.fasterxml.jackson.databind.annotation.JsonSerialize
                                    class Test {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.databind.annotation.JsonSerialize;

                                    @JsonSerialize
                                    class Test {
                                    }
                                    """
                    )
            );
        }

        @Test
        void staticImport() {
            //language=java
            rewriteRun(
                    java(
                            """
                                    import org.codehaus.jackson.map.annotate.JsonSerialize;
                                    import static org.codehaus.jackson.map.annotate.JsonSerialize.Inclusion.NON_NULL;

                                    @JsonSerialize(include = NON_NULL)
                                    class StaticImport {
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.annotation.JsonInclude;

                                    @JsonInclude(value = JsonInclude.Include.NON_NULL)
                                    class StaticImport {
                                    }
                                    """
                    )
            );
        }
    }

    @Test
    void replaceJsonValueAnnotation() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.annotate.JsonValue;

                                public enum TypeEnumWithValue {
                                    TYPE1(1, "Type A"), TYPE2(2, "Type 2");

                                    private Integer id;
                                    private String name;

                                    public TypeEnumWithValue(Integer id, String name) {
                                        this.id = id;
                                        this.name = name;
                                    }

                                    @JsonValue
                                    public String getName() {
                                        return name;
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonValue;

                                public enum TypeEnumWithValue {
                                    TYPE1(1, "Type A"), TYPE2(2, "Type 2");

                                    private Integer id;
                                    private String name;

                                    public TypeEnumWithValue(Integer id, String name) {
                                        this.id = id;
                                        this.name = name;
                                    }

                                    @JsonValue
                                    public String getName() {
                                        return name;
                                    }
                                }
                                """
                )
        );
    }

    @Issue("https://github.com/openrewrite/rewrite-jackson/issues/17")
    @Nested
    class AnnotationIntrospector {

        @Test
        void replaceWithSetConfigCallGeneric() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.map.AnnotationIntrospector;
                                    import org.codehaus.jackson.map.ObjectMapper;

                                    class Test {
                                        void method(ObjectMapper mapper, AnnotationIntrospector introspector) {
                                            mapper.getSerializationConfig().setAnnotationIntrospector(introspector);
                                        }
                                    }
                                    """,
                            """
                                    import com.fasterxml.jackson.databind.AnnotationIntrospector;
                                    import com.fasterxml.jackson.databind.ObjectMapper;

                                    class Test {
                                        void method(ObjectMapper mapper, AnnotationIntrospector introspector) {
                                            mapper.setConfig(mapper.getSerializationConfig().with(introspector));
                                        }
                                    }
                                    """
                    )
            );
        }

        @CsvSource(textBlock = """
                org.codehaus.jackson.xc.JaxbAnnotationIntrospector, com.fasterxml.jackson.module.jaxb.JaxbAnnotationIntrospector
                org.codehaus.jackson.map.introspect.JacksonAnnotationIntrospector, com.fasterxml.jackson.databind.introspect.JacksonAnnotationIntrospector
                org.codehaus.jackson.map.introspect.NopAnnotationIntrospector, com.fasterxml.jackson.databind.introspect.NopAnnotationIntrospector
                org.codehaus.jackson.map.AnnotationIntrospector.Pair, com.fasterxml.jackson.databind.introspect.AnnotationIntrospectorPair
                """)
        @ParameterizedTest
        void replaceWithSetConfigCallJaxB(String codehausClass, String fasterXmlClass) {
            rewriteRun(
                    spec -> {
                        if (fasterXmlClass.contains(".jaxb.")) {
                            // without the jaxb module on the classpath, the parser picks other overloads than the recipe types the calls with
                            spec.recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build());
                        }
                    },
                    //language=java
                    java(
                            """
                                    import org.codehaus.jackson.map.ObjectMapper;
                                    import %s;

                                    class Test {
                                        void method(ObjectMapper mapper, %s introspector) {
                                            mapper.getSerializationConfig().setAnnotationIntrospector(introspector);
                                        }
                                    }
                                    """.formatted(codehausClass, codehausClass.substring(codehausClass.lastIndexOf('.') + 1)),
                            """
                                    import com.fasterxml.jackson.databind.ObjectMapper;
                                    import %s;

                                    class Test {
                                        void method(ObjectMapper mapper, %s introspector) {
                                            mapper.setConfig(mapper.getSerializationConfig().with(introspector));
                                        }
                                    }
                                    """.formatted(fasterXmlClass, fasterXmlClass.substring(fasterXmlClass.lastIndexOf('.') + 1))
                    )
            );
        }
    }

    @Test
    void discardedWithSerializationInclusionIsRemoved() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.AnnotationIntrospector;
                                import org.codehaus.jackson.map.ObjectMapper;
                                import org.codehaus.jackson.map.annotate.JsonSerialize;
                                import org.codehaus.jackson.xc.JaxbAnnotationIntrospector;

                                class Sink {
                                    private static ObjectMapper mapper = new ObjectMapper();

                                    static {
                                        AnnotationIntrospector introspector = new JaxbAnnotationIntrospector();
                                        mapper.setAnnotationIntrospector(introspector);
                                        mapper.getSerializationConfig()
                                          .withSerializationInclusion(JsonSerialize.Inclusion.NON_NULL);
                                    }
                                }
                                """,
                        """
                                import com.fasterxml.jackson.databind.AnnotationIntrospector;
                                import com.fasterxml.jackson.databind.ObjectMapper;
                                import com.fasterxml.jackson.module.jaxb.JaxbAnnotationIntrospector;

                                class Sink {
                                    private static ObjectMapper mapper = new ObjectMapper();

                                    static {
                                        AnnotationIntrospector introspector = new JaxbAnnotationIntrospector();
                                        mapper.setAnnotationIntrospector(introspector);
                                    }
                                }
                                """
                )
        );
    }
}
