"""Fulfillment smoke test for a disposable MySQL database and isolated gateway."""
import os
import re
from subprocess import check_output
from time import monotonic, sleep
from uuid import uuid4

from verify_trade import Client


def sql(statement):
    schema = os.environ["FULFILLMENT_QA_DB"]
    assert re.fullmatch(r"Ecommerce_fulfillment_qa_[0-9]+", schema)
    return check_output([os.environ["FULFILLMENT_QA_MYSQL"], "--no-defaults",
                         "--host=" + os.environ["FULFILLMENT_QA_DB_HOST"],
                         "--port=" + os.environ["FULFILLMENT_QA_DB_PORT"],
                         "--user=" + os.environ["MALL_DB_USER"], "--database=" + schema,
                         "--batch", "--skip-column-names", "--execute=" + statement], text=True).strip()


def poll(read, ready):
    deadline = monotonic() + 15
    while monotonic() < deadline:
        value = read()
        if ready(value):
            return value
        sleep(0.3)
    raise AssertionError("Fulfillment task did not reach the expected state")


def verify(base):
    guest, owner, other, admin = (Client(base) for _ in range(4))
    accounts = [{"username": "qa_ship_" + uuid4().hex[:10], "password": uuid4().hex} for _ in range(3)]
    for client, account in zip((owner, other, admin), accounts):
        client.register(account)
    sql(f"UPDATE user_account SET role_id=1 WHERE username='{accounts[2]['username']}'")
    identity = owner.login(accounts[0])
    other.login(accounts[1])
    assert admin.login(accounts[2])["roleCode"] == "ADMIN"
    owner_csrf, admin_csrf = owner.token(), admin.token()
    user_id = sql(f"SELECT user_id FROM user_account WHERE username='{accounts[0]['username']}'")
    assert identity["roleCode"] == "CUSTOMER"
    assert re.fullmatch(r"[A-Za-z0-9-]+", user_id)
    numbers = ["QA-SHIP-" + uuid4().hex for _ in range(3)]
    for number in numbers:
        sql("INSERT INTO order_header(order_no,user_id,status,payment_status,source,created_at,paid_at) "
            f"VALUES ('{number}','{user_id}','PAID_PENDING_SHIPMENT','PAID','BUY_NOW',UTC_TIMESTAMP(),UTC_TIMESTAMP())")
    first, second, blocked = numbers
    sql("INSERT INTO after_sale_request(order_no,request_id,request_type,status) "
        f"VALUES ('{blocked}','QA-{uuid4().hex}','refund','reviewing')")

    def mall(number):
        return f"/api/mall/orders/{number}"

    def ship(number):
        return f"/api/admin/orders/{number}/shipment"

    assert guest.call(ship(first), expected=401)
    assert owner.call(ship(first), expected=403)
    assert admin.call(ship(first), "POST", {"carrierCode": "SF"}, 403)
    assert admin.call(ship(blocked), "POST", {"carrierCode": "SF"}, 409, admin_csrf)["code"] == "FULFILLMENT_BLOCKED"
    empty = owner.call(mall(first) + "/shipment")
    assert empty["events"] == [] and not empty["simulated"]
    assert other.call(mall(first) + "/shipment", expected=404)["code"] == "ORDER_NOT_FOUND"

    created = admin.call(ship(first), "POST", {"carrierCode": "SF"}, headers=admin_csrf)
    replay = admin.call(ship(first), "POST", {"carrierCode": "SF"}, headers=admin_csrf)
    assert created["trackingNo"] == replay["trackingNo"] and len(replay["events"]) == 1
    assert admin.call(ship(first), "POST", {"carrierCode": "STO"}, 409,
                      admin_csrf)["code"] == "SHIPMENT_CARRIER_CONFLICT"
    first_step = admin.call(ship(first) + "/advance", "POST", {"version": created["version"]}, headers=admin_csrf)
    assert first_step["stage"] == "PICKED_UP"
    assert admin.call(ship(first) + "/advance", "POST", {"version": created["version"]}, 409,
                      admin_csrf)["code"] == "SHIPMENT_VERSION_CONFLICT"
    confirmed = owner.call(mall(first) + "/confirm-receipt", "POST", headers=owner_csrf)
    again = owner.call(mall(first) + "/confirm-receipt", "POST", headers=owner_csrf)
    assert confirmed["status"] == "COMPLETED" and confirmed["receiptSource"] == "BUYER"
    assert confirmed["receiptConfirmedAt"] == again["receiptConfirmedAt"]
    assert "signedAt" not in confirmed
    for stage in ("IN_TRANSIT", "OUT_FOR_DELIVERY", "SIGNED"):
        first_step = admin.call(ship(first) + "/advance", "POST", {"version": first_step["version"]}, headers=admin_csrf)
        assert first_step["stage"] == stage
    assert first_step["orderStatus"] == "COMPLETED" and first_step["signedAt"]
    assert "receiptDueAt" not in first_step and first_step["receiptSource"] == "BUYER"

    shipment = admin.call(ship(second), "POST", {"carrierCode": "STO"}, headers=admin_csrf)
    check = ship(second) + "/simulation"
    shipment = admin.call(check, "PATCH", {"autoEnabled": False, "version": shipment["version"]}, headers=admin_csrf)
    assert not shipment["autoEnabled"] and "nextStepAt" not in shipment
    shipment = admin.call(check, "PATCH", {"autoEnabled": True, "version": shipment["version"]}, headers=admin_csrf)
    assert shipment["nextStepAt"]
    sql("UPDATE order_shipment SET next_step_at=UTC_TIMESTAMP(6) "
        f"WHERE tracking_no='{shipment['trackingNo']}'")
    shipment = poll(lambda: admin.call(ship(second)), lambda view: view["stage"] == "PICKED_UP")
    assert shipment["events"][-1]["source"] == "AUTO"
    for stage in ("IN_TRANSIT", "OUT_FOR_DELIVERY", "SIGNED"):
        shipment = admin.call(ship(second) + "/advance", "POST", {"version": shipment["version"]}, headers=admin_csrf)
        assert shipment["stage"] == stage
    assert len(shipment["events"]) == 5 and shipment["signedAt"] and shipment["receiptDueAt"]
    assert shipment["orderStatus"] == "SHIPPED"
    completed = poll(lambda: owner.call(mall(second)), lambda view: view["status"] == "COMPLETED")
    assert completed["receiptSource"] == "SYSTEM"
    assert owner.call("/api/mall/orders?status=COMPLETED")["total"] == 2
    print("Fulfillment gateway smoke passed: permissions, refund guard, duplicate shipment, stale version, "
          "pause/resume, automatic advance, buyer confirmation, scheduled confirmation.")


if __name__ == "__main__":
    verify(os.environ.get("FULFILLMENT_QA_URL", "http://127.0.0.1:18181"))
