package com.example.cloudfunction;

import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.function.Function;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class CloudFunctionApplication {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Bean
    public Function<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> greet() {
        return event -> {
            Map<String, String> params = event.getQueryStringParameters();
            String name = params == null ? null : params.get("name");
            if (name == null || name.isBlank()) {
                return response(400, Map.of("error", "name must be a non-empty string"));
            }
            return response(200, Map.of("message", "Hello, " + name.trim() + " from Spring Cloud Function!"));
        };
    }

    private static APIGatewayV2HTTPResponse response(int status, Map<String, String> body) {
        try {
            return APIGatewayV2HTTPResponse.builder().withStatusCode(status)
                    .withHeaders(Map.of("content-type", "application/json"))
                    .withBody(MAPPER.writeValueAsString(body)).build();
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize response", e);
        }
    }
}
