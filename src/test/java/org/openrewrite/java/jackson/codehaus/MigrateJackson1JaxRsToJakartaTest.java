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
import org.openrewrite.java.marker.JavaSourceSet;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.List;

import static java.util.Collections.emptyMap;
import static org.openrewrite.Tree.randomId;
import static org.openrewrite.java.Assertions.java;

class MigrateJackson1JaxRsToJakartaTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          .recipe(new MigrateJackson1JaxRsToJakarta())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl-1", "jackson-mapper-asl-1", "jackson-jaxrs-1"));
    }

    @DocumentExample
    @Test
    void providerMovesToTheJakartaModuleOnJakartaRs() {
        rewriteRun(
          java(
            """
              import org.codehaus.jackson.jaxrs.JacksonJsonProvider;

              class Providers {
                  Class<?> json = JacksonJsonProvider.class;
              }
              """,
            """
              import com.fasterxml.jackson.jakarta.rs.json.JacksonJsonProvider;

              class Providers {
                  Class<?> json = JacksonJsonProvider.class;
              }
              """,
            spec -> spec.markers(classpathWith("jakarta.ws.rs.core.Response"))
          )
        );
    }

    @Test
    void providerStaysOnJavaxRs() {
        rewriteRun(
          java(
            """
              import org.codehaus.jackson.jaxrs.JacksonJsonProvider;

              class Providers {
                  Class<?> json = JacksonJsonProvider.class;
              }
              """,
            spec -> spec.markers(classpathWith("javax.ws.rs.core.Response"))
          )
        );
    }

    private static JavaSourceSet classpathWith(String type) {
        return new JavaSourceSet(randomId(), "main", List.of(JavaType.ShallowClass.build(type)), emptyMap());
    }
}
