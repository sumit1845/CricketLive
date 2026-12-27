package com.cricketlive.service;

import com.cricketlive.dto.AuthDtos.*;
import com.cricketlive.exception.ApiException;
import com.cricketlive.model.User;
import com.cricketlive.repository.UserRepository;
import com.cricketlive.security.AuthPrincipal;
import com.cricketlive.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse signup(SignupRequest req) {
        String email = req.email().trim().toLowerCase();
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "Conflict", "An account with this email already exists");
        }
        // Server always enforces FAN role on public signup; role escalation is impossible.
        User user = new User(
            email,
            passwordEncoder.encode(req.password()),
            req.name().trim(),
            User.Role.FAN
        );
        user = userRepository.save(user);
        String token = jwtService.generateToken(user);
        return new AuthResponse(token, UserView.from(user));
    }

    public AuthResponse login(LoginRequest req) {
        String email = req.email().trim().toLowerCase();
        User user = userRepository.findByEmailIgnoreCase(email)
            .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized", "Invalid email or password"));
        if (!passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized", "Invalid email or password");
        }
        String token = jwtService.generateToken(user);
        return new AuthResponse(token, UserView.from(user));
    }

    public UserView getCurrentUser(AuthPrincipal principal) {
        User user = userRepository.findById(principal.userId())
            .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Not Found", "User not found"));
        return UserView.from(user);
    }
}
