package com.tomato.live.auth;

import com.tomato.live.auth.security.JwtService;
import com.tomato.live.common.enums.Role;
import com.tomato.live.user.entity.User;
import io.jsonwebtoken.JwtException;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtServiceTest {

    @Test
    void generatesAndReadsJwt() {
        JwtService service = new JwtService(
                "tomato-live-test-secret-that-is-at-least-32-bytes",
                3600000);
        User user = mock(User.class);
        when(user.getId()).thenReturn(UUID.fromString(
                "11111111-1111-1111-1111-111111111111"));
        when(user.getEmail()).thenReturn("test@example.com");
        when(user.getRole()).thenReturn(Role.CUSTOMER);

        String token = service.generateToken(user);

        assertEquals(Role.CUSTOMER,
                service.authenticatedUser(token).getRole());
    }

    @Test
    void rejectsInvalidJwt() {
        JwtService service = new JwtService(
                "tomato-live-test-secret-that-is-at-least-32-bytes",
                3600000);

        assertThrows(JwtException.class,
                () -> service.parseClaims("not-a-jwt"));
    }
}
