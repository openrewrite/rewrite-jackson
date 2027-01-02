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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class UpgradeJackson_2_3_ObjectNodeMethodRenamesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.java.jackson.UpgradeJackson_2_3_ObjectNodeMethodRenames")
          .parser(JavaParser.fromJavaVersion().classpath("jackson-core", "jackson-databind"));
    }

    @DocumentExample
    @Test
    void put() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.node.ObjectNode;

              class Test {
                  JsonNode previous(ObjectNode node, String name, JsonNode value) {
                      return node.put(name, value);
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.node.ObjectNode;

              class Test {
                  JsonNode previous(ObjectNode node, String name, JsonNode value) {
                      return node.replace(name, value);
                  }
              }
              """
          )
        );
    }

    @Test
    void putAll() {
        rewriteRun(
          //language=java
          java(
            """
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.node.ObjectNode;

              import java.util.Map;

              class Test {
                  JsonNode fromMap(ObjectNode node, Map<String, JsonNode> values) {
                      return node.putAll(values);
                  }

                  JsonNode fromNode(ObjectNode node, ObjectNode values) {
                      return node.putAll(values);
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.node.ObjectNode;

              import java.util.Map;

              class Test {
                  JsonNode fromMap(ObjectNode node, Map<String, JsonNode> values) {
                      return node.setAll(values);
                  }

                  JsonNode fromNode(ObjectNode node, ObjectNode values) {
                      return node.setAll(values);
                  }
              }
              """
          )
        );
    }
}
