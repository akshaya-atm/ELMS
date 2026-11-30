package com.akshaya.elmsbackend.auth;

import com.akshaya.elmsbackend.auth.entity.RefreshToken;
import com.akshaya.elmsbackend.common.exception.AppException;
import com.akshaya.elmsbackend.employee.entity.Employee;
import com.akshaya.elmsbackend.employee.entity.EmployeeCredential;
import com.akshaya.elmsbackend.employee.repository.EmployeeCredentialRepository;
import com.akshaya.elmsbackend.employee.repository.EmployeeRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InactiveEmployeeAuthenticationTest {

    @Test
    void inactiveEmployeeCannotLogIn() {
        EmployeeRepository employees = mock(EmployeeRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        Employee employee = employee(false);
        when(employees.findByEmployeeId("EMP004")).thenReturn(Optional.of(employee));

        CustomUserDetailsService service = new CustomUserDetailsService(employees, credentials);

        assertThrows(UsernameNotFoundException.class,
                () -> service.loadUserByUsername("EMP004"));
        verifyNoInteractions(credentials);
    }

    @Test
    void activeEmployeeCanStillLoadCredentials() {
        EmployeeRepository employees = mock(EmployeeRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        Employee employee = employee(true);
        EmployeeCredential credential = new EmployeeCredential();
        credential.setPasswordHash("hash");
        credential.setEnabled(true);
        when(employees.findByEmployeeId("EMP004")).thenReturn(Optional.of(employee));
        when(credentials.findById(4L)).thenReturn(Optional.of(credential));

        CustomUserDetailsService service = new CustomUserDetailsService(employees, credentials);

        assertEquals("EMP004", service.loadUserByUsername("EMP004").getUsername());
    }

    @Test
    void inactiveEmployeeCannotRefreshAccessToken() {
        RefreshTokenService tokenService = mock(RefreshTokenService.class);
        RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        JwtService jwtService = mock(JwtService.class);
        when(tokenService.hashRefreshToken("raw-token")).thenReturn("hash");
        RefreshToken token = new RefreshToken(
                employee(false), "hash", Instant.now(), Instant.now().plusSeconds(3600));
        when(tokens.findForRotation("hash")).thenReturn(Optional.of(token));
        AuthController controller = new AuthController(null, jwtService, tokenService, null, credentials, tokens);

        AppException exception = assertThrows(AppException.class,
                () -> controller.refreshAccessToken("raw-token"));

        assertEquals(AuthErrorCode.TOKEN_INVALID, exception.getErrorCode());
        assertNotNull(token.getRevokedAt());
        verifyNoInteractions(credentials);
        verifyNoInteractions(jwtService);
    }

    @Test
    void disabledCredentialsCannotRefreshAccessToken() {
        RefreshTokenService tokenService = mock(RefreshTokenService.class);
        RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        JwtService jwtService = mock(JwtService.class);
        when(tokenService.hashRefreshToken("raw-token")).thenReturn("hash");
        RefreshToken token = new RefreshToken(
                employee(true), "hash", Instant.now(), Instant.now().plusSeconds(3600));
        when(tokens.findForRotation("hash")).thenReturn(Optional.of(token));
        EmployeeCredential credential = new EmployeeCredential();
        credential.setEnabled(false);
        when(credentials.findById(4L)).thenReturn(Optional.of(credential));
        AuthController controller = new AuthController(null, jwtService, tokenService, null, credentials, tokens);

        AppException exception = assertThrows(AppException.class,
                () -> controller.refreshAccessToken("raw-token"));

        assertEquals(AuthErrorCode.TOKEN_INVALID, exception.getErrorCode());
        assertNotNull(token.getRevokedAt());
        verify(tokens).save(token);
        verifyNoInteractions(jwtService);
    }

    @Test
    void refreshRotatesTokenAndRejectsReplay() {
        RefreshTokenService tokenService = mock(RefreshTokenService.class);
        RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        JwtService jwtService = mock(JwtService.class);
        when(tokenService.hashRefreshToken("raw-token")).thenReturn("hash");
        when(tokenService.generateRefreshToken()).thenReturn("new-raw-token");
        when(tokenService.hashRefreshToken("new-raw-token")).thenReturn("new-hash");
        RefreshToken oldToken = new RefreshToken(
                employee(true), "hash", Instant.now(), Instant.now().plusSeconds(3600));
        when(tokens.findForRotation("hash")).thenReturn(Optional.of(oldToken));
        EmployeeCredential credential = new EmployeeCredential();
        credential.setEnabled(true);
        when(credentials.findById(4L)).thenReturn(Optional.of(credential));
        AtomicReference<RefreshToken> replacementToken = new AtomicReference<>();
        when(tokens.saveAndFlush(any(RefreshToken.class))).thenAnswer(invocation -> {
            RefreshToken replacement = invocation.getArgument(0);
            ReflectionTestUtils.setField(replacement, "id", 23L);
            replacementToken.set(replacement);
            return replacement;
        });
        when(tokens.findReplacementForReplay(23L)).thenAnswer(invocation ->
                Optional.of(replacementToken.get()));
        when(jwtService.generateAccessToken("EMP004")).thenReturn("access-token");
        AuthController controller = new AuthController(null, jwtService, tokenService, null, credentials, tokens);

        var response = controller.refreshAccessToken("raw-token");
        LoginResponse body = (LoginResponse) response.getBody();

        assertEquals("access-token", body.accessToken());
        assertTrue(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE)
                .contains("refresh_token=new-raw-token"));
        assertNotNull(oldToken.getRevokedAt());
        assertEquals(23L, oldToken.getReplacedByTokenId());
        assertEquals(oldToken.getExpiresAt(), replacementToken.get().getExpiresAt());
        verify(tokens).save(oldToken);
        AppException replay = assertThrows(AppException.class,
                () -> controller.refreshAccessToken("raw-token"));
        assertEquals(AuthErrorCode.TOKEN_EXPIRED, replay.getErrorCode());
        assertNotNull(replacementToken.get().getRevokedAt());
        verify(tokens).save(replacementToken.get());
    }

    @Test
    void replayOfOlderTokenRevokesLatestReplacement() {
        RefreshTokenService tokenService = mock(RefreshTokenService.class);
        RefreshTokenRepository tokens = mock(RefreshTokenRepository.class);
        EmployeeCredentialRepository credentials = mock(EmployeeCredentialRepository.class);
        JwtService jwtService = mock(JwtService.class);
        when(tokenService.hashRefreshToken("old-raw-token")).thenReturn("old-hash");
        Instant now = Instant.now();
        Employee employee = employee(true);
        RefreshToken first = new RefreshToken(employee, "old-hash", now.minusSeconds(120), now.plusSeconds(3600));
        first.revoke(now.minusSeconds(90));
        first.setReplacedByTokenId(2L);
        RefreshToken second = new RefreshToken(employee, "second-hash", now.minusSeconds(90), now.plusSeconds(3600));
        second.revoke(now.minusSeconds(60));
        second.setReplacedByTokenId(3L);
        RefreshToken latest = new RefreshToken(employee, "latest-hash", now.minusSeconds(60), now.plusSeconds(3600));
        when(tokens.findForRotation("old-hash")).thenReturn(Optional.of(first));
        when(tokens.findReplacementForReplay(2L)).thenReturn(Optional.of(second));
        when(tokens.findReplacementForReplay(3L)).thenReturn(Optional.of(latest));
        AuthController controller = new AuthController(null, jwtService, tokenService, null, credentials, tokens);

        assertThrows(AppException.class, () -> controller.refreshAccessToken("old-raw-token"));

        assertNotNull(latest.getRevokedAt());
        verify(tokens).save(latest);
        verifyNoInteractions(jwtService);
    }

    private static Employee employee(boolean active) {
        Employee employee = new Employee();
        employee.setId(4L);
        employee.setEmployeeId("EMP004");
        employee.setActive(active);
        return employee;
    }
}
