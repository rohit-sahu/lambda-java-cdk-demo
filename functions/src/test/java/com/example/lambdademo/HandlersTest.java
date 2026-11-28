package com.example.lambdademo;

import static org.junit.jupiter.api.Assertions.*;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.APIGatewayV2HTTPEvent;
import com.amazonaws.services.lambda.runtime.events.S3Event;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3BucketEntity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3Entity;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3EventNotificationRecord;
import com.amazonaws.services.lambda.runtime.events.models.s3.S3EventNotification.S3ObjectEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class HandlersTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void greetingValidatesAndTrimsName() {
        GreetingHandler handler = new GreetingHandler();
        assertEquals(Map.of("message", "Hello, Ada!"), handler.handleRequest(Map.of("name", " Ada "), null));
        assertThrows(IllegalArgumentException.class, () -> handler.handleRequest(Map.of("name", " "), null));
        assertThrows(IllegalArgumentException.class, () -> handler.handleRequest(Map.of("name", 42), null));
        assertThrows(IllegalArgumentException.class, () -> handler.handleRequest(null, null));
    }

    @Test
    void streamReadsAndWritesJson() throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new StreamHandler().handleRequest(new ByteArrayInputStream("{\"name\":\"Ada\"}".getBytes(StandardCharsets.UTF_8)), output, null);
        assertEquals("Hello, Ada!", MAPPER.readTree(output.toByteArray()).get("message").asText());
    }

    @Test
    void apiReturnsJsonAndClientErrors() throws Exception {
        ApiHandler handler = new ApiHandler();
        APIGatewayV2HTTPEvent event = new APIGatewayV2HTTPEvent();
        event.setQueryStringParameters(Map.of("name", "Ada"));
        var success = handler.handleRequest(event, null);
        assertEquals(200, success.getStatusCode());
        assertEquals("Hello, Ada!", MAPPER.readTree(success.getBody()).get("message").asText());
        event.setQueryStringParameters(null);
        var error = handler.handleRequest(event, null);
        assertEquals(400, error.getStatusCode());
        assertEquals("name must be a non-empty string", MAPPER.readTree(error.getBody()).get("error").asText());
    }

    @Test
    void queueReportsOnlyFailedRecords() {
        SQSEvent.SQSMessage ok = new SQSEvent.SQSMessage();
        ok.setMessageId("ok-id");
        ok.setBody("hello");
        SQSEvent.SQSMessage fail = new SQSEvent.SQSMessage();
        fail.setMessageId("fail-id");
        fail.setBody("fail");
        SQSEvent event = new SQSEvent();
        event.setRecords(List.of(ok, fail));
        Context context = new TestContext();
        var response = new QueueHandler().handleRequest(event, context);
        assertEquals(1, response.getBatchItemFailures().size());
        assertEquals("fail-id", response.getBatchItemFailures().get(0).getItemIdentifier());
    }

    @Test
    void s3LogsAllRecordsWithEncodedKeys() {
        S3BucketEntity bucket = new S3BucketEntity("uploads", null, "arn:aws:s3:::uploads");
        S3EventNotificationRecord first = s3Record(bucket, "folder%2Fhello+world.txt");
        S3EventNotificationRecord second = s3Record(bucket, "second.txt");
        S3Event event = new S3Event(List.of(first, second));
        StringBuilder logs = new StringBuilder();
        Context context = new TestContext() {
            @Override
            public LambdaLogger getLogger() {
                return new LambdaLogger() {
                    public void log(String message) { logs.append(message).append('\n'); }
                    public void log(byte[] message) { logs.append(new String(message, StandardCharsets.UTF_8)); }
                };
            }
        };
        assertNull(new S3Handler().handleRequest(event, context));
        assertEquals("Object created: bucket=uploads, encoded key=folder%2Fhello+world.txt\n"
                + "Object created: bucket=uploads, encoded key=second.txt\n", logs.toString());
    }

    private S3EventNotificationRecord s3Record(S3BucketEntity bucket, String key) {
        S3ObjectEntity object = new S3ObjectEntity(key, 1L, null, null);
        S3Entity s3 = new S3Entity("config", bucket, object, "1.0");
        return new S3EventNotificationRecord("us-east-1", "ObjectCreated:Put", "aws:s3",
                "2024-01-01T00:00:00Z", "2.1", null, null, s3, null);
    }

    private static class TestContext implements Context {
        public String getAwsRequestId() { return "test"; }
        public String getLogGroupName() { return "test"; }
        public String getLogStreamName() { return "test"; }
        public String getFunctionName() { return "test"; }
        public String getFunctionVersion() { return "test"; }
        public String getInvokedFunctionArn() { return "test"; }
        public com.amazonaws.services.lambda.runtime.CognitoIdentity getIdentity() { return null; }
        public com.amazonaws.services.lambda.runtime.ClientContext getClientContext() { return null; }
        public int getRemainingTimeInMillis() { return 1000; }
        public int getMemoryLimitInMB() { return 512; }
        public LambdaLogger getLogger() {
            return new LambdaLogger() {
                public void log(String message) {}
                public void log(byte[] message) {}
            };
        }
    }
}
