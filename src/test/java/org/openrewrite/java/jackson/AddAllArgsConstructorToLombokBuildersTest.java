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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class AddAllArgsConstructorToLombokBuildersTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new AddAllArgsConstructorToLombokBuilders())
                .parser(JavaParser.fromJavaVersion().classpath("lombok", "jackson-annotations"));
    }

    @DocumentExample
    @Test
    void builderWithoutConstructor() {
        rewriteRun(
                //language=java
                java(
                        """
                                import lombok.Builder;
                                import lombok.Getter;
                                import lombok.Setter;

                                @Getter
                                @Setter
                                @Builder
                                public class LoginRequest {
                                    private String email;
                                    private String password;
                                }
                                """,
                        """
                                import lombok.AllArgsConstructor;
                                import lombok.Builder;
                                import lombok.Getter;
                                import lombok.Setter;

                                @AllArgsConstructor
                                @Getter
                                @Setter
                                @Builder
                                public class LoginRequest {
                                    private String email;
                                    private String password;
                                }
                                """
                )
        );
    }

    @Test
    void valueBuilder() {
        rewriteRun(
                //language=java
                java(
                        """
                                import lombok.Builder;
                                import lombok.Value;

                                @Value
                                @Builder
                                public class Address {
                                    String street;
                                    String city;
                                }
                                """,
                        """
                                import lombok.AllArgsConstructor;
                                import lombok.Builder;
                                import lombok.Value;

                                @AllArgsConstructor
                                @Value
                                @Builder
                                public class Address {
                                    String street;
                                    String city;
                                }
                                """
                )
        );
    }

    @Test
    void nonPublicAllArgsConstructor() {
        rewriteRun(
                //language=java
                java(
                        """
                                import lombok.AccessLevel;
                                import lombok.AllArgsConstructor;
                                import lombok.Builder;

                                @AllArgsConstructor(access = AccessLevel.PACKAGE)
                                @Builder
                                public class LoginRequest {
                                    private String email;
                                }
                                """,
                        """
                                import com.fasterxml.jackson.annotation.JsonCreator;
                                import lombok.AccessLevel;
                                import lombok.AllArgsConstructor;
                                import lombok.Builder;

                                @AllArgsConstructor(access = AccessLevel.PACKAGE, onConstructor_ = @JsonCreator)
                                @Builder
                                public class LoginRequest {
                                    private String email;
                                }
                                """
                )
        );
    }

    @Nested
    class NoChange {

        @Test
        void lombokConstructorPresent() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.Builder;
                                    import lombok.RequiredArgsConstructor;

                                    @Builder
                                    @RequiredArgsConstructor
                                    public class LoginRequest {
                                        private final String email;
                                    }
                                    """
                    )
            );
        }

        @Test
        void lombokConstructorAfterModifier() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.AllArgsConstructor;
                                    import lombok.Builder;

                                    @Builder
                                    public @AllArgsConstructor class LoginRequest {
                                        private String email;
                                    }
                                    """
                    )
            );
        }

        @Test
        void onConstructorAlreadySet() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import com.fasterxml.jackson.annotation.JsonCreator;
                                    import lombok.AccessLevel;
                                    import lombok.AllArgsConstructor;
                                    import lombok.Builder;

                                    @AllArgsConstructor(access = AccessLevel.PACKAGE, onConstructor_ = @JsonCreator)
                                    @Builder
                                    public class LoginRequest {
                                        private String email;
                                    }
                                    """
                    )
            );
        }

        @Test
        void nonPublicAllArgsConstructorNextToNoArgsConstructor() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.AccessLevel;
                                    import lombok.AllArgsConstructor;
                                    import lombok.Builder;
                                    import lombok.NoArgsConstructor;

                                    @AllArgsConstructor(access = AccessLevel.PACKAGE)
                                    @Builder
                                    @NoArgsConstructor
                                    public class LoginRequest {
                                        private String email;
                                    }
                                    """
                    )
            );
        }

        @Test
        void jacksonized() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.Builder;
                                    import lombok.extern.jackson.Jacksonized;

                                    @Builder
                                    @Jacksonized
                                    public class LoginRequest {
                                        private String email;
                                    }
                                    """
                    )
            );
        }

        @Test
        void explicitConstructor() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.Builder;

                                    @Builder
                                    public class LoginRequest {
                                        private final String email;

                                        LoginRequest(String email) {
                                            this.email = email;
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void builderOnMethod() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.Builder;

                                    public class LoginRequest {
                                        private final String email;

                                        private LoginRequest(String email) {
                                            this.email = email;
                                        }

                                        @Builder
                                        static LoginRequest of(String email) {
                                            return new LoginRequest(email);
                                        }
                                    }
                                    """
                    )
            );
        }

        @Test
        void record() {
            rewriteRun(
                    //language=java
                    java(
                            """
                                    import lombok.Builder;

                                    @Builder
                                    public record LoginRequest(String email) {
                                    }
                                    """
                    )
            );
        }
    }
}
