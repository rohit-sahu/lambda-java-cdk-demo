#!/usr/bin/env python3
"""Delete the demo stack and, only when requested, its dedicated CDK bootstrap."""

import json
import os
import subprocess


class AwsCommandError(RuntimeError):
    pass


def aws(*args):
    try:
        result = subprocess.run(
            ["aws", *args, "--output", "json"],
            check=True,
            text=True,
            capture_output=True,
        )
    except subprocess.CalledProcessError as error:
        raise AwsCommandError(f"AWS CLI failed: {error.stderr.strip()}") from error
    return json.loads(result.stdout) if result.stdout.strip() else {}


def delete_stack(name, check_retained=False):
    stack_id = name
    if check_retained:
        try:
            stack = aws("cloudformation", "describe-stacks", "--stack-name", name)
        except AwsCommandError as error:
            if "(ValidationError)" in str(error) and f"Stack with id {name} does not exist" in str(error):
                print(f"Stack {name} is already absent", flush=True)
                return
            raise
        stack_id = stack["Stacks"][0]["StackId"]
    print(f"Deleting CloudFormation stack {name}", flush=True)
    aws("cloudformation", "delete-stack", "--stack-name", stack_id)
    aws("cloudformation", "wait", "stack-delete-complete", "--stack-name", stack_id)
    if check_retained:
        resources = aws("cloudformation", "list-stack-resources", "--stack-name", stack_id)
        retained = [resource for resource in resources["StackResourceSummaries"]
                    if resource["ResourceStatus"] == "DELETE_SKIPPED"]
        if retained:
            raise RuntimeError(f"CloudFormation retained resources; inspect and remove them: {retained}")


def bootstrap_resources():
    response = aws("cloudformation", "describe-stack-resources", "--stack-name", "CDKToolkit")
    resources = {resource["LogicalResourceId"]: resource for resource in response["StackResources"]}
    bucket = resources["StagingBucket"]
    repository = resources["ContainerAssetsRepository"]
    if bucket["ResourceType"] != "AWS::S3::Bucket" or repository["ResourceType"] != "AWS::ECR::Repository":
        raise ValueError("Unexpected CDKToolkit resource types; refusing bootstrap cleanup")
    return bucket["PhysicalResourceId"], repository["PhysicalResourceId"]


def empty_bucket(bucket, account):
    owner = ("--expected-bucket-owner", account)
    while True:
        page = aws("s3api", "list-object-versions", "--bucket", bucket, *owner,
                   "--max-keys", "1000", "--no-paginate")
        objects = [{"Key": item["Key"], "VersionId": item["VersionId"]}
                   for item in page.get("Versions", []) + page.get("DeleteMarkers", [])]
        if not objects:
            if page.get("IsTruncated"):
                raise RuntimeError("Object version listing was truncated without any objects")
            break
        result = aws("s3api", "delete-objects", "--bucket", bucket, *owner,
                     "--delete", json.dumps({"Objects": objects, "Quiet": True}))
        if result.get("Errors"):
            raise RuntimeError(f"Unable to delete bucket objects: {result['Errors']}")

    while True:
        page = aws("s3api", "list-multipart-uploads", "--bucket", bucket, *owner,
                   "--max-uploads", "1000", "--no-paginate")
        uploads = page.get("Uploads", [])
        if not uploads:
            if page.get("IsTruncated"):
                raise RuntimeError("Multipart upload listing was truncated without any uploads")
            break
        for upload in uploads:
            aws("s3api", "abort-multipart-upload", "--bucket", bucket, *owner,
                "--key", upload["Key"], "--upload-id", upload["UploadId"])


def delete_bootstrap(account):
    bucket, repository = bootstrap_resources()
    print(f"Emptying and deleting dedicated bootstrap bucket {bucket}", flush=True)
    try:
        empty_bucket(bucket, account)
        aws("s3api", "delete-bucket", "--bucket", bucket, "--expected-bucket-owner", account)
    except AwsCommandError as error:
        if "(NoSuchBucket)" not in str(error):
            raise
        print(f"Bootstrap bucket {bucket} is already absent", flush=True)
    print(f"Deleting dedicated bootstrap image repository {repository}", flush=True)
    try:
        aws("ecr", "delete-repository", "--repository-name", repository,
            "--registry-id", account, "--force")
    except AwsCommandError as error:
        if "(RepositoryNotFoundException)" not in str(error):
            raise
        print(f"Bootstrap repository {repository} is already absent", flush=True)
    delete_stack("CDKToolkit")


def main():
    scope = os.environ["SCOPE"]
    account = os.environ["ACCOUNT_ID"]
    if scope not in ("application-only", "application-and-bootstrap"):
        raise ValueError("Invalid deletion scope")
    # Resolve bootstrap resources before deleting anything, so missing permissions
    # or an unsupported template cannot cause a partial application teardown.
    if scope == "application-and-bootstrap":
        bootstrap_resources()
    delete_stack("JavaLambdaDemo", check_retained=True)
    if scope == "application-and-bootstrap":
        delete_bootstrap(account)


if __name__ == "__main__":
    main()
