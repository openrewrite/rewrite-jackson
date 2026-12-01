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

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.config.Environment;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.List;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.gradle.Assertions.buildGradle;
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

    /**
     * The dependency migration together with the upgrade of Jackson 2 below 2.6 that {@code CodehausToFasterXML}
     * runs before it.
     */
    private static final Recipe WITH_MINIMUM_JACKSON_2 = Environment.builder()
      .scanRuntimeClasspath("org.openrewrite.java.jackson")
      .build()
      .activateRecipes(
        "org.openrewrite.java.jackson.codehaus.UpgradeJackson2ForJackson1Modules",
        "org.openrewrite.java.jackson.codehaus.CodehausDependencyToFasterXML");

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
          // jackson-databind has patch releases of 2.6.7, the latest of which the upgrade picks once it is added
          spec -> spec.recipe(WITH_MINIMUM_JACKSON_2).expectedCyclesThatMakeChanges(2),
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
                            <version>2.6.7.5</version>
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

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void jackson2VersionPropertyBelow26IsUpgradedTo267() {
        rewriteRun(
          spec -> spec.recipe(WITH_MINIMUM_JACKSON_2),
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
                    <properties>
                        <jackson.version>2.4.0</jackson.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>${jackson.version}</version>
                        </dependency>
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
                    <properties>
                        <jackson.version>2.6.7</jackson.version>
                    </properties>
                    <dependencies>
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
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void gradleJackson2Below26IsUpgradedTo267() {
        rewriteRun(
          spec -> spec.recipe(WITH_MINIMUM_JACKSON_2).expectedCyclesThatMakeChanges(2).beforeRecipe(withToolingApi()),
          mavenProject("my-app",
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
                    implementation 'com.fasterxml.jackson.core:jackson-databind:2.4.0'
                    implementation 'org.codehaus.jackson:jackson-smile:1.9.13'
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
                    implementation 'com.fasterxml.jackson.core:jackson-databind:2.6.7.5'
                    implementation 'com.fasterxml.jackson.dataformat:jackson-dataformat-smile:2.6.7'
                }
                """
            )
          )
        );
    }

    @Test
    void jackson2Below26IsKeptWithoutJackson1() {
        rewriteRun(
          spec -> spec.recipe(WITH_MINIMUM_JACKSON_2),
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

    @Disabled("needs ChangeDependency to drop the old declaration where the new artifact is already declared")
    @Test
    void jackson1RemovedWhereJackson2CounterpartIsAlreadyDeclared() {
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
                    <properties>
                        <jackson.version>2.9.10</jackson.version>
                        <jackson1.version>1.9.13</jackson1.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId>
                                <version>${jackson.version}</version>
                            </dependency>
                            <dependency>
                                <groupId>com.fasterxml.jackson.jaxrs</groupId>
                                <artifactId>jackson-jaxrs-json-provider</artifactId>
                                <version>${jackson.version}</version>
                            </dependency>
                            <dependency>
                                <groupId>org.codehaus.jackson</groupId>
                                <artifactId>jackson-mapper-asl</artifactId>
                                <version>${jackson1.version}</version>
                            </dependency>
                            <dependency>
                                <groupId>org.codehaus.jackson</groupId>
                                <artifactId>jackson-jaxrs</artifactId>
                                <version>${jackson1.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-databind</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>org.codehaus.jackson</groupId>
                            <artifactId>jackson-mapper-asl</artifactId>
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
                    <properties>
                        <jackson.version>2.9.10</jackson.version>
                        <jackson1.version>1.9.13</jackson1.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId>
                                <version>${jackson.version}</version>
                            </dependency>
                            <dependency>
                                <groupId>com.fasterxml.jackson.jaxrs</groupId>
                                <artifactId>jackson-jaxrs-json-provider</artifactId>
                                <version>${jackson.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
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
    void testScopeWhenOnlyTestsUseJackson1() {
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

    @Disabled("needs AddDependency to take the scope or configuration of an existing declaration")
    @Test
    void addedArtifactKeepsProvidedScopeOfJackson1() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.14.x")),
          mavenProject("my-app",
            //language=java
            srcMainJava(java(
              """
                import org.codehaus.jackson.annotate.JsonIgnore;

                class Bean {
                    @JsonIgnore
                    String secret;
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
                            <scope>provided</scope>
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
                            <scope>provided</scope>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>2.14.3</version>
                            <scope>provided</scope>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Disabled("needs AddDependency to take the scope or configuration of an existing declaration")
    @Test
    void gradleAddedArtifactKeepsCompileOnlyConfigurationOfJackson1() {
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
                    compileOnly 'org.codehaus.jackson:jackson-core-asl:1.9.13'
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
                    compileOnly 'com.fasterxml.jackson.core:jackson-core:2.14.3'
                    compileOnly "com.fasterxml.jackson.core:jackson-databind:2.14.3"
                }
                """
            )
          )
        );
    }

    @Disabled("needs Gradle AddDependency and ChangeDependency to leave out the version where a platform manages the group")
    @Test
    void gradleAddedArtifactTakesVersionFromJacksonPlatform() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                    implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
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
                    implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
                    implementation "com.fasterxml.jackson.core:jackson-databind"
                    implementation 'org.apache.avro:avro:1.7.7'
                }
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
                    implementation "com.fasterxml.jackson.core:jackson-databind:2.14.3"
                    implementation 'org.apache.avro:avro:1.7.7'
                }
                """
            )
          )
        );
    }

    @Disabled("needs ChangeDependency to drop the old declaration where the new artifact is already declared")
    @Test
    void gradleJackson1RemovedWhereJackson2CounterpartIsAlreadyDeclared() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                    implementation 'com.fasterxml.jackson.core:jackson-databind:2.9.10'
                    implementation 'org.codehaus.jackson:jackson-mapper-asl:1.9.13'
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
                    implementation 'com.fasterxml.jackson.core:jackson-databind:2.9.10'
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
              "jackson-core-asl", "jackson-mapper-asl", "jackson-jaxrs-1")),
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
              spec -> spec.after(pom -> {
                  assertThat(pom).containsPattern("<artifactId>jackson-annotations</artifactId>\\s*<version>[^<]+</version>\\s*</dependency>");
                  return pom;
              })
            )
          )
        );
    }

    @Test
    void multiModuleMainAnnotationsWithTestOnlyDatabind() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x"))
            .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl", "jackson-mapper-asl", "jackson-jaxrs-1")),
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
              spec -> spec.after(pom -> {
                  assertThat(pom).containsPattern("<artifactId>jackson-annotations</artifactId>\\s*<version>2\\.\\d+</version>\\s*</dependency>");
                  assertThat(pom).containsPattern("<artifactId>jackson-databind</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>\\s*<scope>test</scope>");
                  return pom;
              })
            )
          )
        );
    }

    @Disabled("needs AddDependency familyPattern to keep the family's version property or managed version, and align artifacts on a different version scheme")
    @Test
    void annotationsTakeTheMinorVersionOfJackson2From220() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")),
          mavenProject("my-app",
            //language=java
            srcMainJava(java(
              """
                import org.codehaus.jackson.annotate.JsonIgnore;

                class Dto {
                    @JsonIgnore
                    String name;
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
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>2.21.0</version>
                        </dependency>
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
                            <artifactId>jackson-annotations</artifactId>
                            <version>2.21</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>2.21.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Disabled("needs Gradle AddDependency to add to implementation where only testImplementation declares the artifact, leaving that declaration alone")
    @Test
    void gradleMainCodeGetsDatabindThatOnlyTestsDeclare() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                    testImplementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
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
                    implementation "com.fasterxml.jackson.core:jackson-databind:2.12.7"
                    implementation 'org.apache.avro:avro:1.7.7'
                    testImplementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
                }
                """
            )
          )
        );
    }

    @Disabled("needs Gradle AddDependency to add to implementation where only testImplementation declares the artifact, leaving that declaration alone")
    @Test
    void gradleDatabindAlreadyOnTheClasspathTransitivelyIsNotAdded() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                    implementation 'com.fasterxml.jackson.datatype:jackson-datatype-jsr310:2.12.7'
                    testImplementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
                }
                """
            )
          )
        );
    }

    @Disabled("needs Gradle AddDependency to add to implementation where only testImplementation declares the artifact, leaving that declaration alone")
    @Test
    void gradleTestCodeCoveredByMainDeclaration() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
          mavenProject("my-app",
            //language=java
            srcTestJava(java(MAPPER_USER)),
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
                    implementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
                }
                """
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

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void swappedCompanionTakesVersionOfDeclaredJackson2() {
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
                  <dependencies>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-core</artifactId>
                          <version>2.6.1</version>
                      </dependency>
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
                          <version>2.6.1</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-databind</artifactId>
                          <version>2.6.1</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.jaxrs</groupId>
                          <artifactId>jackson-jaxrs-json-provider</artifactId>
                          <version>2.6.1</version>
                      </dependency>
                  </dependencies>
              </project>
              """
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

    @Disabled("needs Gradle AddDependency and ChangeDependency to leave out the version where a platform manages the group")
    @Test
    void gradleSwappedCompanionLeavesVersionToJacksonPlatform() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                  implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
                  implementation 'org.codehaus.jackson:jackson-smile:1.9.13'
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
                  implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
                  implementation 'com.fasterxml.jackson.dataformat:jackson-dataformat-smile'
              }
              """
          )
        );
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void gradleSwappedCompanionTakesVersionOfDeclaredJackson2() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                  implementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
                  implementation 'org.codehaus.jackson:jackson-smile:1.9.13'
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
                  implementation 'com.fasterxml.jackson.core:jackson-databind:2.12.7'
                  implementation 'com.fasterxml.jackson.dataformat:jackson-dataformat-smile:2.12.7'
              }
              """
          )
        );
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void swappedCompanionTakesVersionPropertyOfDeclaredJackson2() {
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
                  <properties>
                      <jackson.version>2.12.7</jackson.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-databind</artifactId>
                          <version>${jackson.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>org.codehaus.jackson</groupId>
                          <artifactId>jackson-xc</artifactId>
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
                  <properties>
                      <jackson.version>2.12.7</jackson.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-databind</artifactId>
                          <version>${jackson.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.module</groupId>
                          <artifactId>jackson-module-jaxb-annotations</artifactId>
                          <version>${jackson.version}</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void coreAndAnnotationsThatAnEarlierModuleWouldMakeOlderAreAligned() {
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
                            <groupId>com.fasterxml.jackson.datatype</groupId>
                            <artifactId>jackson-datatype-joda</artifactId>
                            <version>2.8.11</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.datatype</groupId>
                            <artifactId>jackson-datatype-jsr310</artifactId>
                            <version>2.9.9</version>
                        </dependency>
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
                            <artifactId>jackson-annotations</artifactId>
                            <version>2.9.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>2.9.9</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.datatype</groupId>
                            <artifactId>jackson-datatype-joda</artifactId>
                            <version>2.8.11</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.datatype</groupId>
                            <artifactId>jackson-datatype-jsr310</artifactId>
                            <version>2.9.9</version>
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

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void coreAndAnnotationsAlignedWhereJackson1ArrivesTransitivelyAndTheCodeUsesIt() {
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
                            <version>2.9.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-core</artifactId>
                            <version>2.9.9</version>
                        </dependency>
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

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void coreAndAnnotationsThatDependencyManagementManagesAreLeftToIt() {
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
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-annotations</artifactId>
                                <version>2.8.0</version>
                            </dependency>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-core</artifactId>
                                <version>2.8.11</version>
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
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-databind</artifactId>
                            <version>2.9.9</version>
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
                                <version>2.8.0</version>
                            </dependency>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-core</artifactId>
                                <version>2.8.11</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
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

    @Disabled("needs Gradle AddDependency and ChangeDependency to leave out the version where a platform manages the group")
    @Test
    void gradleMapNotationSwapLeavesVersionToJacksonPlatform() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x")).beforeRecipe(withToolingApi()),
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
                  implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
                  implementation group: 'org.codehaus.jackson', name: 'jackson-smile', version: '1.9.13'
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
                  implementation platform('com.fasterxml.jackson:jackson-bom:2.12.7')
                  implementation group: 'com.fasterxml.jackson.dataformat', name: 'jackson-dataformat-smile'
              }
              """
          )
        );
    }

    @Disabled("needs ChangeDependency to write the resolved version where it can't read the version property")
    @Test
    void swapTakesResolvedVersionWhereThePropertyIsNoVersionChangeDependencyReads() {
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
                  <properties>
                      <com.fasterxml.jackson.version>2.9.10</com.fasterxml.jackson.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.fasterxml.jackson.datatype</groupId>
                          <artifactId>jackson-datatype-guava</artifactId>
                          <version>${com.fasterxml.jackson.version}</version>
                      </dependency>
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
            """
              <project>
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>com.mycompany.app</groupId>
                  <artifactId>my-app</artifactId>
                  <version>1</version>
                  <properties>
                      <com.fasterxml.jackson.version>2.9.10</com.fasterxml.jackson.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.fasterxml.jackson.datatype</groupId>
                          <artifactId>jackson-datatype-guava</artifactId>
                          <version>${com.fasterxml.jackson.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-core</artifactId>
                          <version>2.9.10</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-databind</artifactId>
                          <version>2.9.10</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void shadeArtifactSetFiltersAndRelocationFollowTheSwap() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.12.x")),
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
                  <build>
                      <plugins>
                          <plugin>
                              <groupId>org.apache.maven.plugins</groupId>
                              <artifactId>maven-shade-plugin</artifactId>
                              <version>3.2.4</version>
                              <executions>
                                  <execution>
                                      <phase>package</phase>
                                      <goals>
                                          <goal>shade</goal>
                                      </goals>
                                      <configuration>
                                          <artifactSet>
                                              <includes>
                                                  <include>org.apache.commons:commons-lang3</include>
                                                  <include>org.codehaus.jackson:jackson-mapper-asl</include>
                                                  <include>org.codehaus.jackson:jackson-core-asl</include>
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
                                                  <excludes>
                                                      <exclude>org.codehaus.jackson.annotate.*</exclude>
                                                  </excludes>
                                              </relocation>
                                          </relocations>
                                      </configuration>
                                  </execution>
                              </executions>
                          </plugin>
                      </plugins>
                  </build>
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
                          <version>2.12.7</version>
                      </dependency>
                      <dependency>
                          <groupId>com.fasterxml.jackson.core</groupId>
                          <artifactId>jackson-databind</artifactId>
                          <version>2.12.7</version>
                      </dependency>
                  </dependencies>
                  <build>
                      <plugins>
                          <plugin>
                              <groupId>org.apache.maven.plugins</groupId>
                              <artifactId>maven-shade-plugin</artifactId>
                              <version>3.2.4</version>
                              <executions>
                                  <execution>
                                      <phase>package</phase>
                                      <goals>
                                          <goal>shade</goal>
                                      </goals>
                                      <configuration>
                                          <artifactSet>
                                              <includes>
                                                  <include>org.apache.commons:commons-lang3</include>
                                                  <include>com.fasterxml.jackson.core:jackson-databind</include>
                                                  <include>com.fasterxml.jackson.core:jackson-annotations</include>
                                                  <include>com.fasterxml.jackson.core:jackson-core</include>
                                              </includes>
                                          </artifactSet>
                                          <filters>
                                              <filter>
                                                  <artifact>com.fasterxml.jackson.core:jackson-databind</artifact>
                                                  <excludes>
                                                      <exclude>META-INF/*.SF</exclude>
                                                  </excludes>
                                              </filter>
                                          </filters>
                                          <relocations>
                                              <relocation>
                                                  <pattern>com.fasterxml.jackson</pattern>
                                                  <shadedPattern>com.mycompany.shaded.jackson</shadedPattern>
                                                  <excludes>
                                                      <exclude>com.fasterxml.jackson.annotation.*</exclude>
                                                  </excludes>
                                              </relocation>
                                          </relocations>
                                      </configuration>
                                  </execution>
                              </executions>
                          </plugin>
                      </plugins>
                  </build>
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
              spec -> spec.after(pom -> {
                  assertThat(pom).contains("<artifactId>jackson-databind</artifactId>").doesNotContain("org.codehaus.jackson");
                  return pom;
              })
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
              spec -> spec.after(pom -> {
                  assertThat(pom)
                    .doesNotContain("org.codehaus.jackson")
                    .contains("<include>com.fasterxml.jackson.core:jackson-databind</include>")
                    .contains("<pattern>com.fasterxml.jackson</pattern>");
                  return pom;
              })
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
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.map"))
          .isEqualTo("com.fasterxml.jackson.databind");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org/codehaus/jackson/map/ext/**"))
          .isEqualTo("com/fasterxml/jackson/databind/ext/**");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.xc.JaxbAnnotationIntrospector"))
          .isEqualTo("com.fasterxml.jackson.module.jaxb.JaxbAnnotationIntrospector");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.JsonParser"))
          .isEqualTo("com.fasterxml.jackson.core.JsonParser");
        assertThat(ChangeJackson1PackagingReferences.jackson2Package("org.codehaus.jackson.*"))
          .isEqualTo("com.fasterxml.jackson.core.*");
    }

    @Disabled("needs ChangeDependency to take the version of the build's artifacts matching a familyPattern, as AddDependency does")
    @Test
    void swapsAndAddsAlignToJackson2VersionManagedInParent() {
        rewriteRun(
          spec -> spec.recipe(new CodehausDependencyToFasterXML("2.x"))
            .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl", "jackson-mapper-asl", "jackson-jaxrs-1")),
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
                  <properties>
                      <fasterxml.jackson.version>2.10.0</fasterxml.jackson.version>
                  </properties>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.fasterxml.jackson.core</groupId>
                              <artifactId>jackson-databind</artifactId>
                              <version>${fasterxml.jackson.version}</version>
                          </dependency>
                          <dependency>
                              <groupId>com.fasterxml.jackson.core</groupId>
                              <artifactId>jackson-core</artifactId>
                              <version>${fasterxml.jackson.version}</version>
                          </dependency>
                          <dependency>
                              <groupId>com.fasterxml.jackson.core</groupId>
                              <artifactId>jackson-annotations</artifactId>
                              <version>${fasterxml.jackson.version}</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
              </project>
              """
          ),
          mavenProject("my-app",
            //language=java
            srcMainJava(java(
              """
                import org.codehaus.jackson.map.ObjectMapper;
                import org.codehaus.jackson.jaxrs.JacksonJsonProvider;

                class Sink {
                    ObjectMapper mapper;
                    JacksonJsonProvider provider;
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
                    <dependencies>
                        <dependency>
                            <groupId>org.codehaus.jackson</groupId>
                            <artifactId>jackson-mapper-asl</artifactId>
                            <version>1.9.13</version>
                        </dependency>
                        <dependency>
                            <groupId>org.codehaus.jackson</groupId>
                            <artifactId>jackson-xc</artifactId>
                            <version>1.9.13</version>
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
                        <dependency>
                            <groupId>com.fasterxml.jackson.jaxrs</groupId>
                            <artifactId>jackson-jaxrs-json-provider</artifactId>
                            <version>2.10.0</version>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.module</groupId>
                            <artifactId>jackson-module-jaxb-annotations</artifactId>
                            <version>2.10.0</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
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
            spec -> spec.after(pom -> {
                assertThat(pom)
                  .contains("<artifactId>jackson-module-jaxb-annotations</artifactId>")
                  .doesNotContain("2.1.5</version>\n        </dependency>\n    </dependencies>\n</project>")
                  .containsPattern("<artifactId>jackson-module-jaxb-annotations</artifactId>\\s*<version>2\\.(1\\d|[2-9]\\d)\\.\\d+</version>");
                return pom;
            })
          )
        );
    }

    @Disabled("needs AddDependency familyPattern to keep the family's version property or managed version, and align artifacts on a different version scheme")
    @Test
    void jodaModuleIsAddedAtTheJackson2VersionThatDependencyManagementSets() {
        rewriteRun(
          spec -> spec
            .recipe(new CodehausDependencyToFasterXML("2.x"))
            .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl", "jackson-mapper-asl", "joda-time")),
          mavenProject("my-app",
            //language=java
            srcMainJava(java(
              """
                import org.codehaus.jackson.map.annotate.JsonSerialize;
                import org.codehaus.jackson.map.ext.JodaSerializers.DateTimeSerializer;
                import org.joda.time.DateTime;

                class Classified {
                    @JsonSerialize(using = DateTimeSerializer.class)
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
                    <properties>
                        <fasterxml.jackson.version>2.10.0</fasterxml.jackson.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId>
                                <version>${fasterxml.jackson.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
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
                    <properties>
                        <fasterxml.jackson.version>2.10.0</fasterxml.jackson.version>
                    </properties>
                    <dependencyManagement>
                        <dependencies>
                            <dependency>
                                <groupId>com.fasterxml.jackson.core</groupId>
                                <artifactId>jackson-databind</artifactId>
                                <version>${fasterxml.jackson.version}</version>
                            </dependency>
                        </dependencies>
                    </dependencyManagement>
                    <dependencies>
                        <dependency>
                            <groupId>com.fasterxml.jackson.core</groupId>
                            <artifactId>jackson-databind</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.fasterxml.jackson.datatype</groupId>
                            <artifactId>jackson-datatype-joda</artifactId>
                            <version>${fasterxml.jackson.version}</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void jodaModuleIsAddedWhereOnlyJodaDeserializersAreUsed() {
        rewriteRun(
          spec -> spec
            .recipe(new CodehausDependencyToFasterXML("2.x"))
            .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
              "jackson-core-asl", "jackson-mapper-asl", "joda-time")),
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
              spec -> spec.after(pom -> {
                  assertThat(pom).containsPattern(
                    "<artifactId>jackson-datatype-joda</artifactId>\\s*<version>2\\.\\d+\\.\\d+</version>");
                  return pom;
              })
            )
          )
        );
    }
}
