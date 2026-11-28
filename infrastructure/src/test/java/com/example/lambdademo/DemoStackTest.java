package com.example.lambdademo;

import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awscdk.App;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.assertions.Match;
import software.amazon.awscdk.assertions.Template;

class DemoStackTest {
    @TempDir Path asset;
    private static final AuthConfig EXISTING = new AuthConfig("existing",
            "https://cognito-idp.us-east-1.amazonaws.com/us-east-1_example", "client123", "demo/invoke");

    @Test
    void createsExpectedIntegrationsAndFailureHandling() {
        App app = new App();
        DemoStack stack = new DemoStack(app, "TestStack", StackProps.builder().build(),
                asset.toString(), asset.toString(), asset.toString(), false, EXISTING);
        Template template = Template.fromStack(stack);
        template.hasResourceProperties("AWS::Lambda::Function", Map.of(
                "Handler", "com.example.lambdademo.S3Handler::handleRequest",
                "Runtime", "java21"));
        template.hasResourceProperties("AWS::Lambda::Function", Map.of(
                "Handler", "com.example.springapi.SpringLambdaHandler::handleRequest",
                "Runtime", "java21", "MemorySize", 1024));
        template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of(
                "RouteKey", "ANY /spring/{proxy+}", "Target", Map.of("Fn::Join", java.util.List.of(
                        "", java.util.List.of("integrations/", Map.of("Ref",
                                "HttpApiANYspringproxySpringIntegration7A0311DD"))))));
        template.hasResourceProperties("AWS::ApiGatewayV2::Integration", Map.of(
                "IntegrationType", "AWS_PROXY", "PayloadFormatVersion", "2.0",
                "IntegrationUri", Map.of("Fn::GetAtt", java.util.List.of("SpringFunction48C14078", "Arn"))));
        template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of("RouteKey", "ANY /spring-service/{proxy+}",
                "Target", Map.of("Fn::Join", java.util.List.of("", java.util.List.of("integrations/",
                        Map.of("Ref", "HttpApiANYspringserviceproxySpringServiceIntegration56BF8798"))))));
        template.hasResourceProperties("AWS::ApiGatewayV2::Integration", Map.of("PayloadFormatVersion", "2.0",
                "IntegrationUri", Map.of("Fn::GetAtt", java.util.List.of("SpringServiceFunction74FFCCB9", "Arn"))));
        template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of("RouteKey", "GET /cloud/hello",
                "Target", Map.of("Fn::Join", java.util.List.of("", java.util.List.of("integrations/",
                        Map.of("Ref", "HttpApiGETcloudhelloSpringCloudIntegration3EDB68DA"))))));
        template.hasResourceProperties("AWS::ApiGatewayV2::Integration", Map.of("PayloadFormatVersion", "2.0",
                "IntegrationUri", Map.of("Fn::GetAtt", java.util.List.of("SpringCloudFunctionE835FE4F", "Arn"))));
        template.hasResourceProperties("AWS::Lambda::Url", Map.of("AuthType", "NONE",
                "TargetFunctionArn", Map.of("Fn::GetAtt", java.util.List.of("SpringUrlFunction6BED1F5B", "Arn"))));
        template.hasResourceProperties("AWS::Lambda::Permission", Map.of(
                "Action", "lambda:InvokeFunction", "Principal", "*", "InvokedViaFunctionUrl", true,
                "FunctionName", Map.of("Fn::GetAtt", java.util.List.of("SpringUrlFunction6BED1F5B", "Arn"))));
        template.hasResourceProperties("AWS::Lambda::Permission", Map.of(
                "Action", "lambda:InvokeFunctionUrl", "Principal", "*", "FunctionUrlAuthType", "NONE",
                "FunctionName", Map.of("Fn::GetAtt", java.util.List.of("SpringUrlFunction6BED1F5B", "Arn"))));
        template.hasResourceProperties("AWS::Lambda::Function", Map.of(
                "Handler", "org.springframework.cloud.function.adapter.aws.FunctionInvoker::handleRequest",
                "Runtime", "java21"));
        template.resourceCountIs("AWS::S3::Bucket", 1);
        template.hasResource("AWS::S3::Bucket", Map.of(
                "DeletionPolicy", "Delete",
                "Properties", Match.objectLike(Map.of("PublicAccessBlockConfiguration", Map.of(
                        "BlockPublicAcls", true, "BlockPublicPolicy", true,
                        "IgnorePublicAcls", true, "RestrictPublicBuckets", true)))));
        template.resourceCountIs("Custom::S3AutoDeleteObjects", 1);
        template.hasResourceProperties("Custom::S3BucketNotifications", Map.of(
                "NotificationConfiguration", Match.objectLike(Map.of(
                        "LambdaFunctionConfigurations", Match.arrayWith(java.util.List.of(
                                Match.objectLike(Map.of(
                                        "Events", java.util.List.of("s3:ObjectCreated:*"),
                                        "LambdaFunctionArn", Map.of("Fn::GetAtt",
                                                java.util.List.of("S3FunctionE5E1F9BE", "Arn"))))))))));
        template.hasResourceProperties("AWS::Lambda::Permission", Map.of(
                "Principal", "s3.amazonaws.com", "Action", "lambda:InvokeFunction",
                "FunctionName", Map.of("Fn::GetAtt", java.util.List.of("S3FunctionE5E1F9BE", "Arn")),
                "SourceArn", Map.of("Fn::GetAtt", java.util.List.of("UploadsBucket5E5E9B64", "Arn")),
                "SourceAccount", Match.anyValue()));
        template.resourceCountIs("AWS::SQS::Queue", 2);
        template.resourceCountIs("AWS::ApiGatewayV2::Api", 1);
        template.resourceCountIs("AWS::ApiGatewayV2::Authorizer", 1);
        template.resourceCountIs("AWS::Cognito::UserPool", 0);
        template.hasResourceProperties("AWS::ApiGatewayV2::Authorizer", Map.of(
                "AuthorizerType", "JWT", "IdentitySource", java.util.List.of("$request.header.Authorization"),
                "JwtConfiguration", Map.of("Audience", java.util.List.of("client123"), "Issuer", EXISTING.issuer())));
        for (String route : java.util.List.of("GET /hello", "ANY /spring/{proxy+}",
                "ANY /spring-service/{proxy+}", "GET /cloud/hello")) {
            template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of(
                    "RouteKey", route, "AuthorizationType", "JWT",
                    "AuthorizationScopes", java.util.List.of("demo/invoke"), "AuthorizerId", Match.anyValue()));
        }
        template.resourceCountIs("AWS::Events::Rule", 1);
        template.hasResourceProperties("AWS::Events::Rule", Map.of(
                "ScheduleExpression", "rate(1 hour)", "State", "DISABLED"));
        template.resourceCountIs("AWS::StepFunctions::StateMachine", 1);
        template.hasResourceProperties("AWS::Lambda::EventSourceMapping", Map.of(
                "BatchSize", 10, "FunctionResponseTypes", Match.arrayWith(java.util.List.of("ReportBatchItemFailures"))));
        template.hasResourceProperties("AWS::SQS::Queue", Map.of("RedrivePolicy",
                Match.objectLike(Map.of("maxReceiveCount", 3))));
        template.hasResourceProperties("AWS::Lambda::Function", Map.of(
                "Runtime", "java21", "Architectures", java.util.List.of("arm64")));
    }

    @Test
    void scheduleCanBeEnabledExplicitly() {
        App app = new App();
        DemoStack stack = new DemoStack(app, "TestStack", StackProps.builder().build(),
                asset.toString(), asset.toString(), asset.toString(), true, EXISTING);
        Template.fromStack(stack).hasResourceProperties("AWS::Events::Rule", Map.of(
                "ScheduleExpression", "rate(1 hour)", "State", "ENABLED"));
    }

    @Test
    void createsScopedMachineToMachinePool() {
        App app = new App();
        DemoStack stack = new DemoStack(app, "TestStack", StackProps.builder().build(),
                asset.toString(), asset.toString(), asset.toString(), false,
                new AuthConfig("new", null, null, null));
        Template template = Template.fromStack(stack);
        template.resourceCountIs("AWS::Cognito::UserPool", 1);
        template.hasResourceProperties("AWS::Cognito::UserPoolClient", Map.of(
                "GenerateSecret", true, "AllowedOAuthFlows", java.util.List.of("client_credentials"),
                "AllowedOAuthScopes", Match.anyValue()));
        template.hasResourceProperties("AWS::Cognito::UserPoolResourceServer", Map.of(
                "Identifier", "demo-api"));
        for (String route : java.util.List.of("GET /hello", "ANY /spring/{proxy+}",
                "ANY /spring-service/{proxy+}", "GET /cloud/hello")) {
            template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of(
                    "RouteKey", route, "AuthorizationType", "JWT",
                    "AuthorizationScopes", java.util.List.of("demo-api/invoke")));
        }
    }

    @Test
    void explicitlyPublicModeCreatesNoAuthResources() {
        App app = new App();
        app.getNode().setContext("authMode", "none");
        AuthConfig config = AuthConfig.fromContext(app);
        assertTrue("none".equals(config.mode()));
        DemoStack stack = new DemoStack(app, "TestStack", StackProps.builder().build(),
                asset.toString(), asset.toString(), asset.toString(), false, config);
        Template template = Template.fromStack(stack);
        template.resourceCountIs("AWS::ApiGatewayV2::Route", 4);
        template.resourceCountIs("AWS::ApiGatewayV2::Authorizer", 0);
        template.resourceCountIs("AWS::Cognito::UserPool", 0);
        template.resourceCountIs("AWS::Cognito::UserPoolClient", 0);
        template.resourceCountIs("AWS::Cognito::UserPoolResourceServer", 0);
        template.resourceCountIs("AWS::Cognito::UserPoolDomain", 0);
        for (String route : java.util.List.of("GET /hello", "ANY /spring/{proxy+}",
                "ANY /spring-service/{proxy+}", "GET /cloud/hello")) {
            template.hasResourceProperties("AWS::ApiGatewayV2::Route", Map.of(
                    "RouteKey", route, "AuthorizationType", "NONE",
                    "AuthorizationScopes", Match.absent(), "AuthorizerId", Match.absent()));
        }
        template.hasOutput("AuthMode", Map.of("Value", "none"));
    }

    @Test
    void authConfigurationFailsClosed() {
        App app = new App();
        assertThrows(IllegalArgumentException.class, () -> AuthConfig.fromContext(app));
        app.getNode().setContext("authMode", "public");
        assertThrows(IllegalArgumentException.class, () -> AuthConfig.fromContext(app));
        app.getNode().setContext("authMode", "existing");
        assertThrows(IllegalArgumentException.class, () -> AuthConfig.fromContext(app));
        app.getNode().setContext("authIssuer", "https://example.com");
        app.getNode().setContext("authAudience", "client");
        app.getNode().setContext("authScope", "demo/invoke");
        assertTrue("existing".equals(AuthConfig.fromContext(app).mode()));
        app.getNode().setContext("authIssuer", "http://example.com");
        assertThrows(IllegalArgumentException.class, () -> AuthConfig.fromContext(app));
    }

    @Test
    void scheduleContextRequiresExplicitBoolean() {
        assertFalse(DemoApp.scheduleEnabled(null));
        assertFalse(DemoApp.scheduleEnabled("false"));
        assertTrue(DemoApp.scheduleEnabled("true"));
        assertTrue(DemoApp.scheduleEnabled(true));
        assertThrows(IllegalArgumentException.class, () -> DemoApp.scheduleEnabled("yes"));
    }

    @Test
    void stackNameIsValidated() {
        assertEquals("JavaLambdaDemo", DemoApp.stackName(null));
        assertEquals("Demo-dev", DemoApp.stackName("Demo-dev"));
        for (Object invalid : java.util.List.of("", "1stack", "has_space", "CDKToolkit", 42)) {
            assertThrows(IllegalArgumentException.class, () -> DemoApp.stackName(invalid));
        }
    }
}
