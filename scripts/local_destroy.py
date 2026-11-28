#!/usr/bin/env python3
"""Delete a CloudFormation stack and its explicitly selected stack-owned S3 bucket."""

import argparse

import destroy
import local_common


def find_target(stack_name, bucket):
    stack = destroy.aws("cloudformation", "describe-stacks", "--stack-name", stack_name)["Stacks"][0]
    stack_id = stack["StackId"]
    resources = destroy.aws("cloudformation", "list-stack-resources", "--stack-name", stack_id)
    matches = [resource for resource in resources["StackResourceSummaries"]
               if resource.get("ResourceType") == "AWS::S3::Bucket"
               and resource.get("PhysicalResourceId") == bucket
               and resource.get("ResourceStatus") not in ("DELETE_COMPLETE", "DELETE_SKIPPED")]
    if len(matches) != 1:
        raise ValueError("Bucket must be a directly managed, active S3 resource of the selected stack")
    if stack.get("EnableTerminationProtection"):
        raise ValueError("Stack has termination protection enabled; no resources were deleted")
    return stack_id, matches[0]["LogicalResourceId"]


def delete_target(stack_id, bucket, logical_id, account):
    destroy.empty_bucket(bucket, account)
    destroy.aws("cloudformation", "delete-stack", "--stack-name", stack_id)
    destroy.aws("cloudformation", "wait", "stack-delete-complete", "--stack-name", stack_id)
    resources = destroy.aws("cloudformation", "list-stack-resources", "--stack-name", stack_id)
    retained = [resource for resource in resources["StackResourceSummaries"]
                if resource["ResourceStatus"] == "DELETE_SKIPPED"]
    retained_bucket = [resource for resource in retained
                       if resource["LogicalResourceId"] == logical_id
                       and resource.get("PhysicalResourceId") == bucket
                       and resource.get("ResourceType") == "AWS::S3::Bucket"]
    if retained_bucket:
        destroy.empty_bucket(bucket, account)
        destroy.aws("s3api", "delete-bucket", "--bucket", bucket, "--expected-bucket-owner", account)
        retained = [resource for resource in retained if resource not in retained_bucket]
    if retained:
        raise RuntimeError(f"CloudFormation retained resources; inspect and remove them: {retained}")
    print(f"Deleted stack {stack_id} and selected bucket {bucket}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    local_common.target_arguments(parser)
    parser.add_argument("--bucket", required=True, help="A bucket directly owned by the selected stack")
    args = parser.parse_args()
    local_common.prepare_target(args)
    stack_id, logical_id = find_target(args.stack, args.bucket)
    destroy.aws("s3api", "head-bucket", "--bucket", args.bucket,
                "--expected-bucket-owner", args.account)
    location = destroy.aws("s3api", "get-bucket-location", "--bucket", args.bucket,
                           "--expected-bucket-owner", args.account).get("LocationConstraint")
    bucket_region = "us-east-1" if location is None else "eu-west-1" if location == "EU" else location
    if bucket_region != args.region:
        raise ValueError(f"Bucket is in {bucket_region}, not {args.region}; no resources were deleted")
    print(f"WARNING: deleting stack {stack_id} and ALL contents of bucket {args.bucket}. "
          "Other stack resources and data will also be deleted. This cannot be undone.", flush=True)
    local_common.confirm(f"{args.account}/{args.region}/{args.stack}/{args.bucket}/DELETE")
    if find_target(args.stack, args.bucket) != (stack_id, logical_id):
        raise ValueError("Stack or bucket ownership changed after confirmation; no resources were deleted")
    delete_target(stack_id, args.bucket, logical_id, args.account)


if __name__ == "__main__":
    main()
