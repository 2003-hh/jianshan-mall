"""Verify the course-debug deployment against a disposable demo database."""
import argparse
from http.cookiejar import CookieJar
import json
import os
from pathlib import Path
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import HTTPCookieProcessor, Request, build_opener
from uuid import uuid4


class Client:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.http = build_opener(HTTPCookieProcessor(CookieJar()))

    def call(self, path, method="GET", body=None, status=200, headers=None):
        request = Request(
            self.base + path,
            json.dumps(body, ensure_ascii=False).encode("utf-8") if body is not None else None,
            {"Content-Type": "application/json", **(headers or {})},
            method=method,
        )
        try:
            response = self.http.open(request, timeout=65)
        except HTTPError as error:
            response = error
        with response:
            result = json.load(response)
            assert response.code == status, (method, path, response.code, result)
            return result


def validate(args):
    client = Client(args.base)
    expected = set(Path(__file__).with_name("routes.txt").read_text(encoding="utf-8").splitlines())
    spec = client.call("/v3/api-docs")
    actual = {f"{method.upper()} {path}" for path, methods in spec["paths"].items()
              if path.startswith("/api/") for method in methods}
    assert actual == expected, (expected - actual, actual - expected)
    client.call("/api/auth/login", "POST", {}, status=404)
    client.call("/api/auth/logout", "POST", {}, status=404)
    demo = "SO20260602103000009-a1000009"
    delegate = {"X-Agent-Service-Token": args.token, "X-Agent-User-Id": "U1001"}
    client.call(f"/api/orders/{demo}", status=401)
    client.call(f"/api/orders/{demo}", headers={**delegate, "X-Agent-User-Id": "U1002"}, status=403)
    assert client.call(f"/api/orders/{demo}", headers=delegate)["data"]["orderNo"] == demo
    assert client.call(f"/api/after-sale/requests?orderNo={demo}", headers=delegate)["success"]
    product = client.call("/api/products?keyword=" + quote("耳机"))["data"][0]
    assert client.call("/api/products/" + str(product["id"]))["success"]
    assert client.call("/api/course-debug/users/U1001/order-context")["success"]
    user_id = "QA-" + uuid4().hex[:10]
    created = client.call("/api/users/demo", "POST", {
        "userId": user_id, "nickname": "首版验收", "memberLevel": "normal",
        "riskLevel": "low", "preferredCategories": "耳机", "invoiceRequired": True,
    })["data"]
    assert created["profile"]["userId"] == user_id
    assert created["preferences"]["preferredCategories"] == "耳机"
    assert client.call(f"/api/course-debug/users/{user_id}/order-context")["success"]
    print("Six course routes, removed legacy auth routes, demo user and Agent ownership all passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://127.0.0.1:8081")
    parser.add_argument("--token", default=os.environ.get("AGENT_SERVICE_AUTH_TOKEN", ""))
    validate(parser.parse_args())
