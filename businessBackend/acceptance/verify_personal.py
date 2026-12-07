"""Smoke-test consumer sessions and addresses through the development gateway."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import os
from urllib.request import HTTPCookieProcessor, build_opener
from uuid import uuid4

from verify_v1 import Client


BASE = "/api/mall"
ADDRESS = {"name": "Test Recipient", "phone": "+86 0101234", "region": "Test Region", "street": "1 Test Street"}


class MallClient(Client):
    def __init__(self, base):
        self.cookies = CookieJar()
        super().__init__(base)
        self.http = build_opener(HTTPCookieProcessor(self.cookies))

    def mall(self, path, method="GET", body=None, status=200, headers=None):
        return self.call(BASE + path, method, body, status, headers)

    def csrf(self):
        token = self.mall("/auth/csrf")["data"]
        return {token["headerName"]: token["token"]}

    def session_cookie(self):
        return next(cookie for cookie in self.cookies if cookie.name == "MALL_SESSION")


def verify(base, agent_token):
    account = MallClient(base)
    other = MallClient(base)
    username = "qa_" + uuid4().hex[:12]
    credentials = {"username": username, "password": "Demo-pass-2026"}

    account.mall("/auth/me", status=401)
    account.mall("/auth/login", "POST", credentials, status=403)
    before_login = account.csrf()
    initial_cookie = account.session_cookie().value
    registered = account.mall("/auth/register", "POST", {
        **credentials, "username": f" {username} "
    }, status=201, headers=before_login)["data"]
    account.mall("/auth/register", "POST", {
        **credentials, "username": username.upper()
    }, status=409, headers=before_login)
    account.mall("/auth/login", "POST", {**credentials, "password": "wrong"}, status=401, headers=before_login)
    logged_in = account.mall("/auth/login", "POST", credentials, headers=before_login)["data"]
    assert logged_in == registered
    assert logged_in["username"] == username and logged_in["nickname"] == username
    cookie = account.session_cookie()
    assert cookie.value != initial_cookie and cookie.discard and cookie.has_nonstandard_attr("HttpOnly")
    refreshed = Client(base)
    old_cookie = {"Cookie": f"{cookie.name}={cookie.value}"}
    assert refreshed.call(BASE + "/auth/me", headers=old_cookie)["data"] == logged_in
    assert account.mall("/addresses")["data"] == []
    account.mall("/addresses", "POST", ADDRESS, status=403)
    assert account.mall("/addresses", "POST", ADDRESS, status=403, headers=before_login)["code"] == "INVALID_CSRF_TOKEN"
    after_login = account.csrf()

    if agent_token:
        other.mall("/auth/me", status=401, headers={
            "X-Agent-Service-Token": agent_token, "X-Agent-User-Id": logged_in["userId"]
        })
    account.call("/api/orders/SO20260602103000009-a1000009", status=401)

    parallel_headers = {**old_cookie, **after_login}

    def create(index):
        return Client(base).call(BASE + "/addresses", "POST", {**ADDRESS, "street": f"{index} Test Street"},
                                 status=201, headers=parallel_headers)["data"]

    with ThreadPoolExecutor(max_workers=2) as pool:
        first, second = pool.map(create, (1, 2))
    assert first["primary"] != second["primary"]
    third = account.mall("/addresses", "POST", {**ADDRESS, "primary": True}, status=201, headers=after_login)["data"]
    assert third["primary"] is True

    def set_default(address):
        return Client(base).call(BASE + f"/addresses/{address['id']}/default", "PUT", headers=parallel_headers)["data"]

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(set_default, (first, second)))
    saved = account.mall("/addresses")["data"]
    assert sum(address["primary"] for address in saved) == 1
    assert saved[0]["id"] in (first["id"], second["id"])

    target = f"/addresses/{third['id']}"
    assert account.mall(target)["data"]["phone"] == ADDRESS["phone"]
    edited = account.mall(target, "PUT", {**ADDRESS, "street": "  Updated Street  "}, headers=after_login)["data"]
    assert edited["street"] == "Updated Street" and edited["primary"] is False

    second_credentials = {**credentials, "username": username + "_b"}
    other_csrf = other.csrf()
    other.mall("/auth/register", "POST", second_credentials, status=201, headers=other_csrf)
    other.mall("/auth/login", "POST", second_credentials, headers=other_csrf)
    other_csrf = other.csrf()
    for method, path, body in (
        ("GET", target, None), ("PUT", target, ADDRESS), ("DELETE", target, None),
        ("PUT", target + "/default", None),
    ):
        assert other.mall(path, method, body, status=404, headers=other_csrf)["code"] == "ADDRESS_NOT_FOUND"

    account.mall(f"/addresses/{saved[0]['id']}", "DELETE", headers=after_login)
    assert account.mall("/addresses")["data"][0]["id"] == third["id"]
    account.mall("/auth/logout", "POST", headers=after_login)
    assert not any(c.name == "MALL_SESSION" for c in account.cookies)
    refreshed.call(BASE + "/auth/me", status=401, headers=old_cookie)
    account.mall("/auth/login", "POST", credentials, headers=account.csrf())
    assert account.mall("/addresses")["data"][0]["street"] == "Updated Street"
    print("Consumer session, CSRF, ownership, address persistence and concurrent defaults passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="http://127.0.0.1:8081")
    parser.add_argument("--token", default=os.environ.get("AGENT_SERVICE_AUTH_TOKEN"))
    args = parser.parse_args()
    verify(args.base, args.token)
