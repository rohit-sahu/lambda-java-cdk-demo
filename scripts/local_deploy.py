#!/usr/bin/env python3
"""Build, review and deploy the demo stack using local AWS credentials."""

import argparse

import local_common


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    local_common.target_arguments(parser)
    parser.add_argument("--auth-mode", required=True, choices=("new", "existing", "none"))
    parser.add_argument("--auth-issuer")
    parser.add_argument("--auth-audience")
    parser.add_argument("--auth-scope")
    parser.add_argument("--enable-schedule", action="store_true")
    args = parser.parse_args()
    existing_values = (args.auth_issuer, args.auth_audience, args.auth_scope)
    if args.auth_mode == "existing" and not all(existing_values):
        parser.error("--auth-issuer, --auth-audience and --auth-scope are required for existing mode")
    if args.auth_mode != "existing" and any(existing_values):
        parser.error("Existing pool options are only valid with --auth-mode existing")
    local_common.prepare_target(args)
    context = ["-c", f"stackName={args.stack}", "-c", f"authMode={args.auth_mode}"]
    if args.auth_mode == "existing":
        context += ["-c", f"authIssuer={args.auth_issuer}", "-c", f"authAudience={args.auth_audience}",
                    "-c", f"authScope={args.auth_scope}"]
    if args.enable_schedule:
        context += ["-c", "enableSchedule=true"]
    if args.auth_mode == "none":
        print("WARNING: all API Gateway routes will be public.", flush=True)
    print("WARNING: switching away from new authentication deletes the stack-created Cognito pool.", flush=True)
    local_common.run("mvn", "verify")
    local_common.run("npx", "--no-install", "cdk", "diff", args.stack, *context)
    local_common.confirm(f"{args.account}/{args.region}/{args.stack}/DEPLOY")
    local_common.run("npx", "--no-install", "cdk", "deploy", args.stack, *context)


if __name__ == "__main__":
    main()
