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
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.maven.Assertions.pomXml;

class FindJackson1MappersOfJodaModulesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipeFromResources("org.openrewrite.java.jackson.codehaus.FindJackson1MappersOfJodaModules")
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

    @DocumentExample
    @Test
    void mapperInModuleThatDependsOnJoda() {
        rewriteRun(
          mavenProject("my-app",
            //language=java
            srcMainJava(java(
              """
                import org.codehaus.jackson.map.ObjectMapper;

                class Mapper {
                    ObjectMapper mapper = new ObjectMapper();
                }
                """,
              """
                import org.codehaus.jackson.map.ObjectMapper;

                class Mapper {
                    ObjectMapper mapper = /*~~(Jackson 1 handled Joda types by itself, where Jackson 2 needs com.fasterxml.jackson.datatype.joda.JodaModule of com.fasterxml.jackson.datatype:jackson-datatype-joda: register it on this mapper with registerModule, if it reads or writes Joda types)~~>*/new ObjectMapper();
                }
                """
            )),
            //language=xml
            pomXml(pom("""
                      <dependency>
                          <groupId>joda-time</groupId>
                          <artifactId>joda-time</artifactId>
                          <version>2.12.7</version>
                      </dependency>
              """))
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
            pomXml(pom(""))
          )
        );
    }
}
