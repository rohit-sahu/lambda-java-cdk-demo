package com.example.springapi;

import com.amazonaws.services.lambda.runtime.ClientContext;
import com.amazonaws.services.lambda.runtime.CognitoIdentity;
import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public class LambdaProbe {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        SpringLambdaHandler handler = new SpringLambdaHandler();
        JsonNode success = invoke(handler, "/spring/hello", "name=Ada", "GET");
        require(success.get("statusCode").asInt() == 200, success.toString());
        require("Hello, Ada from Spring Boot!".equals(
                MAPPER.readTree(success.get("body").asText()).get("message").asText()), success.toString());
        JsonNode invalid = invoke(handler, "/spring/hello", "", "GET");
        require(invalid.get("statusCode").asInt() == 400, invalid.toString());
        JsonNode service = invoke(handler, "/spring-service/hello", "name=Ada", "GET");
        require(service.get("statusCode").asInt() == 200, service.toString());
        require("Hello, Ada from Spring Boot!".equals(
                MAPPER.readTree(service.get("body").asText()).get("message").asText()), service.toString());
        JsonNode functionUrl = invokeFunctionUrl(handler);
        require(functionUrl.get("statusCode").asInt() == 200, functionUrl.toString());
        require("Hello, Ada from Spring Boot!".equals(
                MAPPER.readTree(functionUrl.get("body").asText()).get("message").asText()), functionUrl.toString());
        JsonNode unknown = invoke(handler, "/spring/unknown", "", "GET");
        require(unknown.get("statusCode").asInt() == 404, unknown.toString());
        JsonNode wrongMethod = invoke(handler, "/spring/hello", "", "POST");
        require(wrongMethod.get("statusCode").asInt() == 405, wrongMethod.toString());
    }

    private static JsonNode invokeFunctionUrl(SpringLambdaHandler handler) throws Exception {
        String request = """
                {"version":"2.0","routeKey":"$default","rawPath":"/spring/hello",
                 "rawQueryString":"name=Ada","headers":{"host":"example.lambda-url.us-east-1.on.aws"},
                 "queryStringParameters":{"name":"Ada"},
                 "requestContext":{"accountId":"123456789012","domainName":"example.lambda-url.us-east-1.on.aws",
                   "domainPrefix":"example","requestId":"request","routeKey":"$default",
                   "stage":"$default","time":"01/Jan/2024:00:00:00 +0000","timeEpoch":1704067200000,
                   "http":{"method":"GET","path":"/spring/hello","protocol":"HTTP/1.1","sourceIp":"127.0.0.1","userAgent":"test"}},
                 "isBase64Encoded":false}
                """;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        handler.handleRequest(new ByteArrayInputStream(request.getBytes(StandardCharsets.UTF_8)), output,
                new TestContext());
        return MAPPER.readTree(output.toByteArray());
    }

    private static JsonNode invoke(SpringLambdaHandler handler, String path, String query, String method)
            throws Exception {
        String request = """
                {"version":"2.0","routeKey":"ANY /spring/{proxy+}","rawPath":"%s",
                 "rawQueryString":"%s","headers":{"host":"example.execute-api.us-east-1.amazonaws.com"},
                 "requestContext":{"accountId":"123456789012","apiId":"example","domainName":"example.execute-api.us-east-1.amazonaws.com",
                   "domainPrefix":"example","requestId":"request","routeKey":"ANY /spring/{proxy+}",
                   "stage":"$default","time":"01/Jan/2024:00:00:00 +0000","timeEpoch":1704067200000,
                   "http":{"method":"%s","path":"%s","protocol":"HTTP/1.1","sourceIp":"127.0.0.1","userAgent":"test"}},
                 "isBase64Encoded":false}
                """.formatted(path, query, method, path);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        handler.handleRequest(new ByteArrayInputStream(request.getBytes(StandardCharsets.UTF_8)), output,
                new TestContext());
        return MAPPER.readTree(output.toByteArray());
    }

    private static void require(boolean condition, String detail) {
        if (!condition) {
            throw new AssertionError(detail);
        }
    }

    private static class TestContext implements Context {
        public String getAwsRequestId() { return "test"; }
        public String getLogGroupName() { return "test"; }
        public String getLogStreamName() { return "test"; }
        public String getFunctionName() { return "test"; }
        public String getFunctionVersion() { return "test"; }
        public String getInvokedFunctionArn() { return "arn:aws:lambda:us-east-1:123456789012:function:test"; }
        public CognitoIdentity getIdentity() { return null; }
        public ClientContext getClientContext() { return null; }
        public int getRemainingTimeInMillis() { return 30000; }
        public int getMemoryLimitInMB() { return 1024; }
        public LambdaLogger getLogger() {
            return new LambdaLogger() {
                public void log(String message) { System.out.print(message); }
                public void log(byte[] message) { System.out.print(new String(message, StandardCharsets.UTF_8)); }
            };
        }
    }
}
