#!/usr/bin/env python3
"""Smoke-test all API routes, including JWT enforcement when enabled."""

import base64
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


OPENER = urllib.request.build_opener(NoRedirect)


def https_url(value):
    parts = urllib.parse.urlsplit(value)
    if parts.scheme != "https" or not parts.hostname or parts.username or parts.password or parts.fragment:
        raise ValueError("Expected an HTTPS URL without embedded credentials or fragment")
    return value


def call(request):
    try:
        with OPENER.open(request, timeout=30) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()


def access_token(url, client_id, secret, scope):
    encoded_id = urllib.parse.quote_plus(client_id)
    encoded_secret = urllib.parse.quote_plus(secret)
    basic = base64.b64encode(f"{encoded_id}:{encoded_secret}".encode()).decode()
    data = urllib.parse.urlencode({"grant_type": "client_credentials", "scope": scope}).encode()
    status, body = call(urllib.request.Request(https_url(url), data=data, headers={
        "Authorization": f"Basic {basic}", "Content-Type": "application/x-www-form-urlencoded"
    }))
    if status != 200:
        raise RuntimeError(f"Token endpoint rejected client credentials (HTTP {status})")
    token = json.loads(body).get("access_token")
    if not isinstance(token, str) or not token:
        raise RuntimeError("Token endpoint returned no access token")
    return token


def smoke(api, token):
    routes = {
        "/hello?name=Ada": "Hello, Ada!",
        "/spring/hello?name=Ada": "Hello, Ada from Spring Boot!",
        "/spring-service/hello?name=Ada": "Hello, Ada from Spring Boot!",
        "/cloud/hello?name=Ada": "Hello, Ada from Spring Cloud Function!",
    }
    for path, message in routes.items():
        url = https_url(api.rstrip("/") + path)
        if token is not None:
            for header in (None, "Bearer invalid-token"):
                headers = {} if header is None else {"Authorization": header}
                status, _ = call(urllib.request.Request(url, headers=headers))
                if status not in (401, 403):
                    raise RuntimeError(f"{path}: unauthenticated request returned HTTP {status}, expected 401 or 403")
        headers = {} if token is None else {"Authorization": f"Bearer {token}"}
        for attempt in range(6):
            status, body = call(urllib.request.Request(url, headers=headers))
            if status not in (429, 500, 502, 503, 504) or attempt == 5:
                break
            time.sleep(5)
        if status != 200 or json.loads(body) != {"message": message}:
            raise RuntimeError(f"{path}: request failed or returned an unexpected response (HTTP {status})")
        result = "public request accepted" if token is None else "anonymous and invalid tokens rejected; scoped token accepted"
        print(f"{path}: {result}", flush=True)


def main():
    mode = os.environ.get("AUTH_MODE")
    if mode == "none":
        token = None
    elif mode in ("new", "existing"):
        token = access_token(os.environ["AUTH_TOKEN_URL"], os.environ["AUTH_CLIENT_ID"],
                             os.environ["AUTH_CLIENT_SECRET"], os.environ["AUTH_SCOPE"])
    else:
        raise ValueError("AUTH_MODE must be new, existing or none")
    smoke(os.environ["API_URL"], token)


if __name__ == "__main__":
    main()
