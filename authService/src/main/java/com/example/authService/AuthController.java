package com.example.authService;

import jakarta.persistence.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "users")
class User {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;
    @Column(unique = true)
    public String username;
    public String password;
}

interface UserRepository extends JpaRepository<User, Long> {
    User findByUsername(String username);
}

@RestController
@RequestMapping("/auth")
public class AuthController {
    private final UserRepository userRepo;
    private final StringRedisTemplate redis;

    public AuthController(UserRepository userRepo, StringRedisTemplate redis) {
        this.userRepo = userRepo;
        this.redis = redis;
    }

    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody User user) {
        if (userRepo.findByUsername(user.username) != null) {
            return ResponseEntity.badRequest().body("User already exists");
        }
        return ResponseEntity.ok(userRepo.save(user));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody User req) {
        User user = userRepo.findByUsername(req.username);
        if (user == null || !user.password.equals(req.password)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("Invalid credentials");
        }
        String token = UUID.randomUUID().toString();
        redis.opsForValue().set("token:" + token, user.username, Duration.ofHours(1));
        return ResponseEntity.ok(Map.of("token", token));
    }

    @GetMapping("/validate")
    public ResponseEntity<?> validate(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String token = authHeader.substring(7);
        String username = redis.opsForValue().get("token:" + token);
        if (username == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(Map.of("user", username));
    }
}