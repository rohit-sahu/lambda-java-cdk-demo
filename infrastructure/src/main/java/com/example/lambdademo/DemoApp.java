package com.example.lambdademo;

import java.nio.file.Files;
import java.nio.file.Path;
import software.amazon.awscdk.App;
import software.amazon.awscdk.Environment;
import software.amazon.awscdk.StackProps;

public class DemoApp {
    public static void main(String[] args) {
        Path jar = Path.of("functions", "target", "lambda-demo.jar").toAbsolutePath();
        Path springZip = Path.of("spring-api", "target", "spring-api.zip").toAbsolutePath();
        Path functionZip = Path.of("spring-function", "target", "spring-function.zip").toAbsolutePath();
        if (!Files.isRegularFile(jar) || !Files.isRegularFile(springZip) || !Files.isRegularFile(functionZip)) {
            throw new IllegalStateException("Build all Lambda artifacts first: mvn verify");
        }
        App app = new App();
        new DemoStack(app, stackName(app.getNode().tryGetContext("stackName")), StackProps.builder()
                .env(Environment.builder()
                        .account(System.getenv("CDK_DEFAULT_ACCOUNT"))
                        .region(System.getenv("CDK_DEFAULT_REGION"))
                        .build())
                .build(), jar.toString(), springZip.toString(), functionZip.toString(),
                scheduleEnabled(app.getNode().tryGetContext("enableSchedule")), AuthConfig.fromContext(app));
        app.synth();
    }

    static String stackName(Object value) {
        if (value == null) {
            return "JavaLambdaDemo";
        }
        if (!(value instanceof String name) || !name.matches("[A-Za-z][A-Za-z0-9-]{0,127}")
                || "CDKToolkit".equalsIgnoreCase(name)) {
            throw new IllegalArgumentException("stackName must be a CloudFormation stack name other than CDKToolkit");
        }
        return name;
    }

    static boolean scheduleEnabled(Object value) {
        if (value == null || Boolean.FALSE.equals(value) || "false".equals(value)) {
            return false;
        }
        if (Boolean.TRUE.equals(value) || "true".equals(value)) {
            return true;
        }
        throw new IllegalArgumentException("enableSchedule must be true or false");
    }
}
