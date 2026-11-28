package com.example.lambdademo;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import java.util.Map;

/** A typed, synchronous handler. */
public class GreetingHandler implements RequestHandler<Map<String, Object>, Map<String, String>> {
    @Override
    public Map<String, String> handleRequest(Map<String, Object> input, Context context) {
        Object value = input == null ? null : input.get("name");
        if (!(value instanceof String name) || name.isBlank()) {
            throw new IllegalArgumentException("name must be a non-empty string");
        }
        return Map.of("message", "Hello, " + name.trim() + "!");
    }
}
