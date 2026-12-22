package com.calling.agent_server.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

class PasswordConfigTest {

    @Test
    void shouldHashAndVerifyPassword() {

        try (var context =
                     new AnnotationConfigApplicationContext(
                             PasswordConfig.class
                     )) {

            PasswordEncoder encoder =
                    context.getBean(PasswordEncoder.class);

            String password = "ExamplePassword123";

            String hash1 = encoder.encode(password);
            String hash2 = encoder.encode(password);

            assertNotEquals(password, hash1);

            assertNotEquals(hash1, hash2);

            assertTrue(encoder.matches(password, hash1));

            assertFalse(encoder.matches("WrongPassword", hash1));
        }
    }
}