import os
import unittest
from unittest.mock import call, patch

import destroy


class DestroyTest(unittest.TestCase):
    @patch.dict(os.environ, {"SCOPE": "application-only", "ACCOUNT_ID": "123456789012"})
    @patch("destroy.delete_bootstrap")
    @patch("destroy.delete_stack")
    def test_application_only(self, delete_stack, delete_bootstrap):
        destroy.main()
        delete_stack.assert_called_once_with("JavaLambdaDemo", check_retained=True)
        delete_bootstrap.assert_not_called()

    @patch.dict(os.environ, {"SCOPE": "application-and-bootstrap", "ACCOUNT_ID": "123456789012"})
    @patch("destroy.delete_bootstrap")
    @patch("destroy.delete_stack")
    @patch("destroy.bootstrap_resources")
    def test_preflight_failure_does_not_delete_application(self, resources, delete_stack, delete_bootstrap):
        resources.side_effect = RuntimeError("access denied")
        with self.assertRaisesRegex(RuntimeError, "access denied"):
            destroy.main()
        delete_stack.assert_not_called()
        delete_bootstrap.assert_not_called()

    @patch.dict(os.environ, {"SCOPE": "application-and-bootstrap", "ACCOUNT_ID": "123456789012"})
    @patch("destroy.delete_bootstrap")
    @patch("destroy.delete_stack")
    @patch("destroy.bootstrap_resources")
    def test_application_failure_stops_bootstrap_cleanup(self, resources, delete_stack, delete_bootstrap):
        delete_stack.side_effect = RuntimeError("stack deletion failed")
        with self.assertRaisesRegex(RuntimeError, "stack deletion failed"):
            destroy.main()
        delete_bootstrap.assert_not_called()

    @patch.dict(os.environ, {"SCOPE": "application-and-bootstrap", "ACCOUNT_ID": "123456789012"})
    @patch("destroy.delete_bootstrap")
    @patch("destroy.delete_stack")
    @patch("destroy.bootstrap_resources")
    def test_bootstrap_cleanup_follows_application_deletion(self, resources, delete_stack, delete_bootstrap):
        order = []
        resources.side_effect = lambda: order.append("preflight")
        delete_stack.side_effect = lambda *args, **kwargs: order.append("application")
        delete_bootstrap.side_effect = lambda account: order.append("bootstrap")
        destroy.main()
        self.assertEqual(order, ["preflight", "application", "bootstrap"])
        delete_bootstrap.assert_called_once_with("123456789012")

    @patch("destroy.aws")
    def test_delete_versions_markers_and_multipart_uploads(self, aws):
        aws.side_effect = [
            {"Versions": [{"Key": "a", "VersionId": "v1"}],
             "DeleteMarkers": [{"Key": "a", "VersionId": "v2"}]},
            {},
            {},
            {"Uploads": [{"Key": "b", "UploadId": "u1"}]},
            {},
            {},
        ]
        destroy.empty_bucket("bucket", "123456789012")
        self.assertIn('"VersionId": "v1"', aws.call_args_list[1].args[-1])
        self.assertIn('"VersionId": "v2"', aws.call_args_list[1].args[-1])
        self.assertEqual(aws.call_args_list[4], call(
            "s3api", "abort-multipart-upload", "--bucket", "bucket",
            "--expected-bucket-owner", "123456789012", "--key", "b", "--upload-id", "u1"))

    @patch("destroy.aws")
    def test_object_deletion_errors_stop_cleanup(self, aws):
        aws.side_effect = [
            {"Versions": [{"Key": "a", "VersionId": "v1"}]},
            {"Errors": [{"Code": "AccessDenied", "Key": "a"}]},
        ]
        with self.assertRaisesRegex(RuntimeError, "AccessDenied"):
            destroy.empty_bucket("bucket", "123456789012")
        self.assertEqual(aws.call_count, 2)

    @patch("destroy.delete_stack")
    @patch("destroy.empty_bucket")
    @patch("destroy.bootstrap_resources", return_value=("bucket", "repo"))
    @patch("destroy.aws")
    def test_retry_after_bucket_and_repository_already_removed(self, aws, resources, empty, delete_stack):
        empty.side_effect = destroy.AwsCommandError("(NoSuchBucket)")
        aws.side_effect = destroy.AwsCommandError("(RepositoryNotFoundException)")
        destroy.delete_bootstrap("123456789012")
        delete_stack.assert_called_once_with("CDKToolkit")

    @patch("destroy.delete_stack")
    @patch("destroy.empty_bucket")
    @patch("destroy.bootstrap_resources", return_value=("bucket", "repo"))
    def test_access_denied_does_not_delete_bootstrap_stack(self, resources, empty, delete_stack):
        empty.side_effect = RuntimeError("AccessDenied")
        with self.assertRaisesRegex(RuntimeError, "AccessDenied"):
            destroy.delete_bootstrap("123456789012")
        delete_stack.assert_not_called()

    @patch("destroy.aws")
    def test_retained_resources_fail_after_stack_deletion(self, aws):
        aws.side_effect = [
            {"Stacks": [{"StackId": "stack-id"}]},
            {},
            {},
            {"StackResourceSummaries": [
                {"LogicalResourceId": "Bucket", "ResourceStatus": "DELETE_SKIPPED"}
            ]},
        ]
        with self.assertRaisesRegex(RuntimeError, "Bucket"):
            destroy.delete_stack("JavaLambdaDemo", check_retained=True)

    @patch("destroy.aws")
    def test_absent_application_stack_allows_retry(self, aws):
        aws.side_effect = destroy.AwsCommandError(
            "(ValidationError) Stack with id JavaLambdaDemo does not exist")
        destroy.delete_stack("JavaLambdaDemo", check_retained=True)
        self.assertEqual(aws.call_count, 1)


if __name__ == "__main__":
    unittest.main()
