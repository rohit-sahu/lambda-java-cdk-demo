"""Shared safeguards for local deployment and destruction."""

import os
from pathlib import Path
import re
import subprocess

import destroy


def target_arguments(parser):
    parser.add_argument("--stack", required=True, help="CloudFormation stack name")
    parser.add_argument("--account", required=True, help="Expected 12-digit AWS account ID")
    parser.add_argument("--region", required=True, help="AWS region")
    parser.add_argument("--profile", help="AWS CLI profile (otherwise use the current credentials)")


def prepare_target(args):
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9-]{0,127}", args.stack) or args.stack.lower() == "cdktoolkit":
        raise ValueError("Invalid stack name or reserved CDKToolkit stack")
    if not re.fullmatch(r"[0-9]{12}", args.account):
        raise ValueError("Account must be a 12-digit AWS account ID")
    if not re.fullmatch(r"[a-z0-9]+(?:-[a-z0-9]+)+", args.region):
        raise ValueError("Invalid AWS region")
    if args.profile:
        os.environ["AWS_PROFILE"] = args.profile
    os.environ["AWS_REGION"] = args.region
    os.environ["AWS_DEFAULT_REGION"] = args.region
    identity = destroy.aws("sts", "get-caller-identity")
    if identity.get("Account") != args.account:
        raise ValueError(f"AWS credentials resolve to account {identity.get('Account')}, not {args.account}")
    print(f"Account: {args.account}; region: {args.region}; stack: {args.stack}", flush=True)


def confirm(text):
    print(f"Type {text} to continue:", flush=True)
    if input().strip() != text:
        raise ValueError("Confirmation did not match; no changes made")


def run(*args):
    print("+ " + " ".join(args), flush=True)
    subprocess.run(args, check=True, cwd=Path(__file__).resolve().parent.parent)
