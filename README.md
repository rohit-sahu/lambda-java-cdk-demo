# Java AWS Lambda + CDK learning lab

A hands-on lab for Java developers, from a first Lambda invocation to event-driven architecture and operational design. It creates **ten Java 21 demo functions**, an HTTP API, a Lambda Function URL, an S3 upload bucket, an SQS queue and dead-letter queue, an hourly EventBridge rule (disabled by default), and a Step Functions workflow. Java is used for both the functions and the AWS CDK infrastructure.

**This is a demo, not a production template.** API Gateway requires a scoped JWT in the `new` and `existing` authentication modes; selecting `none` makes all gateway routes **public and unauthenticated**. The separate Lambda Function URL is always public and unauthenticated in this demo. Deploy only into an account intended for experiments, do not put sensitive data into events, and destroy the stack when finished. Resources can incur charges, including after the free tier.

## Learning path

| Level | Example | What to learn |
|---|---|---|
| Beginner | `GreetingHandler` | `RequestHandler`, input validation, JSON serialization, synchronous invocation |
| Beginner | `StreamHandler` | `RequestStreamHandler` and explicit JSON parsing/serialization |
| Intermediate | `ApiHandler` | API Gateway HTTP API payload format 2.0, status codes, JSON responses |
| Intermediate | `spring-api` | Spring Boot controller behind API Gateway and a Lambda HTTP API v2 adapter |
| Intermediate | `spring-function` | Spring Cloud Function bean behind API Gateway |
| Intermediate | `QueueHandler` | SQS event source mapping, batching, partial failures, retries, dead-letter queues |
| Intermediate | `S3Handler` | S3 object-created notifications and asynchronous Lambda invocation |
| Intermediate | `ScheduledHandler` | EventBridge scheduled events and asynchronous execution |
| Advanced | `GreetingWorkflow` | Step Functions invoking Lambda, input/output mapping, orchestration and service retries |
| Lead | CDK stack and operational notes below | IAM boundaries, failure isolation, scaling, observability, cost, deployment tradeoffs |

These are representative approaches, not every possible Lambda integration. For example, SNS, DynamoDB Streams, Kinesis, Lambda container images, custom runtimes, and Java SnapStart are not implemented here. AWS SAM, CloudFormation, Terraform, and the Serverless Framework are alternative infrastructure approaches; this lab uses CDK.

## Lambda integration approaches

| Approach | Demo | Typical use case | Pros | Cons |
|---|---|---|---|---|
| Direct invocation | `GreetingHandler` | An application or CLI invokes a function and waits for a result | Simple; no API Gateway | Caller needs AWS permissions and handles invocation errors |
| API Gateway + plain Java Lambda | `GET /hello` | Lightweight HTTP APIs | Gateway routing and authorization options; small application | HTTP request and response handling is manual |
| API Gateway + Spring MVC | `/spring/*` | Existing Spring REST applications or APIs with several controllers | Familiar Spring programming model | Framework startup and memory overhead |
| API Gateway + separate Spring Lambda | `/spring-service/*` | Isolate a domain's scaling, IAM, or configuration | Independent Lambda settings and failure isolation | More functions and cold starts; this demo still shares the Spring artifact |
| Lambda Function URL + Spring MVC | `SpringFunctionUrl` | A simple direct HTTP endpoint | No API Gateway needed | Fewer API-management features; use IAM or add appropriate protection |
| API Gateway + Spring Cloud Function | `GET /cloud/hello` | Focused function-based operations or event handlers | Function-bean programming model | Not a Spring MVC controller; this demo uses API Gateway-specific event types |
| SQS → Lambda | `QueueHandler` | Background jobs, order processing, buffering traffic | Decoupling, retries, DLQ, partial batch failures | At-least-once delivery; requires idempotency and queue monitoring |
| S3 → Lambda | `S3Handler` | React to file uploads, such as image or document processing | Automatic event-driven processing | Events can be duplicated or arrive out of order; this demo only logs object metadata |
| EventBridge schedule → Lambda | `ScheduledHandler` | Periodic cleanup, reports, scheduled checks | Simple scheduled execution | Timing is approximate; failures need monitoring and recovery |
| Step Functions → Lambda | `GreetingWorkflow` | Multi-step business workflows | Orchestration, state and retry handling | Additional service complexity and cost; the demo invokes only one function |

`GreetingHandler` uses `RequestHandler`, while `StreamHandler` uses `RequestStreamHandler`. These are Java handler interfaces, not separate AWS integrations: the stream interface gives more serialization control but requires more code.

For this repository, use API Gateway for managed HTTP routes, SQS for reliable background work, S3 for upload events, EventBridge for schedules, and Step Functions when a process needs orchestration. Spring MVC is useful when familiar controllers matter; plain Java or Spring Cloud Function can suit smaller operations.

**Production caveat:** API Gateway's network endpoint is public and requires a token only in the authenticated modes; the separate Function URL is public and unauthenticated in every mode. The upload bucket is emptied when the demo stack is destroyed.

## Architecture

```text
AWS CLI -----------------------------> Greeting / Stream Lambda
Client -> HTTP API GET /hello -------> API Lambda
Client -> HTTP API /spring/* --------> Spring Boot Lambda
Client -> HTTP API /spring-service/* -> Separate Spring Boot Lambda
Client -> HTTP API /cloud/hello -----> Spring Cloud Function Lambda
Client -> Lambda Function URL -------> Spring Boot Lambda
Producer -> SQS queue ---------------> Queue Lambda --failed messages--> DLQ
Upload -> S3 bucket -----------------> S3 Lambda
EventBridge hourly rule (disabled) --> Scheduled Lambda
Step Functions ----------------------> Greeting Lambda
```

The six basic functions share a shaded JAR and each use an ARM64 Java 21 runtime, 512 MB memory, a 30-second timeout, and its own execution role and one-week CloudWatch log group. Three Spring MVC functions share a separate ZIP; Spring Cloud Function has its own ZIP. Each uses 1024 MB, the same runtime and timeout, and its own role and log group. CDK also creates Lambda-backed custom resources to configure bucket notifications and empty the bucket during deletion. CDK grants the permissions needed by the integrations. The queue's visibility timeout is 180 seconds (six times the Lambda timeout); messages returned as failures are retried and moved to the DLQ after three receives. Sending the exact body `fail` intentionally simulates failure. The queue example only logs successes; it does not persist business state.

## Prerequisites

- JDK 21, Maven 3.9+, Node.js 22 or 24, and npm.
- AWS CLI v2 configured with credentials authorized to bootstrap and deploy CDK, create the stack's resources, and pass the CDK-created roles. Check the target before deployment:

  ```bash
  aws sts get-caller-identity
  aws configure get region
  ```

- An AWS account and region supporting the services and Java 21 Lambda runtime. No AWS credentials are needed to run the unit tests.

### Free-tier and cost guidance

This lab is designed for experiments, **not guaranteed to be free**. Free-tier eligibility and service availability depend on account age, Free or Paid plan, region, credits and other usage. New Free-plan accounts have a limited lifetime and service access; Paid-plan accounts may be billed beyond eligible allowances and credits. Check your [AWS Free Tier plan and usage](https://aws.amazon.com/free/) and current service pricing before deploying.

- Use **one account and one region** for this lab. Automatic three-account deployment is disabled unless explicitly enabled below.
- The stack creates ten demo Lambdas plus two CDK-managed Lambda custom-resource providers, an HTTP API, a public Function URL, two SQS queues, a bucket, a state machine, roles and log groups. There is **no EC2 instance, VPC, NAT gateway, RDS database, or load balancer** in this stack. CDK bootstrap separately creates shared resources, including an asset bucket and ECR repository.
- Lambda compute is usage-based, not billed just for the number of functions. However, SQS polling can make requests even when the queue is empty; API calls, invocations and duration, logs, S3 storage/requests, Step Functions executions, data transfer and CDK assets can all consume allowances or incur charges. The scheduled rule is disabled by default; enabling it causes hourly invocations.
- The HTTP API is publicly reachable and requires a scoped JWT only in the authenticated modes. In `none` mode anyone can invoke every gateway route. The Function URL is always unauthenticated. Public access, including automated traffic, can consume credits or generate charges. Use an experiment-only account, secure or remove public endpoints before exposing real workloads, monitor usage, and destroy the stack when finished.
- Create an [AWS Budget](https://docs.aws.amazon.com/cost-management/latest/userguide/budgets-managing-costs.html) with email alerts and check Billing and Cost Management regularly. **Budget alerts are delayed and are not a spending cap.** Check free-tier usage and credits as well as billed costs.
- The explicitly configured demo log groups retain logs for one week and are destroyed with the stack. CDK custom-resource provider logs and the shared bootstrap asset bucket may remain after deletion; inspect them and any retained resources separately. Do not delete shared bootstrap resources without checking other users.

## Build and deploy

From the repository root:

```bash
npm ci
mvn verify
export AWS_DEFAULT_REGION=us-east-1  # change to your intended region
aws sts get-caller-identity          # verify the account before proceeding
npx cdk bootstrap                    # once per account/region, if not already bootstrapped
# New Cognito pool; see the authentication section for existing-pool and public alternatives.
npm run synth -- -c authMode=new
npm run diff -- -c authMode=new
npm run deploy -- -c authMode=new    # review IAM changes and approve
```

`mvn verify` must run before CDK commands: it creates `functions/target/lambda-demo.jar`, `spring-api/target/spring-api.zip`, and `spring-function/target/spring-function.zip`, which CDK uploads as assets. CDK uses the current AWS profile (`AWS_PROFILE` if set) and region. Bootstrapping creates shared resources that can incur charges and are not deleted by destroying this demo stack; do not remove a shared bootstrap stack without checking its other users.

### Local deployment script

After `npm ci` and bootstrapping the intended account and region, the local script verifies the account against your current AWS credentials, builds and tests the project, shows `cdk diff`, and requests confirmation before deployment. Use a stack name that is unique in the account and region:

```bash
python3 scripts/local_deploy.py --stack JavaLambdaDemo \
  --account 123456789012 --region us-east-1 --auth-mode new
```

Replace the account and region with your own; optionally add `--profile YOUR_PROFILE`. Select `--auth-mode none` only to make all API Gateway routes public. For `--auth-mode existing`, also supply `--auth-issuer`, `--auth-audience`, and `--auth-scope` as described below. Add `--enable-schedule` only if hourly invocations are wanted. Type the displayed `account/region/stack/DEPLOY` confirmation after reviewing the diff; CDK may also prompt for IAM approval.

The script uses the locally installed CDK CLI and Maven; it does not install dependencies or bootstrap AWS. The stack name is passed as CDK context `stackName`. When using other local CDK commands for a custom-named stack, include `-c stackName=YOUR_STACK_NAME` alongside the authentication context and select that same stack name. The existing GitHub deployment and destroy workflows still target `JavaLambdaDemo`. New Cognito pools use the same domain prefix within an account and region, so multiple stacks using `new` mode there will conflict; use an existing pool or separate accounts/regions.

### API authentication modes

Choose `new` or `existing` to require a JWT with a configured issuer, audience and OAuth scope on every API Gateway route. Select `none` explicitly only if you want all gateway routes public. You must select a mode for **every** synth, diff, deploy and local CDK destroy command; missing or invalid configuration fails rather than creating public routes. Do not commit credentials or tokens into CDK context.

**Public API (`none`):** No Cognito pool or gateway JWT authorizer is created, and anyone can invoke all four gateway routes without a token. Public traffic can generate charges; use this only for an experiment, monitor usage, and destroy the stack when finished. This setting does not change the separate Function URL, which is already public.

```bash
npm run synth -- -c authMode=none
npm run diff -- -c authMode=none
npm run deploy -- -c authMode=none
# After loading API from the stack outputs below:
curl "$API/hello?name=Ada"
AUTH_MODE=none API_URL="$API" python3 scripts/smoke_auth.py
```

**Before switching modes:** Review `cdk diff`. Changing an existing deployment from `new` to either `none` or `existing` removes the stack-created Cognito pool and its client under the demo's destroy policy; users, client credentials and other pool data can be permanently lost. Back up or migrate anything needed first. Changing to `none` also makes all gateway routes public.

**New pool:** The commands above create a Cognito user pool, a resource server with `demo-api/invoke`, a Cognito domain and a confidential client using the OAuth **client credentials** flow. This is machine-to-machine authentication, not an interactive user-login example. The domain prefix is derived from the account and region and must be globally available; a conflict causes deployment to fail. The client secret is generated by Cognito, not included in stack outputs. This demo pool has a destroy policy: deleting the stack deletes the pool and its clients. Cognito M2M clients and token requests can incur charges; check [Cognito pricing](https://aws.amazon.com/cognito/pricing/).

**Existing pool:** Use a Cognito pool and confidential client already configured for client credentials and an allowed custom resource-server scope. Pass its exact issuer, client ID and scope to every CDK command:

```bash
AUTH_ARGS=(-c authMode=existing \
  -c authIssuer=https://cognito-idp.us-east-1.amazonaws.com/us-east-1_EXAMPLE \
  -c authAudience=YOUR_CLIENT_ID -c authScope=YOUR_RESOURCE_SERVER/invoke)
npx cdk diff "${AUTH_ARGS[@]}"
npx cdk deploy "${AUTH_ARGS[@]}"
```

Replace the example values. The client must be permitted to request that scope. Existing Cognito resources are not managed or deleted by this stack.

**Get and validate a token:** After deployment, load the stack outputs using the shell function in the next section. For a new pool, retrieve `AuthTokenUrl`, `AuthClientId`, and `AuthUserPoolId` from CloudFormation outputs. Obtain the client secret from Cognito's app-client settings or an authorized secret store; `cognito-idp:DescribeUserPoolClient` can reveal it. For an existing pool, use its Cognito domain `/oauth2/token`, configured client ID and secret. Keep the secret out of shell history, source control, logs and process arguments.

```bash
export AUTH_TOKEN_URL="$(output AuthTokenUrl)"    # new pool; use your domain for existing pool
export AUTH_CLIENT_ID="$(output AuthClientId)"      # new pool; use your client ID for existing pool
export AUTH_SCOPE="$(output AuthScope)"
export AUTH_MODE="$(output AuthMode)"              # new or existing
export API_URL="$API"
read -rs -p "Cognito client secret: " AUTH_CLIENT_SECRET; echo
export AUTH_CLIENT_SECRET
python3 scripts/smoke_auth.py
ACCESS_TOKEN=$(PYTHONPATH=scripts python3 -c 'import os, smoke_auth; print(smoke_auth.access_token(os.environ["AUTH_TOKEN_URL"], os.environ["AUTH_CLIENT_ID"], os.environ["AUTH_CLIENT_SECRET"], os.environ["AUTH_SCOPE"]))')
unset AUTH_CLIENT_SECRET
```

In `new` or `existing` mode, the smoke test checks that each route rejects missing and invalid tokens and accepts the scoped token. In `none` mode it checks anonymous responses instead and needs no OAuth credentials; missing or invalid `AUTH_MODE` fails. API Gateway validates JWT signatures using the issuer's JWKS, issuer, `aud` (or `client_id` if `aud` is absent), time claims and required scope. It may cache signing keys; plan key rotation accordingly. A valid JWT does not replace application-level authorization. Limit direct Lambda invocation permissions too, because those calls bypass API Gateway. The Function URL remains public and bypasses this authorizer.

The examples below use `-H "Authorization: Bearer $ACCESS_TOKEN"` for gateway requests. Avoid sharing tokens; command-line arguments can be visible to local processes. Run `unset ACCESS_TOKEN` when done. Do not use the generated M2M secret in browser or mobile applications.

For `authMode=none`, omit the `-H "Authorization: Bearer $ACCESS_TOKEN"` argument from the gateway examples; no token is needed.

### Automated deployments (optional)

The GitHub Actions workflow builds and tests every push and pull request, but **does not deploy by default**. For the single-account lab, deploy manually using the commands above. To opt in to the separate-account pipeline, set the repository Actions variable `ENABLE_AUTO_DEPLOY` to exactly `true`. A push to `main` then deploys sequentially to **dev**, **stage**, and **production** in separate AWS accounts. It builds the Lambda artifacts once and uses those same artifacts and commit for every environment. After each deployment it checks the HTTP API and Function URL greeting responses; a failed deployment or smoke test stops promotion. A smoke-test failure does not roll back a deployment that already succeeded.

Before setting `ENABLE_AUTO_DEPLOY`:

1. Create GitHub Environments named `dev`, `stage`, and `production`. Restrict their deployment branches to `main`. Configure **required reviewers** on `production`; without this setting, production deploys automatically. Verify that environment protection and required reviewers are supported and enabled for your repository's GitHub plan and visibility.
2. In each environment, set the Actions variables `AWS_ACCOUNT_ID` (12-digit account ID), `AWS_REGION`, and `AWS_ROLE_ARN` (the deployment role ARN for that account). The pipeline checks the account returned by the assumed role against `AWS_ACCOUNT_ID`.
3. Configure GitHub's OIDC provider and a deployment role in each account. Restrict each role's trust policy to the repository and its matching environment. For example, the production role's trust conditions should include:

   ```json
   {
     "StringEquals": {
       "token.actions.githubusercontent.com:aud": "sts.amazonaws.com",
       "token.actions.githubusercontent.com:sub": "repo:OWNER/REPOSITORY:environment:production"
     }
   }
   ```

   Replace `OWNER/REPOSITORY` and use `environment:dev` and `environment:stage` for the other roles. Attach the permissions needed to assume the CDK bootstrap roles and deploy this stack, following your organization's least-privilege policies.
4. Bootstrap CDK once in each target account and region using authorized administrative credentials. Review the bootstrap CloudFormation execution role's permissions: the default bootstrap configuration can grant broad permissions.
5. Protect `main` with required reviews and the build check. GitHub Environment branch restrictions and approvals must be configured outside this repository; the workflow alone cannot enforce them. Commit the workflow and configuration to the repository before pushing to `main`.
6. In each GitHub Environment explicitly set `AUTH_MODE` to `new`, `existing`, or `none`. With `none`, all gateway routes become public, no OAuth credentials are required, and the smoke test checks anonymous responses. For `new` or `existing`, set `AUTH_TOKEN_URL` to the Cognito token endpoint and `AUTH_CLIENT_ID` to the authorized app client ID; store the client secret in the environment secret `AUTH_CLIENT_SECRET`. For `existing`, also set `AUTH_ISSUER`, `AUTH_AUDIENCE`, and `AUTH_SCOPE`; `AUTH_CLIENT_ID` must equal `AUTH_AUDIENCE`. For `new`, first deploy manually to create the pool and client, then configure the environment using its stack outputs and client secret. Protected-mode deployments fail before deployment if test credentials are missing, and verify the new pool's token endpoint and client ID against stack outputs. Secure environment variable and secret access; the token endpoint receives the client secret. Switching from `new` deletes the stack-created pool as described above.

The deployment uses `cdk diff` for visibility and `--require-approval never` because Actions is non-interactive. Review changes in pull requests and use the production environment approval before deployment. GitHub Actions concurrency prevents overlapping runs for the same branch, but pending runs can be replaced by newer pushes; it is not a FIFO release queue. Smoke tests cover the HTTP API and Function URL, not S3, the queue, scheduler, or workflow. Automated deployments use the default disabled schedule.

**This automated pipeline does not make the demo production-ready:** its Function URL remains public and unauthenticated, and the stack lacks production safeguards described below.

After deployment, the stack outputs contain names, URLs, and the workflow ARN. To load them into the current shell:

```bash
output() {
  aws cloudformation describe-stacks --stack-name JavaLambdaDemo \
    --query "Stacks[0].Outputs[?OutputKey=='$1'].OutputValue | [0]" --output text
}
GREETING=$(output GreetingFunctionName)
STREAM=$(output StreamFunctionName)
API=$(output ApiUrl)
SPRING_URL=$(output SpringFunctionUrl)
QUEUE=$(output QueueUrl)
DLQ=$(output DeadLetterQueueUrl)
WORKFLOW=$(output StateMachineArn)
UPLOADS_BUCKET=$(output UploadsBucketName)
S3_FUNCTION=$(output S3FunctionName)
S3_LOG_GROUP=$(output S3LogGroupName)
```

## Implementation walkthrough

Each approach packages Java code, defines AWS resources in CDK, and uses CloudFormation to create them. The examples below use the output variables loaded above.

### Common build and deployment

1. `mvn verify` builds three artifacts: `functions/target/lambda-demo.jar` for plain Java handlers, `spring-api/target/spring-api.zip` for Spring MVC, and `spring-function/target/spring-function.zip` for Spring Cloud Function.
2. `infrastructure/src/main/java/com/example/lambdademo/DemoApp.java` checks that all three artifacts exist and creates the CDK stack.
3. `DemoStack.java` defines the Lambda functions, event sources, API routes, and permissions.
4. CDK synthesizes a CloudFormation template and uploads the artifacts during deployment. Follow the [build and deploy](#build-and-deploy) instructions after verifying the target AWS account and region.

### 1. Direct Lambda invocation

**Flow:** Caller → Lambda → response

1. `GreetingHandler.java` implements `RequestHandler`.
2. Lambda converts the JSON request into a Java `Map` and calls `handleRequest`.
3. The handler validates `name` and returns a greeting.
4. CDK creates the function and sets the handler entry point.
5. A caller invokes it directly using the AWS SDK or CLI and receives the result.

This is useful for service-to-service calls where the caller has AWS credentials. An invalid name throws an exception; direct invocation callers should inspect `FunctionError`.

### 2. Stream handler

**Flow:** Caller → Lambda → input/output streams

1. `StreamHandler.java` implements `RequestStreamHandler`.
2. Instead of receiving a deserialized object, it receives an `InputStream` and an `OutputStream`.
3. Jackson reads the request JSON; the handler calls `GreetingHandler` and writes the response JSON.
4. CDK deploys it as a separate Lambda.

This is a handler style, not a different AWS trigger. It is useful when you need control over serialization; it does not by itself enable HTTP response streaming.

### 3. API Gateway and plain Java Lambda

**Flow:** Client → API Gateway → `ApiHandler` → response

1. CDK creates an HTTP API and the `GET /hello` route.
2. `HttpLambdaIntegration` connects that route to the API Lambda.
3. API Gateway sends an HTTP API v2 event to `ApiHandler.java`.
4. The handler reads the `name` query parameter and calls `GreetingHandler`.
5. It returns HTTP 200 with JSON, or HTTP 400 for invalid input.

```bash
curl -H "Authorization: Bearer $ACCESS_TOKEN" "$API/hello?name=Ada"
```

This is suitable for a lightweight HTTP endpoint without a full web framework.

### 4. API Gateway and Spring MVC Lambda

**Flow:** Client → API Gateway → Lambda adapter → Spring controller

1. `SpringApiApplication.java` defines the Spring Boot application.
2. `GreetingController.java` defines `GET /spring/hello`.
3. `SpringLambdaHandler.java` initializes the AWS Serverless Java Container adapter.
4. CDK routes `/spring/{proxy+}` to the Spring Lambda.
5. The adapter converts API Gateway's event into a request for Spring MVC; the controller returns JSON.

```bash
curl -H "Authorization: Bearer $ACCESS_TOKEN" "$API/spring/hello?name=Ada"
```

This is useful when migrating or building an API using familiar Spring controllers. The Spring context is initialized when a Lambda execution environment starts, so cold-start behavior should be measured.

### 5. Separate Spring Lambda behind the same gateway

**Flow:** Client → shared API Gateway → separate Spring Lambda

1. CDK creates a second Spring Lambda using the same ZIP and handler as the previous example.
2. It routes `/spring-service/{proxy+}` to that second function.
3. The same `GreetingController` handles `/spring-service/hello`.
4. Each Lambda has its own execution role, log group, scaling, and configuration.

```bash
curl -H "Authorization: Bearer $ACCESS_TOKEN" "$API/spring-service/hello?name=Ada"
```

The example shows infrastructure isolation. It is not a separately developed or independently packaged Spring service.

### 6. Lambda Function URL and Spring MVC

**Flow:** Client → Function URL → Spring Lambda → controller

1. CDK creates another Lambda from the Spring ZIP.
2. It attaches a Function URL with `NONE` authentication and adds permissions for URL invocation.
3. HTTP requests reach Lambda directly, without API Gateway.
4. The same Spring adapter forwards the request to `GreetingController`.

```bash
curl "${SPRING_URL%/}/spring/hello?name=Ada"
```

This is useful for a simple HTTP endpoint that does not need API Gateway features. **This demo URL is public**; `AWS_IAM` is an alternative for signed, authenticated requests.

### 7. API Gateway and Spring Cloud Function

**Flow:** Client → API Gateway → `FunctionInvoker` → Spring function bean

1. `CloudFunctionApplication.java` defines a `greet` function bean.
2. CDK sets Spring Cloud Function's `FunctionInvoker` as the Lambda handler and selects `greet` through an environment variable.
3. API Gateway routes `GET /cloud/hello` to the function.
4. The bean receives an API Gateway event, validates `name`, and returns an HTTP response.

```bash
curl -H "Authorization: Bearer $ACCESS_TOKEN" "$API/cloud/hello?name=Ada"
```

This illustrates a function-oriented style rather than a Spring MVC controller. The current bean explicitly uses AWS event types, so it is coupled to API Gateway's event format.

### 8. SQS to Lambda

**Flow:** Producer → SQS → Lambda → success or retry/DLQ

1. CDK creates a work queue, a dead-letter queue, and an SQS event source mapping.
2. Lambda polls the queue and passes batches to `QueueHandler.java`.
3. The handler logs successful messages. A body of `fail` simulates an error.
4. It returns failed message IDs using the partial batch response format.
5. Failed messages are retried; after three receives, SQS moves them to the DLQ.

This is useful for background jobs and buffering traffic. Delivery is at least once, so real side effects need idempotency.

### 9. S3 to Lambda

**Flow:** Upload → S3 notification → Lambda

1. CDK creates an upload bucket and an S3 Lambda function.
2. It configures an `ObjectCreated` notification and grants S3 permission to invoke the function.
3. Uploading an object asynchronously invokes `S3Handler.java`.
4. The handler logs the bucket name and encoded object key; it does not read the object.

```bash
aws s3 cp events/greeting.json "s3://$UPLOADS_BUCKET/examples/greeting.json"
```

This pattern suits file-processing workflows. Notifications can be duplicated or arrive out of order. The demo bucket and its objects are deleted when the stack is destroyed.

### 10. EventBridge schedule to Lambda

**Flow:** Hourly EventBridge rule → Lambda

1. CDK creates a disabled-by-default EventBridge rule with `Schedule.rate(Duration.hours(1))`.
2. The rule invokes `ScheduledHandler.java`.
3. The handler logs that it received the scheduled invocation.

Use this for periodic work such as cleanup or reports. The schedule is approximate, and production jobs need failure monitoring and recovery.

### 11. Step Functions to Lambda

**Flow:** Start execution → state machine → Lambda → workflow result

1. CDK creates a `LambdaInvoke` task targeting `GreetingHandler`.
2. It passes the workflow input to Lambda and selects the Lambda payload as the task output.
3. CDK creates a state machine with a two-minute timeout.
4. Starting an execution with `{"name":"Ada"}` produces the greeting when successful.

This demo has one task; the same pattern can be extended with multiple steps, branching, and service integrations.

**Security:** HTTP API routes require a scoped JWT only in `new` or `existing` mode; in `none` they are public. The Function URL is always public and unauthenticated. Add appropriate access controls before using this lab for real workloads.

### Try each pattern

**Synchronous direct invocation:**

```bash
aws lambda invoke --function-name "$GREETING" --cli-binary-format raw-in-base64-out \
  --payload fileb://events/greeting.json /tmp/lambda-greeting-response.json
cat /tmp/lambda-greeting-response.json
aws lambda invoke --function-name "$STREAM" --cli-binary-format raw-in-base64-out \
  --payload fileb://events/greeting.json /tmp/lambda-stream-response.json
cat /tmp/lambda-stream-response.json
```

Both return `{"message":"Hello, Ada!"}`. Try `events/invalid-greeting.json` to see a function error; for Lambda invocations, inspect `FunctionError` in the CLI metadata as well as the response file.

**HTTP API:**

```bash
curl -i -H "Authorization: Bearer $ACCESS_TOKEN" "$API/hello?name=Ada"
curl -i -H "Authorization: Bearer $ACCESS_TOKEN" "$API/hello"
```

The first returns HTTP 200; the second returns HTTP 400. Do not send sensitive information in query strings.

**Spring Boot HTTP API:** The same API Gateway sends `/spring/{proxy+}` requests to a separate Lambda. The AWS Serverless Java Container adapts HTTP API v2 events to Spring MVC; controllers own the routes under `/spring/`.

```bash
curl -i -H "Authorization: Bearer $ACCESS_TOKEN" "$API/spring/hello?name=Ada"
curl -i -H "Authorization: Bearer $ACCESS_TOKEN" "$API/spring/hello"
```

The first returns `{"message":"Hello, Ada from Spring Boot!"}`; the second returns HTTP 400. To run the same Spring application locally without AWS:

```bash
mvn -pl spring-api spring-boot:run
# In another terminal:
curl -i "http://localhost:8080/spring/hello?name=Ada"
```

The Spring function is a demo; its gateway routes require authentication only in `new` or `existing` mode, and its separate Function URL is always public. Spring Boot can have higher cold-start latency than the plain Java handler; measure it and consider tuning memory or Lambda SnapStart for a real workload.

**Alternative Spring approaches:** These use the same deployment but separate Lambda functions, so scaling and permissions can be changed independently. `spring-service` deliberately shares the same controller and artifact to focus on the infrastructure isolation; it is not a separately deployed application.

| Approach | Try it | Pros | Cons |
|---|---|---|---|
| Spring MVC + API Gateway | `GET $API/spring/hello?name=Ada` | Familiar controllers; gateway routing and authorizer options | Spring startup and API Gateway overhead |
| Separate Spring MVC Lambda + shared gateway | `GET $API/spring-service/hello?name=Ada` | Separate scaling, IAM and configuration per domain | More functions, deployments and cold starts; this demo still shares an artifact |
| Spring MVC + Function URL | `curl "${SPRING_URL%/}/spring/hello?name=Ada"` | Direct HTTP endpoint, no gateway required | No API Gateway routing or authorizers; limited built-in access controls |
| Spring Cloud Function + API Gateway | `GET $API/cloud/hello?name=Ada` | Simple function bean for focused operations and event handlers | Not a Spring MVC REST controller; this example explicitly handles API Gateway event and response types |

The gateway routes require a scoped JWT in `new` and `existing` modes and are public in `none` mode; their network endpoint remains public in all modes. The Function URL uses `NONE` authorization and is **public**; it can use `AWS_IAM` for signed requests. The gateway route for Spring Cloud Function accepts GET only; missing or blank `name` returns 400 for callers who can reach the handler. Lambda and gateway charges, cold starts, and deployment complexity differ; measure rather than assume one approach is always cheaper or faster. None of the examples implements production throttling or fine-grained application authorization.

**SQS and the DLQ:**

```bash
aws sqs send-message --queue-url "$QUEUE" --message-body hello
aws sqs send-message --queue-url "$QUEUE" --message-body fail
aws sqs get-queue-attributes --queue-url "$DLQ" --attribute-names ApproximateNumberOfMessages
```

The failure is retried after each visibility timeout; allow several minutes for it to reach the DLQ. Queue counts are approximate. Inspect the queue function logs in CloudWatch to follow processing.

**S3 object-created event:**

```bash
aws s3 cp events/greeting.json "s3://$UPLOADS_BUCKET/examples/greeting.json"
aws logs tail "$S3_LOG_GROUP" --since 10m
```

The function logs the bucket name and URL-encoded key, not the object contents. Notifications are asynchronous, so the log may take time to appear; rerun the `logs tail` command if needed. S3 notifications can be duplicated or arrive out of order. Implement idempotency and appropriate failure monitoring before adding business processing. Do not put sensitive information in object keys. The function does not read objects and has no S3 read permissions.

**Scheduled event:** `scheduleEnabled` in `DemoApp.java` controls whether the hourly EventBridge rule automatically invokes `ScheduledHandler`. It is **disabled by default** to avoid recurring invocations while the lab is not in use. The handler currently only logs `Scheduled invocation received`; a real scheduled Lambda could clean up old data, generate a report, or check a service periodically.

To enable the rule, review and deploy explicitly:

```bash
npx cdk diff -c authMode=new -c enableSchedule=true
npx cdk deploy -c authMode=new -c enableSchedule=true
```

The example uses a new pool; for an existing pool replace `-c authMode=new` with `"${AUTH_ARGS[@]}"` from the authentication section, or use `-c authMode=none` for a public API. Find the scheduled function and its logs in the Lambda/CloudWatch consoles. EventBridge schedules are not exact-to-the-second. To stop hourly invocations, deploy again with the same authentication arguments but without `enableSchedule=true`. Any later deployment without the flag, including the automated pipeline, also disables the rule. Changing context can update an existing stack, so review `cdk diff` first.

**Workflow:**

```bash
EXECUTION=$(aws stepfunctions start-execution --state-machine-arn "$WORKFLOW" \
  --input file://events/greeting.json --query executionArn --output text)
aws stepfunctions describe-execution --execution-arn "$EXECUTION"
```

Execution is asynchronous; repeat the last command until the status is terminal. A successful output is the greeting JSON. An invalid input fails the execution; Lambda service exceptions have the CDK task's default retry policy.

## Lead-level considerations

- **Delivery and idempotency:** SQS/Lambda is at-least-once, and even successful messages can be delivered again. Partial batch responses prevent successful records from being retried *because another record failed*, but do not guarantee exactly-once processing. Implement an idempotency key and durable conditional write (for example, in DynamoDB) before adding side effects. This example does not implement idempotency. For FIFO queues, stop processing after the first failure and return failed and unprocessed records; this lab uses a standard queue.
- **Retries and recovery:** Set queue visibility, redrive count and DLQ retention to the workload's timeout and recovery objectives. Alarm on DLQ depth, oldest-message age, Lambda errors and throttles, and workflow failures. Inspect and redrive DLQ messages only after fixing the cause.
- **Security:** Add appropriate throttling, input limits, fine-grained authorization, and, where required, a WAF before exposing a real API. Protect or remove the public Function URL. Limit IAM to required actions/resources, restrict who can invoke functions and start workflows, protect secrets with Secrets Manager, and never log sensitive payloads. Encryption at rest and in transit should be assessed against your organization's requirements.
- **Scaling and cost:** SQS can scale Lambda consumers rapidly. Set event-source maximum concurrency or reserved concurrency to protect downstream systems, and tune batch size, timeout and memory using load tests. Account for API requests, invocations and duration, logs, queue requests, workflow transitions and scheduled invocations.
- **Reliability and observability:** Add structured logs with correlation IDs, metrics, tracing, dashboards and actionable alarms. Use deployment environments, automated integration tests, staged releases and rollback procedures. Manage compatibility and schema evolution for producers and consumers.
- **Java performance and packaging:** This lab uses a ZIP-compatible shaded JAR. Consider cold-start effects, dependency size, provisioned concurrency or SnapStart when supported by the workload, and container images for image-specific needs. Compare cost and latency before choosing.
- **Infrastructure lifecycle:** Review `cdk diff` before changes. This demo destroys its log groups and automatically empties and deletes its upload bucket with the stack, and does not protect queue data; configure retention, deletion protection, backups, and change controls to meet production requirements.

## Clean up

```bash
npm run destroy -- -c authMode=new
```

For an existing pool use `npx cdk destroy "${AUTH_ARGS[@]}"` with the original authentication configuration; for public mode use `npm run destroy -- -c authMode=none`. Confirm the prompt and check the CloudFormation console for deletion failures. This permanently deletes the upload bucket **and all its objects**, the demo queues and their messages, functions, workflow, API and demo log groups. A stack-created Cognito pool and its clients are also deleted; an existing pool is not. Shared CDK bootstrap resources remain. Preserve any data needed first.

### Local destroy script

The local script deletes the selected CloudFormation stack and empties its specified S3 bucket, including all versions, delete markers and incomplete multipart uploads. It only accepts a bucket **directly managed by that stack**, verifies the account, region and bucket owner, and refuses the `CDKToolkit` stack. It does not delete shared bootstrap resources. First find the stack's bucket, for example:

```bash
aws cloudformation describe-stack-resources --stack-name JavaLambdaDemo --region us-east-1 \
  --query 'StackResources[?ResourceType==`AWS::S3::Bucket`].[LogicalResourceId,PhysicalResourceId]' --output table
python3 scripts/local_destroy.py --stack JavaLambdaDemo --bucket YOUR_STACK_BUCKET \
  --account 123456789012 --region us-east-1
```

Use the correct account, region and bucket, and add `--profile YOUR_PROFILE` if needed. Review the printed stack ARN and warning, then type the exact `account/region/stack/bucket/DELETE` confirmation. **Deletion is irreversible:** bucket data and stack-managed resources can be destroyed. Pause automated deployments first to prevent recreation. The credentials and CloudFormation execution role need permissions for stack deletion and S3 version listing, object deletion, multipart abort and bucket deletion.

CloudFormation manages deletion of other stack resources and applies their deletion policies. The script deletes the selected bucket even if CloudFormation retains it, but reports other retained resources rather than automatically deleting them. It cannot guarantee removal of nested-stack retained resources, externally created or previously orphaned resources, shared infrastructure, OIDC roles, logs created outside the stack, or KMS keys awaiting mandatory deletion. Other stack buckets are handled by CloudFormation, not emptied by this script. Termination protection, Object Lock, active dependencies, inaccessible objects or insufficient permissions can stop cleanup; inspect CloudFormation and the account for failures and remaining resources. If CloudFormation has already deleted the stack, use the reported resource details for manual cleanup: the script cannot revalidate or retry a bucket once its stack is gone.

### Automated destruction

After committing the workflows to `main`, use **Actions → Destroy environment → Run workflow** on `main`. Select `dev`, `stage`, or `production` and one of these scopes:

- `application-only` deletes the `JavaLambdaDemo` CloudFormation stack. Enter `environment/account-id/region/DELETE`, for example `dev/123456789012/us-east-1/DELETE`.
- `application-and-bootstrap` also empties and deletes the `CDKToolkit` staging bucket, including all object versions and incomplete uploads, deletes its container asset repository and images, and deletes the bootstrap stack. Enter `environment/account-id/region/DELETE-BOOTSTRAP`.

**Only choose bootstrap deletion if the entire `CDKToolkit` stack is dedicated to this application.** It can be shared across applications and repositories; deleting it breaks their deployments and destroys their assets. Confirm that no other application or deployment uses it. You must bootstrap again before deploying to that account and region. The workflow supports the standard `CDKToolkit` stack and standard `StagingBucket` and `ContainerAssetsRepository` logical IDs; custom bootstrap setups require a separate reviewed procedure.

The workflow uses the selected GitHub Environment's `AWS_ACCOUNT_ID`, `AWS_REGION` and `AWS_ROLE_ARN` settings and its approval rules. Configure required reviewers for any environment where deletion needs approval, especially production. The role and, where applicable, the CloudFormation execution role need permissions to delete the stack and all its resources; bootstrap cleanup also requires permissions to list and delete S3 object versions, abort multipart uploads, delete the bucket and force-delete the ECR repository. Grant only the intended resources. CloudFormation termination protection, retained resources, S3 Object Lock, active dependencies, or insufficient permissions can prevent complete cleanup; inspect failed Actions logs and CloudFormation events and resolve the cause before retrying.

The demo stack creates an S3 upload bucket but no VPC. Its CDK auto-delete custom resource empties the bucket before CloudFormation deletes it; deletion fails if cleanup cannot complete. CloudFormation deletes resources managed by the stack according to their deletion policies; it cannot delete resources outside the selected stacks or guarantee deletion of resources retained by policy. The workflow reports resources CloudFormation skips during application-stack deletion and fails rather than continuing to bootstrap cleanup. Resolve any reported retained resources before retrying: a retry cannot re-detect resources from a stack that has already been deleted. Check the CloudFormation console and account for retained or previously orphaned resources. A bootstrap KMS key, if configured, may remain pending deletion under AWS's mandatory waiting period.

Destroy and main-branch deployment runs share a concurrency group, but GitHub can replace pending runs. If automatic deployment has been enabled, a later push to `main` can recreate the stack. Disable deployments or coordinate with your team if the environment should remain deleted. Destruction is permanent and does not delete the GitHub OIDC provider, GitHub deployment role, or unrelated account resources.

## Repository layout

```text
functions/       Lambda handlers and unit tests
spring-api/      Spring Boot API, Lambda adapter, and packaged-event tests
spring-function/ Spring Cloud Function API and packaged-event tests
infrastructure/  Java CDK app, stack, and synthesized-template tests
scripts/         Local deploy/destroy, workflow helpers, and tests
events/          Sample Lambda invocation payloads
cdk.json         CDK app command
```
