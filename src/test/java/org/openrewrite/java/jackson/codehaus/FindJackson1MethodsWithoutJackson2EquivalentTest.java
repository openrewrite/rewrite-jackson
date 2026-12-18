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

class FindJackson1MethodsWithoutJackson2EquivalentTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec
          // the migration, which ends with this recipe
          .recipeFromResources("org.openrewrite.java.jackson.CodehausToFasterXML")
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "jackson-core-asl", "jackson-mapper-asl"));
    }

    @DocumentExample
    @Test
    void marksCallOfMethodJackson2DeclaresWithOtherParameters() {
        rewriteRun(
          //language=java
          java(
            """
              import org.codehaus.jackson.map.JsonSerializer;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.map.SerializationConfig;
              import org.codehaus.jackson.map.ser.BeanSerializerFactory;
              import org.codehaus.jackson.type.JavaType;

              class Test {
                  static final ObjectMapper MAPPER = new ObjectMapper();

                  boolean isBean(Class<?> beanClass) throws Exception {
                      SerializationConfig config = MAPPER.getSerializationConfig();
                      JavaType type = MAPPER.constructType(beanClass);
                      JsonSerializer<?> serializer = BeanSerializerFactory.instance.createSerializer(config, type, null);
                      return serializer != null;
                  }
              }
              """,
            """
              import com.fasterxml.jackson.databind.JavaType;
              import com.fasterxml.jackson.databind.JsonSerializer;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.SerializationConfig;
              import com.fasterxml.jackson.databind.ser.BeanSerializerFactory;

              class Test {
                  static final ObjectMapper MAPPER = new ObjectMapper();

                  boolean isBean(Class<?> beanClass) throws Exception {
                      SerializationConfig config = MAPPER.getSerializationConfig();
                      JavaType type = MAPPER.constructType(beanClass);
                      JsonSerializer<?> serializer = /*~~(Jackson 2's BeanSerializerFactory has no createSerializer taking 3 arguments: call the Jackson 2 method that took over this purpose, or replace it with a com.fasterxml.jackson.databind.Module)~~>*/BeanSerializerFactory.instance.createSerializer(config, type, null);
                      return serializer != null;
                  }
              }
              """
          )
        );
    }

    @Test
    void callsJackson2HasAreLeftAlone() {
        rewriteRun(
          //language=java
          java(
            """
              import java.io.StringWriter;

              import org.codehaus.jackson.JsonGenerator;
              import org.codehaus.jackson.JsonNode;
              import org.codehaus.jackson.map.ObjectMapper;
              import org.codehaus.jackson.node.ObjectNode;

              class Test {
                  String write(String json) throws Exception {
                      ObjectMapper mapper = new ObjectMapper();
                      JsonNode node = mapper.readTree(json);
                      ObjectNode object = mapper.createObjectNode();
                      object.put("name", node.get("name").asText());
                      StringWriter writer = new StringWriter();
                      JsonGenerator generator = mapper.getJsonFactory().createJsonGenerator(writer);
                      mapper.writeTree(generator, object);
                      return writer.toString() + node.toString() + node.size();
                  }
              }
              """,
            """
              import java.io.StringWriter;

              import com.fasterxml.jackson.core.JsonGenerator;
              import com.fasterxml.jackson.databind.JsonNode;
              import com.fasterxml.jackson.databind.ObjectMapper;
              import com.fasterxml.jackson.databind.node.ObjectNode;

              class Test {
                  String write(String json) throws Exception {
                      ObjectMapper mapper = new ObjectMapper();
                      JsonNode node = mapper.readTree(json);
                      ObjectNode object = mapper.createObjectNode();
                      object.put("name", node.get("name").asText());
                      StringWriter writer = new StringWriter();
                      JsonGenerator generator = mapper.getFactory().createGenerator(writer);
                      mapper.writeTree(generator, object);
                      return writer.toString() + node.toString() + node.size();
                  }
              }
              """
          )
        );
    }
}
