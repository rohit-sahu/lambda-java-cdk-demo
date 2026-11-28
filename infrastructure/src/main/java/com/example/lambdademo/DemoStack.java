package com.example.lambdademo;

import java.util.List;
import software.amazon.awscdk.CfnOutput;
import software.amazon.awscdk.Duration;
import software.amazon.awscdk.RemovalPolicy;
import software.amazon.awscdk.Stack;
import software.amazon.awscdk.StackProps;
import software.amazon.awscdk.aws_apigatewayv2_integrations.HttpLambdaIntegration;
import software.amazon.awscdk.aws_apigatewayv2_authorizers.HttpJwtAuthorizer;
import software.amazon.awscdk.services.apigatewayv2.AddRoutesOptions;
import software.amazon.awscdk.services.apigatewayv2.HttpApi;
import software.amazon.awscdk.services.apigatewayv2.HttpMethod;
import software.amazon.awscdk.services.cognito.CognitoDomainOptions;
import software.amazon.awscdk.services.cognito.OAuthFlows;
import software.amazon.awscdk.services.cognito.OAuthScope;
import software.amazon.awscdk.services.cognito.OAuthSettings;
import software.amazon.awscdk.services.cognito.ResourceServerScope;
import software.amazon.awscdk.services.cognito.UserPool;
import software.amazon.awscdk.services.cognito.UserPoolClient;
import software.amazon.awscdk.services.cognito.UserPoolDomain;
import software.amazon.awscdk.services.cognito.UserPoolResourceServer;
import software.amazon.awscdk.services.events.Rule;
import software.amazon.awscdk.services.events.Schedule;
import software.amazon.awscdk.services.events.targets.LambdaFunction;
import software.amazon.awscdk.services.lambda.Code;
import software.amazon.awscdk.services.lambda.CfnPermission;
import software.amazon.awscdk.services.lambda.Function;
import software.amazon.awscdk.services.lambda.FunctionUrlAuthType;
import software.amazon.awscdk.services.lambda.FunctionUrlOptions;
import software.amazon.awscdk.services.lambda.Runtime;
import software.amazon.awscdk.services.lambda.eventsources.SqsEventSource;
import software.amazon.awscdk.services.logs.LogGroup;
import software.amazon.awscdk.services.logs.RetentionDays;
import software.amazon.awscdk.services.s3.BlockPublicAccess;
import software.amazon.awscdk.services.s3.Bucket;
import software.amazon.awscdk.services.s3.EventType;
import software.amazon.awscdk.services.s3.notifications.LambdaDestination;
import software.amazon.awscdk.services.sqs.DeadLetterQueue;
import software.amazon.awscdk.services.sqs.Queue;
import software.amazon.awscdk.services.stepfunctions.StateMachine;
import software.amazon.awscdk.services.stepfunctions.TaskInput;
import software.amazon.awscdk.services.stepfunctions.tasks.LambdaInvoke;
import software.constructs.Construct;

public class DemoStack extends Stack {
    public DemoStack(Construct scope, String id, StackProps props, String assetPath, String springAssetPath,
                     String functionAssetPath, boolean enableSchedule, AuthConfig authConfig) {
        super(scope, id, props);

        Function greeting = function("Greeting", "GreetingHandler", assetPath);
        Function stream = function("Stream", "StreamHandler", assetPath);
        Function apiHandler = function("Api", "ApiHandler", assetPath);
        Function queueHandler = function("Queue", "QueueHandler", assetPath);
        Function scheduled = function("Scheduled", "ScheduledHandler", assetPath);
        Function s3Handler = function("S3", "S3Handler", assetPath);
        Function springHandler = springFunction("Spring", springAssetPath);
        // Function URL is simpler than API Gateway but lacks gateway routing and authorizers.
        Function urlHandler = springFunction("SpringUrl", springAssetPath);
        var functionUrl = urlHandler.addFunctionUrl(FunctionUrlOptions.builder()
                .authType(FunctionUrlAuthType.NONE).build());
        CfnPermission urlInvoke = CfnPermission.Builder.create(this, "SpringUrlInvokePermission")
                .action("lambda:InvokeFunction")
                .functionName(urlHandler.getFunctionArn())
                .principal("*")
                .build();
        urlInvoke.addPropertyOverride("InvokedViaFunctionUrl", true);
        // A separate Lambda isolates scaling and IAM, at the cost of more functions and cold starts.
        Function serviceHandler = springFunction("SpringService", springAssetPath);
        // Cloud Function uses a function bean rather than Spring MVC; it is a better fit for one operation.
        Function cloudHandler = Function.Builder.create(this, "SpringCloudFunction")
                .runtime(Runtime.JAVA_21)
                .architecture(software.amazon.awscdk.services.lambda.Architecture.ARM_64)
                .handler("org.springframework.cloud.function.adapter.aws.FunctionInvoker::handleRequest")
                .code(Code.fromAsset(functionAssetPath))
                .environment(java.util.Map.of("MAIN_CLASS", "com.example.cloudfunction.CloudFunctionApplication",
                        "spring_cloud_function_definition", "greet",
                        "LOGGING_LEVEL_ORG_SPRINGFRAMEWORK_CLOUD_FUNCTION_ADAPTER_AWS", "WARN"))
                .memorySize(1024)
                .timeout(Duration.seconds(30))
                .logGroup(logGroup("SpringCloud"))
                .build();

        Bucket uploads = Bucket.Builder.create(this, "UploadsBucket")
                .blockPublicAccess(BlockPublicAccess.BLOCK_ALL)
                .enforceSsl(true)
                .removalPolicy(RemovalPolicy.DESTROY)
                .autoDeleteObjects(true)
                .build();
        uploads.addEventNotification(EventType.OBJECT_CREATED, new LambdaDestination(s3Handler));

        String issuer = null;
        String audience = null;
        String authScope = null;
        if ("new".equals(authConfig.mode())) {
            UserPool pool = UserPool.Builder.create(this, "ApiUserPool")
                    .selfSignUpEnabled(false)
                    .removalPolicy(RemovalPolicy.DESTROY)
                    .build();
            ResourceServerScope readScope = ResourceServerScope.Builder.create()
                    .scopeName("invoke").scopeDescription("Invoke demo API").build();
            UserPoolResourceServer server = UserPoolResourceServer.Builder.create(this, "ApiResourceServer")
                    .userPool(pool).identifier("demo-api")
                    .scopes(List.of(readScope)).build();
            UserPoolClient client = UserPoolClient.Builder.create(this, "ApiClient")
                    .userPool(pool).generateSecret(true)
                    .oAuth(OAuthSettings.builder()
                            .flows(OAuthFlows.builder().clientCredentials(true).build())
                            .scopes(List.of(OAuthScope.resourceServer(server, readScope))).build())
                    .build();
            UserPoolDomain domain = UserPoolDomain.Builder.create(this, "ApiDomain")
                    .userPool(pool)
                    .cognitoDomain(CognitoDomainOptions.builder()
                            .domainPrefix("lambda-demo-" + getAccount() + "-" + getRegion()).build())
                    .build();
            issuer = pool.getUserPoolProviderUrl();
            audience = client.getUserPoolClientId();
            authScope = "demo-api/invoke";
            output("AuthUserPoolId", pool.getUserPoolId());
            output("AuthClientId", audience);
            output("AuthTokenUrl", domain.baseUrl() + "/oauth2/token");
        } else if ("existing".equals(authConfig.mode())) {
            issuer = authConfig.issuer();
            audience = authConfig.audience();
            authScope = authConfig.scope();
        } else if (!"none".equals(authConfig.mode())) {
            throw new IllegalArgumentException("Invalid authentication mode");
        }
        HttpJwtAuthorizer authorizer = null;
        if (!"none".equals(authConfig.mode())) {
            output("AuthIssuer", issuer);
            output("AuthAudience", audience);
            output("AuthScope", authScope);
            authorizer = HttpJwtAuthorizer.Builder.create("ApiJwtAuthorizer", issuer)
                    .jwtAudience(List.of(audience)).build();
        }
        output("AuthMode", authConfig.mode());
        HttpApi api = HttpApi.Builder.create(this, "HttpApi").build();
        addRoute(api, "/hello", HttpMethod.GET, new HttpLambdaIntegration("HelloIntegration", apiHandler),
                authorizer, authScope);
        addRoute(api, "/spring/{proxy+}", HttpMethod.ANY, new HttpLambdaIntegration("SpringIntegration", springHandler),
                authorizer, authScope);
        addRoute(api, "/spring-service/{proxy+}", HttpMethod.ANY,
                new HttpLambdaIntegration("SpringServiceIntegration", serviceHandler), authorizer, authScope);
        addRoute(api, "/cloud/hello", HttpMethod.GET, new HttpLambdaIntegration("SpringCloudIntegration", cloudHandler),
                authorizer, authScope);

        Queue deadLetterQueue = Queue.Builder.create(this, "DeadLetterQueue")
                .retentionPeriod(Duration.days(14))
                .build();
        Queue queue = Queue.Builder.create(this, "WorkQueue")
                .visibilityTimeout(Duration.seconds(180))
                .deadLetterQueue(DeadLetterQueue.builder()
                        .queue(deadLetterQueue)
                        .maxReceiveCount(3)
                        .build())
                .build();
        queueHandler.addEventSource(SqsEventSource.Builder.create(queue)
                .batchSize(10)
                .reportBatchItemFailures(true)
                .build());

        Rule.Builder.create(this, "HourlySchedule")
                .schedule(Schedule.rate(Duration.hours(1)))
                .enabled(enableSchedule)
                .targets(List.of(new LambdaFunction(scheduled)))
                .build();

        LambdaInvoke invokeGreeting = LambdaInvoke.Builder.create(this, "InvokeGreeting")
                .lambdaFunction(greeting)
                .payload(TaskInput.fromJsonPathAt("$"))
                .outputPath("$.Payload")
                .build();
        StateMachine workflow = StateMachine.Builder.create(this, "GreetingWorkflow")
                .definitionBody(software.amazon.awscdk.services.stepfunctions.DefinitionBody.fromChainable(invokeGreeting))
                .timeout(Duration.minutes(2))
                .build();

        output("GreetingFunctionName", greeting.getFunctionName());
        output("StreamFunctionName", stream.getFunctionName());
        output("ApiUrl", api.getApiEndpoint());
        output("QueueUrl", queue.getQueueUrl());
        output("DeadLetterQueueUrl", deadLetterQueue.getQueueUrl());
        output("StateMachineArn", workflow.getStateMachineArn());
        output("UploadsBucketName", uploads.getBucketName());
        output("S3FunctionName", s3Handler.getFunctionName());
        output("S3LogGroupName", s3Handler.getLogGroup().getLogGroupName());
        output("SpringFunctionName", springHandler.getFunctionName());
        output("SpringFunctionUrl", functionUrl.getUrl());
    }

    private void addRoute(HttpApi api, String path, HttpMethod method, HttpLambdaIntegration integration,
                          HttpJwtAuthorizer authorizer, String scope) {
        AddRoutesOptions.Builder options = AddRoutesOptions.builder()
                .path(path).methods(List.of(method)).integration(integration);
        if (authorizer != null) {
            options.authorizer(authorizer).authorizationScopes(List.of(scope));
        }
        api.addRoutes(options.build());
    }

    private Function function(String id, String handler, String assetPath) {
        return Function.Builder.create(this, id + "Function")
                .runtime(Runtime.JAVA_21)
                .architecture(software.amazon.awscdk.services.lambda.Architecture.ARM_64)
                .handler("com.example.lambdademo." + handler + "::handleRequest")
                .code(Code.fromAsset(assetPath))
                .memorySize(512)
                .timeout(Duration.seconds(30))
                .logGroup(logGroup(id))
                .build();
    }

    private LogGroup logGroup(String id) {
        return LogGroup.Builder.create(this, id + "Logs")
                .retention(RetentionDays.ONE_WEEK)
                .removalPolicy(RemovalPolicy.DESTROY)
                .build();
    }

    private Function springFunction(String id, String assetPath) {
        return Function.Builder.create(this, id + "Function")
                .runtime(Runtime.JAVA_21)
                .architecture(software.amazon.awscdk.services.lambda.Architecture.ARM_64)
                .handler("com.example.springapi.SpringLambdaHandler::handleRequest")
                .code(Code.fromAsset(assetPath))
                .memorySize(1024)
                .timeout(Duration.seconds(30))
                .logGroup(logGroup(id))
                .build();
    }

    private void output(String id, String value) {
        CfnOutput.Builder.create(this, id).value(value).build();
    }
}
