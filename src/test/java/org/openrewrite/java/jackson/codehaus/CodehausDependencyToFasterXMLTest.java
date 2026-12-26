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
import org.openrewrite.Recipe;
import org.openrewrite.SourceFile;
import org.openrewrite.config.Environment;
import org.openrewrite.gradle.marker.GradlePluginDescriptor;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.java.JavaParser;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.xml.tree.Xml;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.gradle.Assertions.buildGradle;
import static org.openrewrite.gradle.Assertions.settingsGradle;
import static org.openrewrite.gradle.toolingapi.Assertions.withToolingApi;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.java.Assertions.srcTestJava;
import static org.openrewrite.maven.Assertions.pomXml;
import static org.openrewrite.xml.Assertions.xml;

class CodehausDependencyToFasterXMLTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                "jackson-core-asl", "jackson-mapper-asl"));
    }

    //language=java
    private static final String MAPPER_USER = """
            import org.codehaus.jackson.map.ObjectMapper;

            class Mapper {
                ObjectMapper mapper = new ObjectMapper();
            }
            """;

    @DocumentExample
    @Test
    void changeDependencyWithoutExplicitVersion() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),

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
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mapper-asl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        after -> after.after(pomXml -> {
                            // jackson-core and jackson-databind resolve independently to their own latest
                            // release, which may differ when Jackson publishes the modules at different times.
                            List<String> versions = Pattern.compile("<version>(2\\.\\d+\\.\\d+)</version>").matcher(pomXml).results()
                                    .map(result -> result.group(1))
                                    .toList();
                            return """
                                    <project>
                                        <modelVersion>4.0.0</modelVersion>
                                        <groupId>com.mycompany.app</groupId>
                                        <artifactId>my-app</artifactId>
                                        <version>1</version>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson.core</groupId>
                                                <artifactId>jackson-core</artifactId>
                                                <version>%1$s</version>
                                            </dependency>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson.core</groupId>
                                                <artifactId>jackson-databind</artifactId>
                                                <version>%2$s</version>
                                            </dependency>
                                        </dependencies>
                                    </project>
                                    """.formatted(versions.getFirst(), versions.get(1));
                        })
                )
        );
    }

    @CsvSource({
            "2.12.x,2.12.7",
            "2.14.x,2.14.3"
    })
    @ParameterizedTest
    void changeDependencies(String pattern, String expectedVersion) {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(pattern)),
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
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.core</groupId>
                                            <artifactId>jackson-core</artifactId>
                                            <version>%1$s</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """.formatted(expectedVersion)
                )
        );
    }

    @Test
    void lgplArtifacts() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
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
                                            <artifactId>jackson-core-lgpl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mapper-lgpl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.core</groupId>
                                            <artifactId>jackson-core</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.core</groupId>
                                            <artifactId>jackson-databind</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void companionArtifacts() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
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
                                            <artifactId>jackson-jaxrs</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-xc</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-smile</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mrbean</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencies>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.jaxrs</groupId>
                                            <artifactId>jackson-jaxrs-json-provider</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.module</groupId>
                                            <artifactId>jackson-module-jaxb-annotations</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.dataformat</groupId>
                                            <artifactId>jackson-dataformat-smile</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.module</groupId>
                                            <artifactId>jackson-module-mrbean</artifactId>
                                            <version>2.14.3</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void addDatabindWhenJackson1ArrivesTransitively() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void addDatabindWhenOnlyCoreIsDeclared() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-core</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void declaredMapperIsChangedNotAddedAgain() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void alignToJackson2VersionAlreadyInTheBuild() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.12.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.12.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void jackson2Below26IsUpgradedTo267() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.4.0</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.6.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.6.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void jodaModuleIsAddedAtAVersionItHasWhereJackson2IsRaised() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.6.6</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                    <version>2.9.9</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual ->
                                        // jackson-databind alone has 2.6.7.x patch releases, which jackson-datatype-joda can't take
                                        assertThat(actual)
                                                .doesNotContain("2.6.7.")
                                                .containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.6\\.7</version>")
                                                .containsPattern("<artifactId>jackson-datatype-joda</artifactId>\\s*<version>2\\.6\\.7</version>").actual())
                        )
                )
        );
    }

    @Test
    void transitiveJackson2IsNotHeldBackWhereDeclaredJackson1IsSwapped() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.0.0</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual ->
                                        // jackson-annotations reaches the module through the swapped jackson-databind, at its version
                                        assertThat(actual)
                                                .doesNotContain("<dependencyManagement>")
                                                .doesNotContain("jackson-annotations")
                                                .doesNotContain("org.codehaus.jackson").actual())
                        )
                )
        );
    }

    @Test
    void transitiveJackson2IsNotHeldBackWhereJackson1IsDeclared() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>org.glassfish.jersey.media</groupId>
                                                    <artifactId>jersey-media-json-jackson</artifactId>
                                                    <version>2.22.2</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual ->
                                        // the swapped jackson-databind is the newest 2.x, which jersey's transitive Jackson 2 mustn't be pinned below
                                        assertThat(actual)
                                                .doesNotContain("<dependencyManagement>")
                                                .doesNotContain("org.codehaus.jackson")
                                                .containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.(?!6\\.)\\d+\\.\\d+</version>").actual())
                        )
                )
        );
    }

    @Test
    void jodaModuleAndJacksonCoreFollowTransitiveJackson2RaisedTo267() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.1.0</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                    <version>2.9.9</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual).afterRecipe(doc -> {
                                    // jackson-datatype-joda added directly at an older version would bring an older jackson-core
                                    // nearer than jackson-databind does, which fails at runtime with NoSuchMethodError
                                    MavenResolutionResult mrr = doc.getMarkers().findFirst(MavenResolutionResult.class).orElseThrow();
                                    for (String ga : List.of("com.fasterxml.jackson.core:jackson-core", "com.fasterxml.jackson.core:jackson-databind",
                                            "com.fasterxml.jackson.core:jackson-annotations", "com.fasterxml.jackson.datatype:jackson-datatype-joda")) {
                                        String artifactId = ga.substring(ga.indexOf(':') + 1);
                                        assertThat(mrr.findDependencies(ga.substring(0, ga.indexOf(':')), artifactId, Scope.Runtime))
                                                .as(artifactId)
                                                .isNotEmpty()
                                                .allSatisfy(d -> assertThat(d.getVersion()).as(artifactId).isEqualTo("2.6.7"));
                                    }
                                })
                        )
                )
        );
    }

    @Test
    void transitiveJacksonCoreFollowsTheSwappedDatabind() {
        rewriteRun(
                spec -> spec.recipe(Environment.builder()
                        .scanRuntimeClasspath("org.openrewrite.java.jackson")
                        .build()
                        .activateRecipes("org.openrewrite.java.jackson.CodehausToFasterXML")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;
                                        import com.fasterxml.jackson.datatype.joda.JodaModule;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper().registerModule(new JodaModule());
                                        }
                                        """)),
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
                                                    <groupId>org.elasticsearch</groupId>
                                                    <artifactId>elasticsearch</artifactId>
                                                    <version>2.4.2</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual).doesNotContain("org.codehaus.jackson").actual()).afterRecipe(doc -> {
                                    // elasticsearch, declared first, brings jackson-core 2.8.1 as near as the swapped jackson-databind
                                    // brings its own, so Maven would take the older one, against which jackson-databind doesn't compile
                                    MavenResolutionResult mrr = doc.getMarkers().findFirst(MavenResolutionResult.class).orElseThrow();
                                    String databind = mrr.findDependencies("com.fasterxml.jackson.core", "jackson-databind", Scope.Compile)
                                            .getFirst().getVersion();
                                    assertThat(mrr.findDependencies("com.fasterxml.jackson.core", "jackson-core", Scope.Compile))
                                            .isNotEmpty()
                                            .allSatisfy(d -> assertThat(d.getVersion()).isEqualTo(databind));
                                })
                        )
                )
        );
    }

    @Test
    void transitiveJackson2Below26IsUpgraded() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.1.0</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencyManagement>
                                                <dependencies>
                                                    <dependency>
                                                        <groupId>com.fasterxml.jackson.core</groupId>
                                                        <artifactId>jackson-annotations</artifactId>
                                                        <version>2.6.7</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>com.fasterxml.jackson.core</groupId>
                                                        <artifactId>jackson-databind</artifactId>
                                                        <version>2.6.7</version>
                                                    </dependency>
                                                </dependencies>
                                            </dependencyManagement>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.1.0</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void noTestScopedArtifactThatDatabindBringsToMainCode() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.annotate.JsonProperty;
                                        import org.codehaus.jackson.JsonParser;

                                        class Dto {
                                            @JsonProperty
                                            String name;
                                            JsonParser parser;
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void mainCodeKeepsArtifactsThatTestScopedDatabindWouldBring() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.annotate.JsonIgnore;
                                        import org.codehaus.jackson.JsonParser;

                                        class Dto {
                                            @JsonIgnore
                                            String name;
                                            JsonParser parser;
                                        }
                                        """
                        )),
                        //language=java
                        srcTestJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-core</artifactId>
                                                    <version>2.14.3</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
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
    void scopeWhenOnlyTestsUseJackson1() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
                mavenProject("my-app",
                        //language=java
                        srcTestJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.14.3</version>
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
    void gradleTransitiveJackson1() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")).beforeRecipe(withToolingApi()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
                        //language=groovy
                        buildGradle(
                                """
                                        plugins {
                                            id 'java-library'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'org.apache.avro:avro:1.7.7'
                                        }
                                        """,
                                """
                                        plugins {
                                            id 'java-library'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'com.fasterxml.jackson.core:jackson-databind:2.14.3'
                                            implementation 'org.apache.avro:avro:1.7.7'
                                        }
                                        """
                        )
                )
        );
    }

    @Test
    void gradleDependenciesAddedAheadOfTaskThatResolvesTheClasspath() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)).beforeRecipe(withToolingApi()),
                settingsGradle(
                        """
                                rootProject.name = 'parent'
                                include 'app'
                                """
                ),
                //language=groovy
                buildGradle(
                        """
                                subprojects {
                                    apply plugin: 'java-library'
                                    repositories {
                                        mavenCentral()
                                    }
                                    dependencies {
                                        implementation 'org.apache.avro:avro:1.7.7'
                                    }
                                }
                                """
                ),
                mavenProject("app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
                        //language=groovy
                        buildGradle(
                                """
                                        /**
                                         * Resolves the test runtime classpath as the build is configured
                                         */
                                        test {
                                            jvmArgs "-javaagent:${classpath.find { it.name.contains("avro") }.absolutePath}"
                                        }
                                        """,
                                spec -> spec.after(actual -> {
                                    assertThat(actual.indexOf("dependencies {"))
                                            .as(actual).isNotNegative()
                                            .isLessThan(actual.indexOf("test {"));
                                    return assertThat(actual).startsWith("dependencies {").actual();
                                })
                        )
                )
        );
    }

    @Test
    void jaxRsProviderOnSpringBoot3IsTheJakartaOne() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER, spec -> spec.after(actual -> actual))),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <parent>
                                                <groupId>org.springframework.boot</groupId>
                                                <artifactId>spring-boot-starter-parent</artifactId>
                                                <version>3.3.2</version>
                                            </parent>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.springframework.boot</groupId>
                                                    <artifactId>spring-boot-starter</artifactId>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-jaxrs</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // jackson-jaxrs-json-provider brings jackson-module-jaxb-annotations, which needs javax.xml.bind
                                spec -> spec.after(actual -> assertThat(actual)
                                        .contains("<groupId>com.fasterxml.jackson.jakarta.rs</groupId>")
                                        .contains("<artifactId>jackson-jakarta-rs-json-provider</artifactId>")
                                        .doesNotContain("jackson-jaxrs-json-provider")
                                        .doesNotContain("org.codehaus.jackson").actual())
                        )
                )
        );
    }

    @Test
    void jaxRsProviderFollowsTheNamespaceOfTheJaxRsApiNotOfOtherJakartaApis() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER, spec -> spec.after(actual -> actual))),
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
                                                    <groupId>org.glassfish.jersey.core</groupId>
                                                    <artifactId>jersey-server</artifactId>
                                                    <version>2.35</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>jakarta.annotation</groupId>
                                                    <artifactId>jakarta.annotation-api</artifactId>
                                                    <version>2.1.1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-jaxrs</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // Jersey 2 brings the javax JAX-RS API, which the Jakarta provider doesn't implement
                                spec -> spec.after(actual -> assertThat(actual)
                                        .contains("<artifactId>jackson-jaxrs-json-provider</artifactId>")
                                        .doesNotContain("jakarta.rs")
                                        .doesNotContain("org.codehaus.jackson").actual())
                        )
                )
        );
    }

    @Test
    void swappedDatabindLeavesVersionToSpringDependencyManagement() {
        rewriteRun(
                spec -> spec.recipe(Environment.builder()
                        .scanRuntimeClasspath("org.openrewrite.java.jackson")
                        .build()
                        .activateRecipes("org.openrewrite.java.jackson.CodehausToFasterXML"))
                        .beforeRecipe(withToolingApi()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """)),
                        //language=groovy
                        buildGradle(
                                """
                                        plugins {
                                            id 'java'
                                            id 'io.spring.dependency-management' version '1.1.4'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencyManagement {
                                            imports {
                                                mavenBom 'org.springframework.boot:spring-boot-dependencies:2.4.3'
                                            }
                                        }
                                        dependencies {
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'org.codehaus.jackson:jackson-mapper-asl:1.9.13'
                                        }
                                        """,
                                // a version of its own would override the managed one for jackson-databind only, beside the managed
                                // jackson-annotations and jackson-core of Spring Boot, against which it fails with NoClassDefFoundError
                                """
                                        plugins {
                                            id 'java'
                                            id 'io.spring.dependency-management' version '1.1.4'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencyManagement {
                                            imports {
                                                mavenBom 'org.springframework.boot:spring-boot-dependencies:2.4.3'
                                            }
                                        }
                                        dependencies {
                                            implementation 'com.fasterxml.jackson.core:jackson-core'
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'com.fasterxml.jackson.core:jackson-databind'
                                        }
                                        """
                        )
                )
        );
    }

    @Test
    void swappedDatabindLeavesVersionToSpringBootAppliedFromTheBuildscriptClasspath() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML).beforeRecipe(withToolingApi()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """)),
                        //language=groovy
                        buildGradle(
                                """
                                        buildscript {
                                            repositories {
                                                mavenCentral()
                                            }
                                            dependencies {
                                                classpath 'org.springframework.boot:spring-boot-gradle-plugin:2.7.18'
                                            }
                                        }
                                        apply plugin: 'java'
                                        apply plugin: 'org.springframework.boot'
                                        apply plugin: 'io.spring.dependency-management'
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'org.codehaus.jackson:jackson-mapper-asl:1.9.13'
                                        }
                                        """,
                                """
                                        buildscript {
                                            repositories {
                                                mavenCentral()
                                            }
                                            dependencies {
                                                classpath 'org.springframework.boot:spring-boot-gradle-plugin:2.7.18'
                                            }
                                        }
                                        apply plugin: 'java'
                                        apply plugin: 'org.springframework.boot'
                                        apply plugin: 'io.spring.dependency-management'
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'com.fasterxml.jackson.core:jackson-core'
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'com.fasterxml.jackson.core:jackson-databind'
                                        }
                                        """
                        )
                )
        );
    }

    @Test
    void swappedDatabindLeavesVersionToSpringBootThatOlderGradleRecordsByPluginClass() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML).beforeRecipe(sources -> {
                    withToolingApi().accept(sources);
                    // Gradle 5.6, which Spring Boot 2.1 builds use, records buildscript plugins with no id
                    sources.replaceAll(source -> source.getMarkers().findFirst(GradleProject.class)
                            .<SourceFile>map(gradle -> source.withMarkers(source.getMarkers().setByType(gradle.withPlugins(
                                    gradle.getPlugins().stream()
                                            .map(plugin -> new GradlePluginDescriptor(plugin.getFullyQualifiedClassName(), null))
                                            .toList()))))
                            .orElse(source));
                }),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """)),
                        //language=groovy
                        buildGradle(
                                """
                                        buildscript {
                                            repositories {
                                                mavenCentral()
                                            }
                                            dependencies {
                                                classpath 'org.springframework.boot:spring-boot-gradle-plugin:2.7.18'
                                            }
                                        }
                                        apply plugin: 'java'
                                        apply plugin: 'org.springframework.boot'
                                        apply plugin: 'io.spring.dependency-management'
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'org.codehaus.jackson:jackson-mapper-asl:1.9.13'
                                        }
                                        """,
                                """
                                        buildscript {
                                            repositories {
                                                mavenCentral()
                                            }
                                            dependencies {
                                                classpath 'org.springframework.boot:spring-boot-gradle-plugin:2.7.18'
                                            }
                                        }
                                        apply plugin: 'java'
                                        apply plugin: 'org.springframework.boot'
                                        apply plugin: 'io.spring.dependency-management'
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencies {
                                            implementation 'com.fasterxml.jackson.core:jackson-core'
                                            implementation 'com.fasterxml.jackson.core:jackson-databind'
                                        }
                                        """
                        )
                )
        );
    }

    @Test
    void jackson2DeclaredBesideJackson1KeepsItsVersionUnderSpringDependencyManagement() {
        rewriteRun(
                spec -> spec.recipe(Environment.builder()
                        .scanRuntimeClasspath("org.openrewrite.java.jackson")
                        .build()
                        .activateRecipes("org.openrewrite.java.jackson.CodehausToFasterXML"))
                        .beforeRecipe(withToolingApi()),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER,
                                """
                                        import com.fasterxml.jackson.databind.ObjectMapper;

                                        class Mapper {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """)),
                        //language=groovy
                        buildGradle(
                                """
                                        plugins {
                                            id 'java'
                                            id 'io.spring.dependency-management' version '1.1.4'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencyManagement {
                                            imports {
                                                mavenBom 'org.springframework.boot:spring-boot-dependencies:2.4.3'
                                            }
                                        }
                                        dependencies {
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'org.codehaus.jackson:jackson-mapper-asl:1.9.13'
                                            implementation 'com.fasterxml.jackson.jaxrs:jackson-jaxrs-json-provider:2.11.2'
                                        }
                                        """,
                                """
                                        plugins {
                                            id 'java'
                                            id 'io.spring.dependency-management' version '1.1.4'
                                        }
                                        repositories {
                                            mavenCentral()
                                        }
                                        dependencyManagement {
                                            imports {
                                                mavenBom 'org.springframework.boot:spring-boot-dependencies:2.4.3'
                                            }
                                        }
                                        dependencies {
                                            implementation 'com.fasterxml.jackson.core:jackson-core'
                                            implementation 'org.springframework.boot:spring-boot-starter-json'
                                            implementation 'com.fasterxml.jackson.core:jackson-databind'
                                            implementation 'com.fasterxml.jackson.jaxrs:jackson-jaxrs-json-provider:2.11.2'
                                        }
                                        """
                        )
                )
        );
    }

    @Test
    void mainAnnotationsWithTestOnlyDatabindAndJaxrs() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x"))
                        .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                                "jackson-core-asl",
                                "jackson-mapper-asl",
                                "jackson-jaxrs-1")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.annotate.JsonIgnoreProperties;

                                        @JsonIgnoreProperties(ignoreUnknown = true)
                                        class TestResource {
                                        }
                                        """
                        )),
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.JsonNode;
                                        import org.codehaus.jackson.jaxrs.JacksonJsonProvider;
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class ResourceTest {
                                            JacksonJsonProvider provider;
                                            ObjectMapper mapper;
                                            JsonNode node;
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
                                                    <groupId>com.sun.jersey</groupId>
                                                    <artifactId>jersey-json</artifactId>
                                                    <version>1.12</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom).containsPattern("<artifactId>jackson-annotations</artifactId>\\s*<version>[^<]+</version>\\s*</dependency>").actual())
                        )
                )
        );
    }

    /// The parent manages `jackson-mapper-asl` and the module declares it without a version, as in gwt-test-utils,
    /// jetstream and openrtb2x. Both are swapped, and the swapped, versionless `jackson-databind` stays the module's
    /// only declaration of it: Maven `AddDependency` resolves the module against the parent's management as it was
    /// before the run, so it doesn't see the swapped declaration and isn't run where a declared Jackson 1 swaps to it.
    @Test
    void versionManagedByParentLeavesOneDeclaration() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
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
                                """,
                        spec -> spec.after(pom -> assertThat(pom).containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>").actual())
                ),
                mavenProject("my-app",
                        srcMainJava(java(MAPPER_USER)),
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
                                            <artifactId>my-app</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <parent>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>parent</artifactId>
                                                <version>1</version>
                                            </parent>
                                            <modelVersion>4.0.0</modelVersion>
                                            <artifactId>my-app</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void multiModuleMainAnnotationsWithTestOnlyDatabind() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x"))
                        .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                                "jackson-core-asl",
                                "jackson-mapper-asl",
                                "jackson-jaxrs-1")),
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
                                        <module>my-app</module>
                                    </modules>
                                </project>
                                """
                ),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.annotate.JsonIgnoreProperties;

                                        @JsonIgnoreProperties(ignoreUnknown = true)
                                        class TestResource {
                                        }
                                        """
                        )),
                        //language=java
                        srcTestJava(java(
                                """
                                        import org.codehaus.jackson.JsonNode;
                                        import org.codehaus.jackson.jaxrs.JacksonJsonProvider;
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class ResourceTest {
                                            JacksonJsonProvider provider;
                                            ObjectMapper mapper;
                                            JsonNode node;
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
                                            <artifactId>my-app</artifactId>
                                            <packaging>war</packaging>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.sun.jersey</groupId>
                                                    <artifactId>jersey-json</artifactId>
                                                    <version>1.12</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom)
                                        .containsPattern("<artifactId>jackson-annotations</artifactId>\\s*<version>2\\.\\d+</version>\\s*</dependency>")
                                        .containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>\\s*<scope>test</scope>").actual())
                        )
                )
        );
    }

    @Test
    void mavenMainCodeGetsDatabindThatOnlyTestsDeclare() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7</version>
                                                    <scope>test</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7</version>
                                                    <scope>compile</scope>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void swappedCompanionLeavesVersionToImportedBom() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson</groupId>
                                                <artifactId>jackson-bom</artifactId>
                                                <version>2.12.7</version>
                                                <type>pom</type>
                                                <scope>import</scope>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                    <dependencies>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-smile</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson</groupId>
                                                <artifactId>jackson-bom</artifactId>
                                                <version>2.12.7</version>
                                                <type>pom</type>
                                                <scope>import</scope>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                    <dependencies>
                                        <dependency>
                                            <groupId>com.fasterxml.jackson.dataformat</groupId>
                                            <artifactId>jackson-dataformat-smile</artifactId>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """
                )
        );
    }

    @Test
    void assemblyDependencySetFollowsTheSwap() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                mavenProject("my-plugin",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-plugin</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-plugin</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7.2</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        ),
                        //language=xml
                        xml(
                                """
                                        <assembly>
                                            <id>plugin</id>
                                            <formats>
                                                <format>zip</format>
                                            </formats>
                                            <dependencySets>
                                                <dependencySet>
                                                    <outputDirectory>/</outputDirectory>
                                                    <useTransitiveFiltering>true</useTransitiveFiltering>
                                                    <includes>
                                                        <include>org.codehaus.jackson</include>
                                                    </includes>
                                                </dependencySet>
                                                <dependencySet>
                                                    <outputDirectory>/lib</outputDirectory>
                                                    <includes>
                                                        <include>org.codehaus.jackson:jackson-mapper-asl</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                """
                                        <assembly>
                                            <id>plugin</id>
                                            <formats>
                                                <format>zip</format>
                                            </formats>
                                            <dependencySets>
                                                <dependencySet>
                                                    <outputDirectory>/</outputDirectory>
                                                    <useTransitiveFiltering>true</useTransitiveFiltering>
                                                    <includes>
                                                        <include>com.fasterxml.jackson.core</include>
                                                    </includes>
                                                </dependencySet>
                                                <dependencySet>
                                                    <outputDirectory>/lib</outputDirectory>
                                                    <includes>
                                                        <include>com.fasterxml.jackson.core:jackson-databind</include>
                                                        <include>com.fasterxml.jackson.core:jackson-core</include>
                                                        <include>com.fasterxml.jackson.core:jackson-annotations</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                spec -> spec.path("src/main/assemblies/plugin.xml")
                        )
                )
        );
    }

    @Test
    void packagingKeepsJackson1ThatStillArrivesTransitivelyWithJackson1Code() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                mavenProject("my-job",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;

                                        class UsesJackson1 {
                                            ObjectMapper mapper = new ObjectMapper();
                                        }
                                        """
                        )),
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-job</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <artifactSet>
                                                                <includes>
                                                                    <include>org.apache.avro:avro</include>
                                                                    <include>org.codehaus.jackson:*</include>
                                                                </includes>
                                                            </artifactSet>
                                                            <filters>
                                                                <filter>
                                                                    <artifact>org.codehaus.jackson:jackson-mapper-asl</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                            </filters>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-job</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7.2</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <artifactSet>
                                                                <includes>
                                                                    <include>org.apache.avro:avro</include>
                                                                    <include>org.codehaus.jackson:*</include>
                                                                    <include>com.fasterxml.jackson.core:*</include>
                                                                </includes>
                                                            </artifactSet>
                                                            <filters>
                                                                <filter>
                                                                    <artifact>org.codehaus.jackson:jackson-mapper-asl</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                                <filter>
                                                                    <artifact>com.fasterxml.jackson.core:jackson-databind</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                            </filters>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                                <relocation>
                                                                    <pattern>com.fasterxml.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """
                        ),
                        //language=xml
                        xml(
                                """
                                        <assembly>
                                            <id>dist</id>
                                            <dependencySets>
                                                <dependencySet>
                                                    <includes>
                                                        <include>org.codehaus.jackson:jackson-mapper-asl</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                """
                                        <assembly>
                                            <id>dist</id>
                                            <dependencySets>
                                                <dependencySet>
                                                    <includes>
                                                        <include>org.codehaus.jackson:jackson-mapper-asl</include>
                                                        <include>com.fasterxml.jackson.core:jackson-databind</include>
                                                        <include>com.fasterxml.jackson.core:jackson-core</include>
                                                        <include>com.fasterxml.jackson.core:jackson-annotations</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                spec -> spec.path("src/main/assembly/dist.xml")
                        )
                )
        );
    }

    @Test
    void packagingKeepsJackson1ThatStillArrivesTransitivelyBesideTheSwappedDeclaration() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                mavenProject("my-job",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-job</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <artifactSet>
                                                                <includes>
                                                                    <include>org.apache.avro:avro</include>
                                                                    <include>org.codehaus.jackson:*</include>
                                                                </includes>
                                                            </artifactSet>
                                                            <filters>
                                                                <filter>
                                                                    <artifact>org.codehaus.jackson:jackson-mapper-asl</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                            </filters>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-job</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.12.7.2</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <artifactSet>
                                                                <includes>
                                                                    <include>org.apache.avro:avro</include>
                                                                    <include>org.codehaus.jackson:*</include>
                                                                    <include>com.fasterxml.jackson.core:*</include>
                                                                </includes>
                                                            </artifactSet>
                                                            <filters>
                                                                <filter>
                                                                    <artifact>org.codehaus.jackson:jackson-mapper-asl</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                                <filter>
                                                                    <artifact>com.fasterxml.jackson.core:jackson-databind</artifact>
                                                                    <excludes>
                                                                        <exclude>META-INF/*.SF</exclude>
                                                                    </excludes>
                                                                </filter>
                                                            </filters>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                                <relocation>
                                                                    <pattern>com.fasterxml.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void packagingReplacesJackson1ThatOnlyAModuleOfTheBuildBrings() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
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
                                        <module>common</module>
                                        <module>sink</module>
                                    </modules>
                                </project>
                                """
                ),
                mavenProject("common",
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
                                            <artifactId>common</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom).contains("<artifactId>jackson-databind</artifactId>").doesNotContain("org.codehaus.jackson").actual())
                        )
                ),
                mavenProject("sink",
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
                                            <artifactId>sink</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>common</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <artifactSet>
                                                                <includes>
                                                                    <include>com.mycompany.app:common</include>
                                                                    <include>org.codehaus.jackson:jackson-mapper-asl</include>
                                                                </includes>
                                                            </artifactSet>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom)
                                        .doesNotContain("org.codehaus.jackson")
                                        .contains("<include>com.fasterxml.jackson.core:jackson-databind</include>")
                                        .contains("<pattern>com.fasterxml.jackson</pattern>").actual())
                        )
                )
        );
    }

    @Test
    void relocationOfASubpackageFollowsWhereItsTypesMove() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-shade-plugin</artifactId>
                                                        <version>3.2.4</version>
                                                        <configuration>
                                                            <relocations>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson.jaxrs</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jaxrs</shadedPattern>
                                                                </relocation>
                                                                <relocation>
                                                                    <pattern>org.codehaus.jackson</pattern>
                                                                    <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                    <includes>
                                                                        <include>org.codehaus.jackson.*</include>
                                                                    </includes>
                                                                </relocation>
                                                            </relocations>
                                                        </configuration>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom)
                                        .doesNotContain("org.codehaus.jackson")
                                        // Jackson 2 split jaxrs between the json, base and cfg packages, and the classes of the root
                                        // package between jackson-core and jackson-databind
                                        .contains("<pattern>com.fasterxml.jackson.jaxrs</pattern>")
                                        .contains("<include>com.fasterxml.jackson.core.*</include>")
                                        .contains("<include>com.fasterxml.jackson.databind.*</include>").actual())
                        )
                )
        );
    }

    @Test
    void groupPatternAlsoSelectsTheCompanionCounterpartsGroups() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                mavenProject("my-plugin",
                        //language=xml
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-plugin</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-jaxrs</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-plugin</artifactId>
                                            <version>1</version>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.jaxrs</groupId>
                                                    <artifactId>jackson-jaxrs-json-provider</artifactId>
                                                    <version>2.12.7</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        ),
                        //language=xml
                        xml(
                                """
                                        <assembly>
                                            <id>plugin</id>
                                            <dependencySets>
                                                <dependencySet>
                                                    <includes>
                                                        <include>org.codehaus.jackson:*</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                """
                                        <assembly>
                                            <id>plugin</id>
                                            <dependencySets>
                                                <dependencySet>
                                                    <includes>
                                                        <include>com.fasterxml.jackson.core:*</include>
                                                        <include>com.fasterxml.jackson.jaxrs:*</include>
                                                    </includes>
                                                </dependencySet>
                                            </dependencySets>
                                        </assembly>
                                        """,
                                spec -> spec.path("src/main/assemblies/plugin.xml")
                        )
                )
        );
    }

    @Test
    void wildcardAndCompanionPatterns() {
        assertThat(ChangeJackson1PackagingReferences.jackson2Patterns("org.codehaus.jackson:*", true))
                .containsExactly("com.fasterxml.jackson.core:*");
        assertThat(ChangeJackson1PackagingReferences.jackson2Patterns("org.codehaus.jackson:jackson-jaxrs:jar", true))
                .containsExactly("com.fasterxml.jackson.jaxrs:jackson-jaxrs-json-provider:jar",
                        "com.fasterxml.jackson.jaxrs:jackson-jaxrs-base:jar",
                        "com.fasterxml.jackson.module:jackson-module-jaxb-annotations:jar");
        assertThat(ChangeJackson1PackagingReferences.jackson2Patterns("org.codehaus.jackson:jackson-mapper-asl", false))
                .containsExactly("com.fasterxml.jackson.core:jackson-databind");
        assertThat(ChangeJackson1PackagingReferences.jackson2Patterns("org.codehaus.jackson:jackson-xc", false))
                .containsExactly("com.fasterxml.jackson.module:jackson-module-jaxb-annotations");
        assertThat(ChangeJackson1PackagingReferences.jackson2Patterns("org.codehaus.jackson.foo:bar", true)).isNull();
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org/codehaus/jackson/**"))
                .isEqualTo("com/fasterxml/jackson/**");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehausjackson")).isNull();
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson"))
                .isEqualTo("com.fasterxml.jackson");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.annotate.*"))
                .isEqualTo("com.fasterxml.jackson.annotation.*");
        // map holds annotate, whose annotations Jackson 2 split between databind and jackson-annotations
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.map"))
                .isEqualTo("com.fasterxml.jackson");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.map.annotate"))
                .isEqualTo("com.fasterxml.jackson");
        // ext holds the Joda serializers, which moved to jackson-datatype-joda
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org/codehaus/jackson/map/ext/**"))
                .isEqualTo("com/fasterxml/jackson/**");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.node"))
                .isEqualTo("com.fasterxml.jackson.databind.node");
        // jaxrs moved to the json, base and cfg packages of jackson-jaxrs-providers
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.jaxrs"))
                .isEqualTo("com.fasterxml.jackson.jaxrs");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.map.ObjectMapper"))
                .isEqualTo("com.fasterxml.jackson.databind.ObjectMapper");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.xc.JaxbAnnotationIntrospector"))
                .isEqualTo("com.fasterxml.jackson.module.jaxb.JaxbAnnotationIntrospector");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.JsonParser"))
                .isEqualTo("com.fasterxml.jackson.core.JsonParser");
        // the classes of the root package moved to jackson-core and, like JsonNode, to jackson-databind
        assertThat(ChangeJackson1PackagingReferences.jackson2Packages("org.codehaus.jackson.*"))
                .containsExactly("com.fasterxml.jackson.core.*", "com.fasterxml.jackson.databind.*");
    }

    @Test
    void moduleManagedOnItsOwnDoesNotDecideTheVersion() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson.datatype</groupId>
                                                <artifactId>jackson-datatype-joda</artifactId>
                                                <version>2.1.5</version>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                    <dependencies>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-xc</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                </project>
                                """,
                        spec -> spec.after(pom -> assertThat(pom)
                                .contains("<artifactId>jackson-module-jaxb-annotations</artifactId>")
                                .doesNotContain("2.1.5</version>\n        </dependency>\n    </dependencies>\n</project>")
                                .containsPattern("<artifactId>jackson-module-jaxb-annotations</artifactId>\\s*<version>2\\.(1\\d|[2-9]\\d)\\.\\d+</version>").actual())
                )
        );
    }

    @Test
    void jodaModuleIsAddedWhereOnlyJodaDeserializersAreUsed() {
        rewriteRun(
                spec -> spec
                        .recipe(new CodehausDependencyToFasterXML("2.x"))
                        .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                                "jackson-core-asl",
                                "jackson-mapper-asl",
                                "joda-time")),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.annotate.JsonDeserialize;
                                        import org.codehaus.jackson.map.ext.JodaDeserializers.DateTimeDeserializer;
                                        import org.joda.time.DateTime;

                                        class Classified {
                                            @JsonDeserialize(using = DateTimeDeserializer.class)
                                            private DateTime created;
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
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(pom -> assertThat(pom).containsPattern(
                                        "<artifactId>jackson-datatype-joda</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>").actual())
                        )
                )
        );
    }

    private static final Recipe CODEHAUS_TO_FASTERXML = Environment.builder()
            .scanRuntimeClasspath("org.openrewrite.java.jackson")
            .build()
            .activateRecipes("org.openrewrite.java.jackson.CodehausToFasterXML");

    //language=xml
    private static final String PARENT_OF_API_AND_WEB = """
            <project>
                <modelVersion>4.0.0</modelVersion>
                <groupId>com.mycompany.app</groupId>
                <artifactId>parent</artifactId>
                <version>1</version>
                <packaging>pom</packaging>
                <modules>
                    <module>api</module>
                    <module>web</module>
                </modules>
            </project>
            """;

    //language=xml
    private static final String API_WITH_TRANSITIVE_JACKSON_1 = """
            <project>
                <parent>
                    <groupId>com.mycompany.app</groupId>
                    <artifactId>parent</artifactId>
                    <version>1</version>
                </parent>
                <modelVersion>4.0.0</modelVersion>
                <artifactId>api</artifactId>
                <dependencies>
                    <dependency>
                        <groupId>org.apache.avro</groupId>
                        <artifactId>avro</artifactId>
                        <version>1.7.7</version>
                    </dependency>
                </dependencies>
            </project>
            """;

    private static void assertJackson2Aligned(Xml.Document pom) {
        MavenResolutionResult mrr = pom.getMarkers().findFirst(MavenResolutionResult.class).orElseThrow();
        String databind = mrr.findDependencies("com.fasterxml.jackson.core", "jackson-databind", Scope.Test)
                .getFirst().getVersion();
        assertThat(databind).doesNotStartWith("2.6.");
        for (String ga : List.of("com.fasterxml.jackson.core:jackson-core", "com.fasterxml.jackson.core:jackson-annotations",
                "com.fasterxml.jackson.datatype:jackson-datatype-joda")) {
            String groupId = ga.substring(0, ga.indexOf(':'));
            String artifactId = ga.substring(ga.indexOf(':') + 1);
            assertThat(mrr.findDependencies(groupId, artifactId, Scope.Test))
                    .allSatisfy(d -> assertThat(AlignJackson2AcrossMigratedModules.olderMinor(d.getVersion(), databind))
                            .as(artifactId + " " + d.getVersion() + " beside jackson-databind " + databind)
                            .isFalse());
        }
    }

    @Test
    void moduleIsAlignedWithASiblingWhoseSwappedCompanionBringsTheNewestJackson2() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                pomXml(PARENT_OF_API_AND_WEB),
                mavenProject("api",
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
                                            <artifactId>api</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.6.1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-jaxrs</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                ),
                mavenProject("web",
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
                                            <artifactId>web</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>api</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // api's swapped jackson-jaxrs-json-provider is of the newest Jackson 2, which web aligns with
                                spec -> spec.after(actual -> assertThat(actual).contains("<artifactId>jackson-databind</artifactId>").actual())
                        )
                )
        );
    }

    @Test
    void moduleThatOnlyTestsAMigratedModuleKeepsItsOwnJackson2() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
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
                                        <module>lib</module>
                                        <module>sample</module>
                                        <module>jaxrs</module>
                                    </modules>
                                </project>
                                """
                ),
                mavenProject("lib",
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
                                            <artifactId>lib</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>2.6.4</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                ),
                mavenProject("sample",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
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
                                            <artifactId>sample</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                ),
                mavenProject("jaxrs",
                        // Only its tests reach the migrated sample, so its own library keeps the Jackson 2 it is written against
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
                                            <artifactId>jaxrs</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>lib</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>sample</artifactId>
                                                    <version>1</version>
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
    void bytecodeChecksBelowJava8AreMarked() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <properties>
                                        <java.level>7</java.level>
                                    </properties>
                                    <dependencies>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mapper-asl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                    <build>
                                        <plugins>
                                            <plugin>
                                                <artifactId>maven-enforcer-plugin</artifactId>
                                                <executions>
                                                    <execution>
                                                        <goals>
                                                            <goal>enforce</goal>
                                                        </goals>
                                                        <configuration>
                                                            <rules>
                                                                <enforceBytecodeVersion>
                                                                    <maxJdkVersion>1.${java.level}</maxJdkVersion>
                                                                </enforceBytecodeVersion>
                                                            </rules>
                                                        </configuration>
                                                    </execution>
                                                </executions>
                                            </plugin>
                                        </plugins>
                                    </build>
                                </project>
                                """,
                        spec -> spec.after(actual -> assertThat(actual)
                                .contains("<!--~~(Jackson 2 is Java 8 bytecode from 2.13 on, and this build's enforceBytecodeVersion " +
                                        "allows only Java 7: raise the build to Java 8, or exclude Jackson 2 from the rule)~~>--><dependency>")
                                .contains("<artifactId>jackson-databind</artifactId>").actual())
                )
        );
    }

    @Test
    void bytecodeChecksOfJava8AreLeftAlone() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-app</artifactId>
                                    <version>1</version>
                                    <properties>
                                        <java.level>8</java.level>
                                    </properties>
                                    <dependencies>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mapper-asl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                    <build>
                                        <plugins>
                                            <plugin>
                                                <artifactId>maven-enforcer-plugin</artifactId>
                                                <executions>
                                                    <execution>
                                                        <goals>
                                                            <goal>enforce</goal>
                                                        </goals>
                                                        <configuration>
                                                            <rules>
                                                                <enforceBytecodeVersion>
                                                                    <maxJdkVersion>1.${java.level}</maxJdkVersion>
                                                                </enforceBytecodeVersion>
                                                            </rules>
                                                        </configuration>
                                                    </execution>
                                                </executions>
                                            </plugin>
                                        </plugins>
                                    </build>
                                </project>
                                """,
                        spec -> spec.after(actual -> assertThat(actual)
                                .doesNotContain("~~(")
                                .contains("<artifactId>jackson-databind</artifactId>").actual())
                )
        );
    }

    @Test
    void pluginToolsTooOldToReadTheNewestJackson2AreMarked() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                //language=xml
                pomXml(
                        """
                                <project>
                                    <modelVersion>4.0.0</modelVersion>
                                    <groupId>com.mycompany.app</groupId>
                                    <artifactId>my-plugin</artifactId>
                                    <version>1</version>
                                    <packaging>maven-plugin</packaging>
                                    <dependencies>
                                        <dependency>
                                            <groupId>org.codehaus.jackson</groupId>
                                            <artifactId>jackson-mapper-asl</artifactId>
                                            <version>1.9.13</version>
                                        </dependency>
                                    </dependencies>
                                    <build>
                                        <plugins>
                                            <plugin>
                                                <groupId>org.apache.maven.plugins</groupId>
                                                <artifactId>maven-plugin-plugin</artifactId>
                                                <version>3.3</version>
                                            </plugin>
                                        </plugins>
                                    </build>
                                </project>
                                """,
                        spec -> spec.after(actual -> assertThat(actual)
                                .contains("<artifactId>jackson-databind</artifactId>")
                                .contains("<!--~~(maven-plugin-plugin 3.3 can't read the Java 21 classes of the newest Jackson 2").actual())
                )
        );
    }

    @Test
    void pluginToolsTooOldToReadTheNewestJackson2AreMarkedAtTheVersionTheParentManages() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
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
                                        <module>my-plugin</module>
                                    </modules>
                                    <build>
                                        <pluginManagement>
                                            <plugins>
                                                <plugin>
                                                    <groupId>org.apache.maven.plugins</groupId>
                                                    <artifactId>maven-plugin-plugin</artifactId>
                                                    <version>3.4</version>
                                                </plugin>
                                            </plugins>
                                        </pluginManagement>
                                    </build>
                                </project>
                                """
                ),
                mavenProject("my-plugin",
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
                                            <artifactId>my-plugin</artifactId>
                                            <packaging>maven-plugin</packaging>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                            <build>
                                                <plugins>
                                                    <plugin>
                                                        <groupId>org.apache.maven.plugins</groupId>
                                                        <artifactId>maven-plugin-plugin</artifactId>
                                                    </plugin>
                                                </plugins>
                                            </build>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> assertThat(actual)
                                        .contains("<artifactId>jackson-databind</artifactId>")
                                        .contains("<!--~~(maven-plugin-plugin 3.4 can't read the Java 21 classes of the newest Jackson 2").actual())
                        )
                )
        );
    }

    @Test
    void jacksonAnnotationsSharingARaisedVersionPropertyGetsAVersionItHas() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(
                                """
                                        import org.codehaus.jackson.map.ObjectMapper;
                                        import org.codehaus.jackson.type.TypeReference;

                                        import java.util.Map;

                                        class Json {
                                            Map<String, String> read(String json) throws Exception {
                                                return new ObjectMapper().readValue(json, new TypeReference<Map<String, String>>() {});
                                            }
                                        }
                                        """, spec -> spec.after(actual -> actual))),
                        pomXml(
                                """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.mycompany.app</groupId>
                                            <artifactId>my-app</artifactId>
                                            <version>1</version>
                                            <properties>
                                                <jackson-mapper.version>1.9.13</jackson-mapper.version>
                                                <jackson.version>2.8.9</jackson.version>
                                            </properties>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>${jackson-mapper.version}</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-core</artifactId>
                                                    <version>${jackson.version}</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-databind</artifactId>
                                                    <version>${jackson.version}</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>${jackson.version}</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> {
                                    Matcher property = Pattern.compile("<jackson.version>2\\.(\\d+)\\.\\d+</jackson.version>").matcher(actual);
                                    assertThat(property.find()).as(actual).isTrue();
                                    return assertThat(actual).containsPattern("<artifactId>jackson-annotations</artifactId>\\s*<version>2\\." +
                                            property.group(1) + "</version>")
                                            .containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>\\$\\{jackson.version}</version>")
                                            .doesNotContain("Unable to download").actual();
                                })
                        ))
        );
    }

    @Test
    void pluginToolsAreNotMarkedOutsideMavenPlugins() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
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
                                    <build>
                                        <pluginManagement>
                                            <plugins>
                                                <plugin>
                                                    <artifactId>maven-plugin-plugin</artifactId>
                                                    <version>2.7</version>
                                                </plugin>
                                            </plugins>
                                        </pluginManagement>
                                    </build>
                                </project>
                                """,
                        spec -> spec.after(actual -> assertThat(actual)
                                .contains("<artifactId>jackson-databind</artifactId>")
                                .doesNotContain("<!--~~(").actual())
                )
        );
    }

    @Test
    void stepsOfTheDependencyMigrationAreNotRecipesOfTheirOwn() {
        assertThat(Environment.builder().scanRuntimeClasspath("org.openrewrite.java.jackson").build().listRecipes())
                .extracting(Recipe::getName)
                .contains("org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML")
                .doesNotContain(
                        "org.openrewrite.java.jackson.codehaus.AlignJackson2AcrossMigratedModules",
                        "org.openrewrite.java.jackson.codehaus.LeaveJackson2VersionsToSpringDependencyManagement",
                        "org.openrewrite.java.jackson.codehaus.UpgradeJackson2ForJackson1Modules",
                        "org.openrewrite.java.jackson.codehaus.UpgradeTransitiveJackson2ForJackson1Modules",
                        "org.openrewrite.java.jackson.codehaus.AddJodaModuleToJackson1ModulesOfJoda",
                        "org.openrewrite.java.jackson.codehaus.AlignJackson2ForJackson1Modules",
                        "org.openrewrite.java.jackson.codehaus.MigratePropertyNamingStrategy",
                        "org.openrewrite.java.jackson.codehaus.OutsideJackson1Packages",
                        "org.openrewrite.java.jackson.codehaus.FindPluginToolsThatCantReadJackson2");
    }

    @Test
    void transitiveJackson2IsNotHeldBackBelowWhatASiblingModuleGets() {
        rewriteRun(
                spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                pomXml(PARENT_OF_API_AND_WEB),
                mavenProject("api",
                        //language=java
                        srcMainJava(java(MAPPER_USER)),
                        pomXml(API_WITH_TRANSITIVE_JACKSON_1, spec -> spec.after(actual -> assertThat(actual).contains("<artifactId>jackson-databind</artifactId>").actual()))
                ),
                mavenProject("web",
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
                                            <artifactId>web</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>api</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.1.0</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // api gets the newest jackson-databind, which a 2.6.7 managed here would pull down
                                spec -> spec.after(actual -> assertThat(actual).doesNotContain("<version>2.6.7</version>").actual()).afterRecipe(CodehausDependencyToFasterXMLTest::assertJackson2Aligned)
                        )
                )
        );
    }

    @Test
    void siblingModulesLeaveJackson2ToTheVersionTheParentManages() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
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
                                        <module>api</module>
                                        <module>web</module>
                                    </modules>
                                    <dependencyManagement>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.fasterxml.jackson</groupId>
                                                <artifactId>jackson-bom</artifactId>
                                                <version>2.17.2</version>
                                                <type>pom</type>
                                                <scope>import</scope>
                                            </dependency>
                                        </dependencies>
                                    </dependencyManagement>
                                </project>
                                """
                ),
                mavenProject("api",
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
                                            <artifactId>api</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>org.codehaus.jackson</groupId>
                                                    <artifactId>jackson-mapper-asl</artifactId>
                                                    <version>1.9.13</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                spec -> spec.after(actual -> actual)
                        )
                ),
                mavenProject("web",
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
                                            <artifactId>web</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>api</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.2.6</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """
                        )
                )
        );
    }

    @Test
    void jodaModuleAddedBesideJacksonAnnotationsGetsAVersionItHas() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
                mavenProject("my-app",
                        //language=java
                        srcMainJava(java(MAPPER_USER, spec -> spec.after(actual -> actual))),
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
                                                    <groupId>org.apache.avro</groupId>
                                                    <artifactId>avro</artifactId>
                                                    <version>1.7.7</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.fasterxml.jackson.core</groupId>
                                                    <artifactId>jackson-annotations</artifactId>
                                                    <version>2.21</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                    <version>2.9.9</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // jackson-annotations is released as 2.N, the other Jackson 2 artifacts only as 2.N.P
                                spec -> spec.after(actual -> assertThat(actual).containsPattern(
                                        "<artifactId>jackson-datatype-joda</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>").actual())
                        )
                )
        );
    }

    @Test
    void jackson2AddedBesideASiblingModuleFollowsTheNewestItGets() {
        rewriteRun(
                spec -> spec.recipe(CODEHAUS_TO_FASTERXML),
                pomXml(PARENT_OF_API_AND_WEB),
                mavenProject("api",
                        //language=java
                        srcMainJava(java(MAPPER_USER, spec -> spec.after(actual -> actual))),
                        pomXml(API_WITH_TRANSITIVE_JACKSON_1, spec -> spec.after(actual -> actual))
                ),
                mavenProject("web",
                        //language=java
                        srcMainJava(java(MAPPER_USER.replace("class Mapper", "class WebMapper"), spec -> spec.after(actual -> actual))),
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
                                            <artifactId>web</artifactId>
                                            <dependencies>
                                                <dependency>
                                                    <groupId>io.dropwizard.metrics</groupId>
                                                    <artifactId>metrics-json</artifactId>
                                                    <version>3.2.6</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>com.mycompany.app</groupId>
                                                    <artifactId>api</artifactId>
                                                    <version>1</version>
                                                </dependency>
                                                <dependency>
                                                    <groupId>joda-time</groupId>
                                                    <artifactId>joda-time</artifactId>
                                                    <version>2.9.9</version>
                                                </dependency>
                                            </dependencies>
                                        </project>
                                        """,
                                // jackson-datatype-joda at the 2.6.6 of metrics-json would bring jackson-core 2.6.6 nearer than the
                                // newest jackson-databind that api brings, which doesn't compile against it
                                spec -> spec.after(actual -> assertThat(actual).contains("<artifactId>jackson-datatype-joda</artifactId>")
                                        .doesNotContain("<version>2.6.6</version>").actual()).afterRecipe(CodehausDependencyToFasterXMLTest::assertJackson2Aligned)
                        )
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void transitiveJackson2IsNotHeldBackWhereJackson26OrNewerIsDeclared() {
            rewriteRun(
                    spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                    mavenProject("my-app",
                            //language=java
                            srcMainJava(java(MAPPER_USER)),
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
                                                        <groupId>com.fasterxml.jackson.core</groupId>
                                                        <artifactId>jackson-databind</artifactId>
                                                        <version>2.12.7</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>org.apache.avro</groupId>
                                                        <artifactId>avro</artifactId>
                                                        <version>1.7.7</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>org.glassfish.jersey.media</groupId>
                                                        <artifactId>jersey-media-json-jackson</artifactId>
                                                        <version>2.22.2</version>
                                                    </dependency>
                                                </dependencies>
                                            </project>
                                            """
                            )
                    )
            );
        }

        @Test
        void jackson2Below26IsKeptWithoutJackson1() {
            rewriteRun(
                    spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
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
                                                <groupId>com.fasterxml.jackson.core</groupId>
                                                <artifactId>jackson-databind</artifactId>
                                                <version>2.4.0</version>
                                            </dependency>
                                        </dependencies>
                                    </project>
                                    """
                    )
            );
        }

        @Test
        void declaredJackson2VersionIsKept() {
            rewriteRun(
                    spec -> spec.recipe(new CodehausDependencyToFasterXML(null)),
                    mavenProject("my-app",
                            //language=java
                            srcMainJava(java(MAPPER_USER)),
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
                                                        <groupId>com.fasterxml.jackson.core</groupId>
                                                        <artifactId>jackson-databind</artifactId>
                                                        <version>2.12.7</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>org.apache.avro</groupId>
                                                        <artifactId>avro</artifactId>
                                                        <version>1.7.7</version>
                                                    </dependency>
                                                </dependencies>
                                            </project>
                                            """
                            )
                    )
            );
        }

        @Test
        void coreAndAnnotationsLeftAloneWhereJackson1OnlyArrivesTransitively() {
            rewriteRun(
                    spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
                    mavenProject("my-app",
                            //language=java
                            srcMainJava(java(
                                    """
                                            class NoJackson1 {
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
                                                        <groupId>org.apache.avro</groupId>
                                                        <artifactId>avro</artifactId>
                                                        <version>1.7.7</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>com.fasterxml.jackson.datatype</groupId>
                                                        <artifactId>jackson-datatype-joda</artifactId>
                                                        <version>2.8.11</version>
                                                    </dependency>
                                                    <dependency>
                                                        <groupId>com.fasterxml.jackson.core</groupId>
                                                        <artifactId>jackson-databind</artifactId>
                                                        <version>2.9.9</version>
                                                    </dependency>
                                                </dependencies>
                                            </project>
                                            """
                            )
                    )
            );
        }

        @Test
        void packagingLeftAloneWhereJackson1OnlyArrivesTransitively() {
            rewriteRun(
                    spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
                    mavenProject("my-job",
                            //language=java
                            srcMainJava(java(
                                    """
                                            class NoJackson1 {
                                            }
                                            """
                            )),
                            //language=xml
                            pomXml(
                                    """
                                            <project>
                                                <modelVersion>4.0.0</modelVersion>
                                                <groupId>com.mycompany.app</groupId>
                                                <artifactId>my-job</artifactId>
                                                <version>1</version>
                                                <dependencies>
                                                    <dependency>
                                                        <groupId>org.apache.avro</groupId>
                                                        <artifactId>avro</artifactId>
                                                        <version>1.7.7</version>
                                                    </dependency>
                                                </dependencies>
                                                <build>
                                                    <plugins>
                                                        <plugin>
                                                            <groupId>org.apache.maven.plugins</groupId>
                                                            <artifactId>maven-shade-plugin</artifactId>
                                                            <version>3.2.4</version>
                                                            <configuration>
                                                                <artifactSet>
                                                                    <includes>
                                                                        <include>org.apache.avro:avro</include>
                                                                        <include>org.codehaus.jackson:*</include>
                                                                    </includes>
                                                                </artifactSet>
                                                                <relocations>
                                                                    <relocation>
                                                                        <pattern>org.codehaus.jackson</pattern>
                                                                        <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                                    </relocation>
                                                                </relocations>
                                                            </configuration>
                                                        </plugin>
                                                    </plugins>
                                                </build>
                                            </project>
                                            """
                            ),
                            //language=xml
                            xml(
                                    """
                                            <assembly>
                                                <id>dist</id>
                                                <dependencySets>
                                                    <dependencySet>
                                                        <includes>
                                                            <include>org.codehaus.jackson:jackson-core-asl</include>
                                                        </includes>
                                                    </dependencySet>
                                                </dependencySets>
                                            </assembly>
                                            """,
                                    spec -> spec.path("src/main/assembly/dist.xml")
                            )
                    )
            );
        }
    }
}
