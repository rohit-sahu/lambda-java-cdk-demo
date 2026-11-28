package com.example.lambdademo;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

/** HTTP API payload format 2.0; query string: ?name=Ada. */
public class ApiHandler implements RequestHandler<APIGatewayV2HTTPEvent, APIGatewayV2HTTPResponse> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public APIGatewayV2HTTPResponse handleRequest(APIGatewayV2HTTPEvent event, Context context) {
        Map<String, String> query = event.getQueryStringParameters();
        String name = query == null ? null : query.get("name");
        try {
            Map<String, String> body = new GreetingHandler().handleRequest(
                    name == null ? Map.of() : Map.of("name", name), context);
            return response(200, body);
        } catch (IllegalArgumentException ex) {
            return response(400, Map.of("error", ex.getMessage()));
        }
    }

    private APIGatewayV2HTTPResponse response(int status, Map<String, String> body) {
        try {
            return APIGatewayV2HTTPResponse.builder()
                    .withStatusCode(status)
                    .withHeaders(Map.of("content-type", "application/json"))
                    .withBody(MAPPER.writeValueAsString(body))
                    .build();
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Could not serialize HTTP response", ex);
        }
    }
}
