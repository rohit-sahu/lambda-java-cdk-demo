package com.example.springapi;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class GreetingController {
    @GetMapping({"/spring/hello", "/spring-service/hello"})
    public Map<String, String> hello(@RequestParam(name = "name", required = false) String name) {
        if (name == null || name.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name must be a non-empty string");
        }
        return Map.of("message", "Hello, " + name.trim() + " from Spring Boot!");
    }
}
