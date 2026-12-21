package com.tomato.live.auth;

import com.tomato.live.auth.dto.LoginRequest;
import com.tomato.live.auth.dto.RegisterRequest;
import com.tomato.live.auth.security.JwtService;
import com.tomato.live.auth.service.AuthService;
import com.tomato.live.common.enums.Role;
import com.tomato.live.common.exception.BusinessException;
import com.tomato.live.user.entity.User;
import com.tomato.live.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthServiceTest {

    @Test
    void rejectsAdminRegistration() {
        UserRepository repository = mock(UserRepository.class);
        JwtService jwtService = mock(JwtService.class);
        AuthService service = new AuthService(
                repository, new BCryptPasswordEncoder(), jwtService);

        assertThrows(BusinessException.class, () ->
                service.register(new RegisterRequest(
                        "Admin", "admin@example.com", "password123", Role.ADMIN)));
    }

    @Test
    void rejectsDuplicateEmail() {
        UserRepository repository = mock(UserRepository.class);
        when(repository.existsByEmailIgnoreCase("test@example.com")).thenReturn(true);
        JwtService jwtService = mock(JwtService.class);
        AuthService service = new AuthService(
                repository, new BCryptPasswordEncoder(), jwtService);

        assertThrows(BusinessException.class, () ->
                service.register(new RegisterRequest(
                        "Test", "test@example.com", "password123", Role.CUSTOMER)));
    }

    @Test
    void successfulLoginValidatesPassword() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        User user = new User(
                "Test",
                "test@example.com",
                encoder.encode("password123"),
                Role.CUSTOMER);

        UserRepository repository = mock(UserRepository.class);
        when(repository.findByEmailIgnoreCase("test@example.com"))
                .thenReturn(Optional.of(user));

        JwtService jwtService = mock(JwtService.class);
        when(jwtService.generateToken(any(User.class))).thenReturn("signed-token");
        AuthService service = new AuthService(repository, encoder, jwtService);

        var response = service.login(new LoginRequest(
                "test@example.com", "password123"));

        assertEquals("signed-token", response.accessToken());
    }

    @Test
    void rejectsIncorrectPassword() {
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
        User user = new User(
                "Test",
                "test@example.com",
                encoder.encode("password123"),
                Role.CUSTOMER);

        UserRepository repository = mock(UserRepository.class);
        when(repository.findByEmailIgnoreCase("test@example.com"))
                .thenReturn(Optional.of(user));
        AuthService service = new AuthService(
                repository, encoder, mock(JwtService.class));

        assertThrows(BusinessException.class, () ->
                service.login(new LoginRequest(
                        "test@example.com", "wrong-password")));
    }
}
