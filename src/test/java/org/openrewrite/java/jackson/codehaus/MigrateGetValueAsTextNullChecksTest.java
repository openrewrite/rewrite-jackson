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

class MigrateGetValueAsTextNullChecksTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateGetValueAsTextNullChecks())
                .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "jackson-core-asl"));
    }

    @DocumentExample
    @Test
    void nullCheckBecomesContainerCheck() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    boolean hasNoText(JsonNode node) {
                                        return node.get("id").getValueAsText() == null;
                                    }
                                    boolean hasText(JsonNode node) {
                                        return null != node.get("id").getValueAsText();
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    boolean hasNoText(JsonNode node) {
                                        return node.get("id").isContainerNode();
                                    }
                                    boolean hasText(JsonNode node) {
                                        return !node.get("id").isContainerNode();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void nullCheckedLocalKeepsTheNull() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String text(JsonNode node) {
                                        String text = node.getValueAsText();
                                        return text == null ? "none" : text;
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String text(JsonNode node) {
                                        String text = node.isContainerNode() ? null : node.asText();
                                        return text == null ? "none" : text;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void nullCheckedLocalOfACallIsMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String text(JsonNode node) {
                                        String text = node.get("id").getValueAsText();
                                        return text == null ? "none" : text;
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String text(JsonNode node) {
                                        String text = /*~~(Jackson 2's `asText()` returns "" where `getValueAsText()` returned null for an object or array node, which the null check of this variable relies on)~~>*/node.get("id").getValueAsText();
                                        return text == null ? "none" : text;
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void textNotCheckedForNullIsLeftToTheRename() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String text(JsonNode node) {
                                        String text = node.getValueAsText();
                                        return text.trim();
                                    }
                                }
                                """
                )
        );
    }

    @Test
    void textReturnedOrKeptInAFieldIsMarked() {
        rewriteRun(
                //language=java
                java(
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String name;
                                    String id = null;

                                    String text(JsonNode node) {
                                        return node.get("id").getValueAsText();
                                    }
                                    void keep(JsonNode node) {
                                        name = node.get("name").getValueAsText();
                                        this.id = node.get("id").getValueAsText();
                                    }
                                }
                                """,
                        """
                                import org.codehaus.jackson.JsonNode;

                                class Test {
                                    String name;
                                    String id = null;

                                    String text(JsonNode node) {
                                        return /*~~(Jackson 2's `asText()` returns "" where `getValueAsText()` returned null for an object or array node, and this value is returned or kept in a field, where other code may check it for null)~~>*/node.get("id").getValueAsText();
                                    }
                                    void keep(JsonNode node) {
                                        name = /*~~(Jackson 2's `asText()` returns "" where `getValueAsText()` returned null for an object or array node, and this value is returned or kept in a field, where other code may check it for null)~~>*/node.get("name").getValueAsText();
                                        this.id = /*~~(Jackson 2's `asText()` returns "" where `getValueAsText()` returned null for an object or array node, and this value is returned or kept in a field, where other code may check it for null)~~>*/node.get("id").getValueAsText();
                                    }
                                }
                                """
                )
        );
    }
}
