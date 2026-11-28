import argparse
import os
import unittest
from unittest.mock import call, patch

import destroy
import local_common
import local_deploy
import local_destroy


ACCOUNT = "123456789012"
STACK_ID = "arn:aws:cloudformation:us-east-1:123456789012:stack/Demo/id"
BUCKET = {"LogicalResourceId": "Uploads", "PhysicalResourceId": "demo-bucket",
          "ResourceType": "AWS::S3::Bucket", "ResourceStatus": "CREATE_COMPLETE"}


class LocalScriptsTest(unittest.TestCase):
    def target(self, **kwargs):
        return argparse.Namespace(**({"stack": "Demo", "account": ACCOUNT, "region": "us-east-1",
                                      "profile": None} | kwargs))

    @patch.dict(os.environ, {}, clear=True)
    @patch("destroy.aws", return_value={"Account": ACCOUNT})
    def test_prepare_checks_account_and_sets_region(self, aws):
        local_common.prepare_target(self.target(profile="demo"))
        self.assertEqual(os.environ["AWS_DEFAULT_REGION"], "us-east-1")
        self.assertEqual(os.environ["AWS_PROFILE"], "demo")
        aws.assert_called_once_with("sts", "get-caller-identity")

    @patch("destroy.aws", return_value={"Account": "999999999999"})
    def test_wrong_account_rejected(self, aws):
        with patch.dict(os.environ, {}, clear=True), self.assertRaisesRegex(ValueError, "not 123"):
            local_common.prepare_target(self.target())

    @patch("destroy.aws")
    def test_invalid_targets_rejected_before_aws_call(self, aws):
        for kwargs in ({"stack": "CDKToolkit"}, {"stack": "bad/name"},
                       {"account": "123"}, {"region": "bad region"}):
            with self.subTest(kwargs=kwargs), self.assertRaises(ValueError):
                local_common.prepare_target(self.target(**kwargs))
        aws.assert_not_called()

    @patch("builtins.input", return_value="wrong")
    def test_confirmation_required(self, input_mock):
        with self.assertRaisesRegex(ValueError, "Confirmation"):
            local_common.confirm("confirmation")

    @patch("destroy.aws")
    def test_bucket_must_belong_directly_to_selected_stack(self, aws):
        aws.side_effect = [{"Stacks": [{"StackId": STACK_ID}]}, {"StackResourceSummaries": [BUCKET]}]
        self.assertEqual((STACK_ID, "Uploads"), local_destroy.find_target("Demo", "demo-bucket"))
        aws.reset_mock()
        aws.side_effect = [{"Stacks": [{"StackId": STACK_ID}]}, {"StackResourceSummaries": [BUCKET]}]
        with self.assertRaisesRegex(ValueError, "directly managed"):
            local_destroy.find_target("Demo", "other-bucket")

    @patch("destroy.aws")
    def test_termination_protection_stops_before_deletion(self, aws):
        aws.side_effect = [{"Stacks": [{"StackId": STACK_ID, "EnableTerminationProtection": True}]},
                           {"StackResourceSummaries": [BUCKET]}]
        with self.assertRaisesRegex(ValueError, "termination protection"):
            local_destroy.find_target("Demo", "demo-bucket")
        self.assertEqual(2, aws.call_count)

    @patch("destroy.empty_bucket")
    @patch("destroy.aws")
    def test_stack_owns_bucket_and_cloudformation_deletes_it(self, aws, empty):
        aws.side_effect = [{}, {}, {"StackResourceSummaries": []}]
        local_destroy.delete_target(STACK_ID, "demo-bucket", "Uploads", ACCOUNT)
        empty.assert_called_once_with("demo-bucket", ACCOUNT)
        self.assertEqual([call("cloudformation", "delete-stack", "--stack-name", STACK_ID),
                          call("cloudformation", "wait", "stack-delete-complete", "--stack-name", STACK_ID),
                          call("cloudformation", "list-stack-resources", "--stack-name", STACK_ID)],
                         aws.call_args_list)

    @patch("destroy.empty_bucket")
    @patch("destroy.aws")
    def test_retained_selected_bucket_is_deleted_but_other_retained_resources_fail(self, aws, empty):
        retained = dict(BUCKET, ResourceStatus="DELETE_SKIPPED")
        other = {"LogicalResourceId": "Other", "ResourceStatus": "DELETE_SKIPPED"}
        aws.side_effect = [{}, {}, {"StackResourceSummaries": [retained, other]}, {}]
        with self.assertRaisesRegex(RuntimeError, "Other"):
            local_destroy.delete_target(STACK_ID, "demo-bucket", "Uploads", ACCOUNT)
        self.assertEqual(2, empty.call_count)
        aws.assert_called_with("s3api", "delete-bucket", "--bucket", "demo-bucket",
                               "--expected-bucket-owner", ACCOUNT)

    @patch("local_destroy.delete_target")
    @patch("local_common.confirm")
    @patch("local_destroy.find_target", return_value=(STACK_ID, "Uploads"))
    @patch("local_common.prepare_target")
    @patch("destroy.aws", side_effect=[{}, {"LocationConstraint": "us-west-2"}])
    def test_wrong_bucket_region_never_confirms_or_deletes(self, aws, prepare, find, confirm, delete):
        args = ["local_destroy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--bucket", "demo-bucket"]
        with patch("sys.argv", args), self.assertRaisesRegex(ValueError, "not us-east-1"):
            local_destroy.main()
        confirm.assert_not_called()
        delete.assert_not_called()

    @patch("local_destroy.delete_target")
    @patch("local_common.confirm")
    @patch("local_destroy.find_target", return_value=(STACK_ID, "Uploads"))
    @patch("local_common.prepare_target")
    @patch("destroy.aws", side_effect=[{}, {"LocationConstraint": None}])
    def test_destroy_validates_and_confirms_before_deleting(self, aws, prepare, find, confirm, delete):
        args = ["local_destroy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--bucket", "demo-bucket"]
        with patch("sys.argv", args):
            local_destroy.main()
        self.assertEqual(2, find.call_count)
        confirm.assert_called_once_with(f"{ACCOUNT}/us-east-1/Demo/demo-bucket/DELETE")
        delete.assert_called_once_with(STACK_ID, "demo-bucket", "Uploads", ACCOUNT)

    @patch("local_destroy.delete_target")
    @patch("local_common.confirm", side_effect=ValueError("Confirmation did not match"))
    @patch("local_destroy.find_target", return_value=(STACK_ID, "Uploads"))
    @patch("local_common.prepare_target")
    @patch("destroy.aws", side_effect=[{}, {"LocationConstraint": None}])
    def test_wrong_confirmation_does_not_delete(self, aws, prepare, find, confirm, delete):
        args = ["local_destroy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--bucket", "demo-bucket"]
        with patch("sys.argv", args), self.assertRaisesRegex(ValueError, "Confirmation"):
            local_destroy.main()
        delete.assert_not_called()

    @patch("local_destroy.delete_target")
    @patch("local_common.confirm")
    @patch("local_destroy.find_target", side_effect=[(STACK_ID, "Uploads"), ("different-stack-id", "Uploads")])
    @patch("local_common.prepare_target")
    @patch("destroy.aws", side_effect=[{}, {"LocationConstraint": None}])
    def test_changed_stack_after_confirmation_does_not_delete(self, aws, prepare, find, confirm, delete):
        args = ["local_destroy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--bucket", "demo-bucket"]
        with patch("sys.argv", args), self.assertRaisesRegex(ValueError, "ownership changed"):
            local_destroy.main()
        delete.assert_not_called()

    @patch("local_common.run")
    @patch("local_common.confirm")
    @patch("local_common.prepare_target")
    def test_deploy_builds_diffs_confirms_then_deploys(self, prepare, confirm, run):
        order = []
        run.side_effect = lambda *args: order.append(args)
        confirm.side_effect = lambda value: order.append(("confirm", value))
        args = ["local_deploy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--auth-mode", "none"]
        with patch("sys.argv", args):
            local_deploy.main()
        self.assertEqual(order[0], ("mvn", "verify"))
        self.assertEqual(order[1][:4], ("npx", "--no-install", "cdk", "diff"))
        self.assertEqual(order[2], ("confirm", f"{ACCOUNT}/us-east-1/Demo/DEPLOY"))
        self.assertEqual(order[3][:4], ("npx", "--no-install", "cdk", "deploy"))
        self.assertIn("stackName=Demo", order[3])
        self.assertIn("authMode=none", order[3])

    @patch("local_common.prepare_target")
    def test_existing_mode_requires_all_auth_arguments(self, prepare):
        args = ["local_deploy.py", "--stack", "Demo", "--account", ACCOUNT,
                "--region", "us-east-1", "--auth-mode", "existing"]
        with patch("sys.argv", args), self.assertRaises(SystemExit):
            local_deploy.main()
        prepare.assert_not_called()


if __name__ == "__main__":
    unittest.main()
