package com.systemdesign.ratelimiter.controller;

import com.systemdesign.ratelimiter.dto.AuthLoginRequest;
import com.systemdesign.ratelimiter.dto.AuthResponse;
import com.systemdesign.ratelimiter.dto.AuthenticatedUser;
import com.systemdesign.ratelimiter.dto.MessageResponse;
import com.systemdesign.ratelimiter.dto.OrderResponse;
import com.systemdesign.ratelimiter.dto.ProductResponse;
import com.systemdesign.ratelimiter.dto.SearchResponse;
import com.systemdesign.ratelimiter.dto.SendOtpRequest;
import com.systemdesign.ratelimiter.security.JwtTokenService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final JwtTokenService jwtTokenService;

    public ApiController(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @GetMapping("/products")
    public List<ProductResponse> listProducts() {
        return List.of(
                new ProductResponse(1L, "Mechanical Keyboard", "Electronics", new BigDecimal("129.99")),
                new ProductResponse(2L, "Noise Cancelling Headphones", "Electronics", new BigDecimal("219.00")),
                new ProductResponse(3L, "Standing Desk", "Furniture", new BigDecimal("499.00"))
        );
    }

    @GetMapping("/orders")
    public List<OrderResponse> listOrders() {
        return List.of(
                new OrderResponse("ORD-1001", "PROCESSING", new BigDecimal("249.99")),
                new OrderResponse("ORD-1002", "DELIVERED", new BigDecimal("89.50"))
        );
    }

    @GetMapping("/search")
    public SearchResponse search(@RequestParam(defaultValue = "all") String q) {
        return new SearchResponse(q, List.of(
                "Result for " + q + " #1",
                "Result for " + q + " #2",
                "Result for " + q + " #3"
        ));
    }

    @PostMapping("/auth/login")
    public AuthResponse login(@Valid @RequestBody AuthLoginRequest request) {
        List<String> roles = request.username().toLowerCase().startsWith("admin")
                ? List.of("ADMIN", "USER")
                : List.of("USER");
        AuthenticatedUser authenticatedUser = jwtTokenService.issueToken(request.username(), roles);
        return new AuthResponse(
                true,
                "Login request accepted",
                jwtTokenService.serialize(authenticatedUser),
                roles,
                authenticatedUser.expiresAtEpochSeconds()
        );
    }

    @PostMapping("/auth/send-otp")
    public MessageResponse sendOtp(@Valid @RequestBody SendOtpRequest request) {
        return new MessageResponse(
                true,
                "OTP sent to " + request.destination()
        );
    }
}
