"""Run against an isolated gateway and database with a disposable administrator."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import json
import os
from urllib.error import HTTPError
from urllib.request import HTTPCookieProcessor, Request, build_opener
from uuid import uuid4


class Client:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.cookies = CookieJar()
        self.http = build_opener(HTTPCookieProcessor(self.cookies))

    def call(self, route, method="GET", body=None, expected=200, headers=None):
        request = Request(self.base + route,
                          None if body is None else json.dumps(body).encode("utf-8"),
                          {"Content-Type": "application/json", **(headers or {})}, method=method)
        try:
            response = self.http.open(request, timeout=15)
        except HTTPError as error:
            response = error
        with response:
            payload = response.read()
            data = json.loads(payload) if payload else None
            if expected is not None:
                assert response.code == expected, (method, route, response.code, data)
                return data.get("data", data) if data else None
            return response.code

    def token(self):
        data = self.call("/api/mall/auth/csrf")
        return {data["headerName"]: data["token"]}

    def register(self, credentials):
        self.call("/api/mall/auth/register", "POST", credentials, 201, self.token())

    def login(self, credentials):
        return self.call("/api/mall/auth/login", "POST", credentials, 200, self.token())

    def cookie_header(self):
        cookie = next(cookie for cookie in self.cookies if cookie.name == "MALL_SESSION")
        return {"Cookie": f"{cookie.name}={cookie.value}"}


def verify(base, admin_credentials, timeout_base):
    cart, selection, preview = "/api/mall/cart/items", "/api/mall/cart/selection", "/api/mall/checkout/preview"
    root = "/api/admin/products"
    guest, a, b, admin = (Client(base) for _ in range(4))
    assert guest.call(cart, expected=401)["code"] == "UNAUTHORIZED"
    assert guest.call("/internal/trade/products", "POST", [1], 404)
    assert admin.login(admin_credentials)["roleCode"] == "ADMIN"
    admin_csrf = admin.token()
    category = admin.call("/api/admin/product-categories")["items"][0]
    credentials = [{"username": "qa_cart_" + uuid4().hex[:12], "password": uuid4().hex} for _ in range(2)]
    for client, identity in zip((a, b), credentials):
        client.register(identity)
        assert client.login(identity)["roleCode"] == "CUSTOMER"
    atk, btk = a.token(), b.token()
    marker = "QA-CART-" + uuid4().hex
    templates = [
        {"code": f"{marker}-{index}", "name": f"{marker}-{index}", "categoryId": category["id"],
         "price": price, "stock": 10, "imageUrl": "/products/noise-cancelling-earbuds.png"}
        for index, price in enumerate(("19.90", "7.20", "4.00", "8.00"))
    ]
    products = []
    for template in templates:
        product = admin.call(root, "POST", template, 201, admin_csrf)
        products.append(admin.call(f"{root}/{product['id']}/status", "PUT",
                                   {"active": True, "version": product["version"]}, headers=admin_csrf))
    p1, p2, p3, p4 = [p["id"] for p in products]
    line = lambda pid: f"{cart}/{pid}"

    def view(body, headers=atk, expected=200):
        return a.call(preview, "POST", body, expected, headers)

    amounts = view({"mode": "BUY_NOW", "productId": p1, "quantity": 3, "price": "0.01", "userId": "ignored"})
    assert (amounts["subtotal"], amounts["freight"], amounts["payable"]) == ("59.70", "0.00", "59.70")
    assert amounts["blockers"] == ["ADDRESS_REQUIRED"] and not amounts["canSubmit"]
    assert a.call(cart)["total"] == 0
    assert view({"mode": 0}, expected=400)["code"] == "INVALID_INPUT"
    assert a.call(line(p1), "PUT", {"quantity": 2}, 403)["code"] == "INVALID_CSRF_TOKEN"
    assert a.call(line(p1), "PUT", {"quantity": 100}, 400, atk)["code"] == "INVALID_INPUT"
    original = a.call(line(p1), "PUT", {"quantity": 2}, headers=atk)
    body = {"id": original["id"], "version": original["version"], "quantity": 3}
    headers = {**atk, **a.cookie_header()}

    def race(pid, payload):
        def write(_):
            return Client(base).call(line(pid), "PUT", payload, None, headers)
        with ThreadPoolExecutor(max_workers=2) as workers:
            assert sorted(workers.map(write, range(2))) == [200, 409]

    race(p1, body)
    assert a.call(line(p1), "PUT", body, 409, atk)["code"] == "VERSION_CONFLICT"
    assert a.call(line(p1))["quantity"] == 3
    race(p2, {"quantity": 1})
    for pid in (p3, p4):
        a.call(line(pid), "PUT", {"quantity": 1}, headers=atk)
    page = a.call(cart + "?size=1&page=2")
    assert page["total"] == 4 and len(page["items"]) == 1
    assert page["summary"] == {"totalQuantity": 6, "selectedQuantity": 6,
                               "purchasableSelectedQuantity": 6, "selectedSubtotal": "78.90"}

    assert b.call(line(p1), expected=404)["code"] == "CART_ITEM_NOT_FOUND"
    assert b.call(f"{cart}/{original['id']}?version=1", "DELETE", None, 404, btk)["code"] == "CART_ITEM_NOT_FOUND"
    assert b.call(selection, "PATCH", {"scope":"ITEM", "id":original["id"], "version":1, "selected":False},
                  404, btk)["code"] == "CART_ITEM_NOT_FOUND"
    b.call(line(p1), "PUT", {"quantity":1}, headers=btk)
    assert b.call(line(p1))["quantity"] == 1 and a.call(line(p1))["quantity"] == 3

    address_body = {"name":"QA", "phone":"123", "region":"Test", "street":"Test"}
    b_address = b.call("/api/mall/addresses", "POST", address_body, 201, btk)
    address = a.call("/api/mall/addresses", "POST", address_body, 201, atk)
    assert view({"mode":"CART", "addressId":b_address["id"]}, expected=404)["code"] == "ADDRESS_NOT_FOUND"
    valid_cart = view({"mode":"CART"})
    assert valid_cart["address"]["id"] == address["id"]
    assert valid_cart["canSubmit"] and valid_cart["payable"] == "78.90"
    a.call(selection, "PATCH", {"scope":"ALL","selected":False}, 204, atk)
    assert view({"mode":"CART"})["blockers"] == ["EMPTY_SELECTION"]
    refreshed = a.call(line(p1))
    a.call(selection, "PATCH", {"scope":"ITEM","selected":True,"id":refreshed["id"],"version":refreshed["version"]}, 204, atk)
    assert [x["productId"] for x in view({"mode":"CART"})["items"]] == [p1]
    a.call(selection, "PATCH", {"scope":"ALL","selected":True}, 204, atk)
    assert len(view({"mode":"CART"})["items"]) == 4

    def set_stock(item, count):
        return admin.call(f"{root}/{item['id']}/stock", "PUT", {"stock":count,"version":item["version"]}, headers=admin_csrf)
    set_stock(products[1], 0)
    shortened = set_stock(products[0], 2)
    down = [admin.call(f"{root}/{x['id']}/status", "PUT", {"active":False,"version":x["version"]}, headers=admin_csrf)
            for x in products[2:]]
    admin.call(f"{root}/{p4}?version={down[1]['version']}", "DELETE", expected=204, headers=admin_csrf)
    invalid = view({"mode":"CART"})
    assert invalid["blockers"] == ["ITEMS_UNAVAILABLE"] and invalid["subtotal"] == "0.00"
    assert {x["productId"]:x["unavailableReason"] for x in invalid["items"]} == {
        p1:"INSUFFICIENT_STOCK", p2:"SOLD_OUT", p3:"PRODUCT_OFF_SHELF", p4:"PRODUCT_DELETED"}
    assert invalid == view({"mode":"CART"})
    assert a.call(cart)["summary"]["selectedQuantity"] == 6
    first = a.call(line(p1))
    assert a.call(line(p1), "PUT", {"id":first["id"],"version":first["version"],"quantity":3}, 409, atk)["code"] == "INSUFFICIENT_STOCK"
    a.call(line(p1), "PUT", {"id":first["id"],"version":first["version"],"quantity":2}, headers=atk)
    new_price = {k:v for k,v in templates[0].items() if k not in ("code","stock")}
    new_price.update(price="20.10", version=shortened["version"])
    admin.call(f"{root}/{p1}", "PUT", new_price, headers=admin_csrf)
    buy = view({"mode":"BUY_NOW","productId":p1,"quantity":2,"addressId":address["id"]})
    assert buy["canSubmit"] and buy["payable"] == "40.20"
    assert a.call(cart)["summary"]["selectedSubtotal"] == "40.20"
    tomb = a.call(line(p4))
    a.call(f"{cart}/{tomb['id']}?version={tomb['version']}", "DELETE", expected=204, headers=atk)
    assert a.call(line(p4), expected=404)["code"] == "CART_ITEM_NOT_FOUND"

    if timeout_base:
        failing = Client(timeout_base)
        unavailable = failing.call(cart, expected=504, headers=a.cookie_header())
        assert unavailable["code"] == "DEPENDENCY_TIMEOUT"
        saved = a.call(cart)
        first = a.call(line(p1))
        attempted = {"id":first["id"],"version":first["version"],"quantity":1}
        assert failing.call(line(p1), "PUT", attempted, 504, {**a.cookie_header(), **atk})["code"] == "DEPENDENCY_TIMEOUT"
        assert a.call(cart) == saved
    a.call(selection, "PATCH", {"scope":"ALL","selected":False}, 204, atk)
    a.call(selection, "PATCH", {"scope":"ALL","selected":True}, 204, atk)
    assert [item["productId"] for item in a.call(cart)["items"] if item["selected"]] == [p1]
    snapshot = a.call(cart)
    old_cookie = a.cookie_header()
    a.call("/api/mall/auth/logout", "POST", headers=atk)
    assert Client(base).call(cart, expected=401, headers=old_cookie)["code"] == "UNAUTHORIZED"
    a.login(credentials[0])
    assert a.call(cart) == snapshot
    assert admin.call(f"{root}/{p1}")["stock"] == 2
    print("Trade gateway: account isolation, retries/races, pagination, selection, precision, repricing, stock, "
          "invalid rows, address ownership, logout recovery and both previews passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    parser.add_argument("--timeout-base")
    args = parser.parse_args()
    verify(args.base, {"username":os.environ["TRADE_QA_ADMIN_USER"],
                       "password":os.environ["TRADE_QA_ADMIN_PASSWORD"]}, args.timeout_base)
