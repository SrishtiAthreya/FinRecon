package com.finrecon.web;

import com.finrecon.security.CurrentUser;
import com.finrecon.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
public class AuthController {

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/auth/register")
    public Dtos.AuthResponse register(@Valid @RequestBody Dtos.RegisterRequest req) {
        return auth.register(req);
    }

    @PostMapping("/auth/login")
    public Dtos.AuthResponse login(@Valid @RequestBody Dtos.LoginRequest req) {
        return auth.login(req);
    }

    @GetMapping("/auth/me")
    public Dtos.UserView me() {
        return auth.me(CurrentUser.get());
    }

    @GetMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Dtos.UserView> users() {
        return auth.listUsers(CurrentUser.get());
    }

    @GetMapping("/users/assignable")
    public List<Dtos.UserView> assignable() {
        return auth.listUsers(CurrentUser.get()).stream().filter(Dtos.UserView::active).toList();
    }

    @PostMapping("/users")
    @PreAuthorize("hasRole('ADMIN')")
    public Dtos.UserView createUser(@Valid @RequestBody Dtos.CreateUserRequest req) {
        return auth.createUser(CurrentUser.get(), req);
    }

    @PatchMapping("/users/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Dtos.UserView updateUser(@PathVariable Long id, @RequestBody Dtos.UpdateUserRequest req) {
        return auth.updateUser(CurrentUser.get(), id, req);
    }
}
