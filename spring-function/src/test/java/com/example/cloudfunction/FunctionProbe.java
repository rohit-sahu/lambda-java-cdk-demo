package com.example.cloudfunction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.springframework.cloud.function.adapter.aws.FunctionInvoker;

public class FunctionProbe {
    public static void main(String[] args) throws Exception {
        FunctionInvoker handler = new FunctionInvoker();
        JsonNode success = invoke(handler, "{\"name\":\"Ada\"}");
        require(success.get("statusCode").asInt() == 200, success.toString());
        require("Hello, Ada from Spring Cloud Function!".equals(new ObjectMapper()
                .readTree(success.get("body").asText()).get("message").asText()), success.toString());
        JsonNode invalid = invoke(handler, "{}");
        require(invalid.get("statusCode").asInt() == 400, invalid.toString());
    }

    private static JsonNode invoke(FunctionInvoker handler, String params) throws Exception {
        String request = """
                {"version":"2.0","routeKey":"GET /cloud/hello","rawPath":"/cloud/hello",
                 "rawQueryString":"","headers":{"host":"example.execute-api.us-east-1.amazonaws.com"},
                 "queryStringParameters":%s,
                 "requestContext":{"http":{"method":"GET","path":"/cloud/hello"}},
                 "isBase64Encoded":false}
                """.formatted(params);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        handler.handleRequest(new ByteArrayInputStream(request.getBytes(StandardCharsets.UTF_8)), output, null);
        return new ObjectMapper().readTree(output.toByteArray());
    }

    private static void require(boolean condition, String detail) {
        if (!condition) {
            throw new AssertionError(detail);
        }
    }
}
