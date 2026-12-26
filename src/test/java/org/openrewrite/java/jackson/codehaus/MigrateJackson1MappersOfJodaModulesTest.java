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
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.config.Environment;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.maven.Assertions.pomXml;

class MigrateJackson1MappersOfJodaModulesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
                .recipes(Environment.builder()
                                .scanRuntimeClasspath("org.openrewrite.java.jackson")
                                .build()
                                .activateRecipes("org.openrewrite.java.jackson.codehaus.MigrateJackson1MappersOfJodaModules"),
                        new CodehausDependencyToFasterXML(null))
                // registerModule is typed as the Jackson 2 call it becomes once the mapper moves, where Jackson 1's returns void;
                // CodehausToFasterXMLTest checks the types of the migrated whole
                .recipeQualityValidation(RecipeQualityValidation.builder().parserTypedTrees(false).build())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                        "jackson-core-asl", "jackson-mapper-asl"));
    }

    private static String pom(String dependencies) {
        return """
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
                %s    </dependencies>
                </project>
                """.formatted(dependencies);
    }

    private static final String JODA = """
                    <dependency>
                        <groupId>joda-time</groupId>
                        <artifactId>joda-time</artifactId>
                        <version>2.12.7</version>
                    </dependency>
            """;

    @DocumentExample
    @Test
    void jodaModuleIsRegisteredOnMappersOfModuleThatDependsOnJoda() {
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Mapper {
                                            private static final ObjectMapper MAPPER = new ObjectMapper();

                                            String write(Object value) throws Exception {
                                                ObjectMapper mapper = new ObjectMapper();
                                                return mapper.writeValueAsString(value) + MAPPER.writeValueAsString(value);
                                            }
                                        }
                                        """,
                                """
                                        import com.fasterxml.jackson.datatype.joda.JodaModule;
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Mapper {
                                            private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JodaModule());

                                            String write(Object value) throws Exception {
                                                ObjectMapper mapper = new ObjectMapper().registerModule(new JodaModule());
                                                return mapper.writeValueAsString(value) + MAPPER.writeValueAsString(value);
                                            }
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(pom(JODA), spec -> spec.after(actual -> {
                            Matcher version = Pattern.compile(
                                    "<artifactId>jackson-datatype-joda</artifactId>\\s*<version>(2\\.\\d+\\.\\d+)</version>").matcher(actual);
                            assertThat(version.find()).isTrue();
                            return """
                                    <project>
                                        <modelVersion>4.0.0</modelVersion>
                                        <groupId>com.mycompany.app</groupId>
                                        <artifactId>my-app</artifactId>
                                        <version>1</version>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson.core</groupId>
                                                <artifactId>jackson-databind</artifactId>
                                                <version>%1$s</version>
                                            </dependency>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson.datatype</groupId>
                                                <artifactId>jackson-datatype-joda</artifactId>
                                                <version>%1$s</version>
                                            </dependency>
                                            <dependency>
                                                <groupId>joda-time</groupId>
                                                <artifactId>joda-time</artifactId>
                                                <version>2.12.7</version>
                                            </dependency>
                                        </dependencies>
                                    </project>
                                    """.formatted(version.group(1));
                        }))
                )
        );
    }

    @Test
    void subclassOfObjectMapperIsMarked() {
        rewriteRun(
                spec -> spec.recipe(new RegisterJodaModuleOnJackson1Mappers()),
                //language=java
                java(
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Mapper {
                                    static class Custom extends ObjectMapper {
                                    }

                                    Custom mapper = new Custom();
                                }
                                """,
                        """
                                import org.codehaus.jackson.map.ObjectMapper;

                                class Mapper {
                                    static class Custom extends ObjectMapper {
                                    }

                                    Custom mapper = /*~~(Jackson 1 handled Joda types by itself, where Jackson 2 needs com.fasterxml.jackson.datatype.joda.JodaModule of com.fasterxml.jackson.datatype:jackson-datatype-joda: register it on this mapper with registerModule, if it reads or writes Joda types)~~>*/new Custom();
                                }
                                """
                )
        );
    }

    @Test
    void mapperInModuleWithoutJodaIsLeftAlone() {
        rewriteRun(
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(pom(""), spec -> spec.after(actual -> assertThat(actual).contains("jackson-databind").doesNotContain("jackson-datatype-joda").actual()))
                )
        );
    }
}
