"""Isolated database/gateway smoke test. Real Alipay execution must stay disabled."""
import json
import os
import re
from time import monotonic
from uuid import uuid4

from websocket import create_connection

from verify_fulfillment import poll, sql
from verify_trade import Client

MALL = "/api/mall/support"
ADMIN = "/api/admin/support"
ORDERS = "/api/mall/orders"
SALES = "/api/admin/after-sales"


def register(base, admin=False):
    client = Client(base)
    account = {"username": "qa_support_" + uuid4().hex[:10], "password": uuid4().hex}
    client.register(account)
    if admin:
        sql(f"UPDATE user_account SET role_id=1 WHERE username='{account['username']}'")
    assert client.login(account)["roleCode"] == ("ADMIN" if admin else "CUSTOMER")
    user = sql(f"SELECT user_id FROM user_account WHERE username='{account['username']}'")
    assert re.fullmatch(r"[A-Za-z0-9-]+", user)
    return client, client.token(), user


def listen(base, account, path):
    cookie = account[0].cookie_header()["Cookie"]
    return create_connection(base.replace("http://", "ws://") + path, cookie=cookie,
                             origin="http://127.0.0.1:5175" if path.startswith(ADMIN) else "http://127.0.0.1:5174",
                             timeout=5)


def event(socket, kind, conversation=None):
    deadline = monotonic() + 5
    while monotonic() < deadline:
        data = json.loads(socket.recv())
        if data["type"] == kind and (conversation is None or conversation == data.get("conversationId")):
            return data
    raise AssertionError("Expected WebSocket event was not delivered")


def write(account, path, body=None, status=200, method="POST", **headers):
    client, csrf, _ = account
    return client.call(path, method, body, status, {**csrf, **headers})


def refund_order(user):
    name = "QA-REFUND-" + uuid4().hex
    sql("INSERT INTO order_header(order_no,user_id,status,payment_status,source,created_at,paid_at,total_amount) "
        f"VALUES ('{name}','{user}','PAID_PENDING_SHIPMENT','PAID','BUY_NOW',UTC_TIMESTAMP(),UTC_TIMESTAMP(),59.70)")
    sql("INSERT INTO payment_transaction(order_id,payment_no,channel,channel_trade_no,amount,currency,status,created_at,updated_at) "
        f"SELECT id,'PAY-{name}','ALIPAY_SANDBOX','TRADE-{name}',59.70,'CNY','SUCCEEDED',UTC_TIMESTAMP(),UTC_TIMESTAMP() "
        f"FROM order_header WHERE order_no='{name}'")
    return name


def verify(base):
    seats = [register(base, True) for _ in range(2)]
    buyers = [register(base) for _ in range(8)]
    assert Client(base).call(MALL + "/conversations", "POST", expected=401)
    assert buyers[0][0].call(ADMIN + "/queue", expected=403)
    sockets = [listen(base, account, ADMIN + "/ws") for account in seats]
    buyer_socket = listen(base, buyers[0], MALL + "/ws")
    try:
        for seat in seats:
            write(seat, ADMIN + "/seats/me/availability", {"availability": "ONLINE"}, method="PUT")
            poll(lambda: seat[0].call(ADMIN + "/seats"), lambda rows: any(
                row["adminUserId"] == seat[2] and row["availability"] == "ONLINE" for row in rows))

        paths = []
        for n, buyer in enumerate(buyers):
            row = write(buyer, MALL + "/conversations")
            assert row["status"] == "ENDED"
            path = "/conversations/" + str(row["id"])
            paths.append(path)
            body = {"clientMessageId": "initial", "body": f"Question {n}"}
            assert write(buyer, MALL + path + "/messages", body)["seq"] == 1
        first_id = int(paths[0].rsplit("/", 1)[1])
        assert event(buyer_socket, "MESSAGE_CREATED", first_id)["seq"] == 1
        first_seat = buyers[0][0].call(MALL + paths[0])["ownerId"]
        other_seat, owner = sorted(seats, key=lambda account: account[2] == first_seat)
        assert owner[2] == first_seat
        first = owner[0].call(ADMIN + paths[0])
        full = write(owner, ADMIN + paths[0] + "/transfers",
                     {"targetSeatId": other_seat[2], "note": "Target is full", "version": first["version"]})
        assert write(other_seat, ADMIN + f"/transfers/{full['id']}/accept",
                     status=409)["code"] == "SEAT_CAPACITY_CONFLICT"
        assert owner[0].call(ADMIN + "/transfers") == []
        assert buyers[0][0].call(MALL + paths[0])["ownerId"] == first_seat

        third = buyers[4][0].call(MALL + paths[4] + "/queue-status")
        assert (third["position"], third["peopleAhead"], third["waitingCount"], third["servingSeatCount"]) == (3, 2, 6, 2)
        write(owner, ADMIN + paths[0] + "/end")
        assert buyers[2][0].call(MALL + paths[2])["ownerId"] == owner[2]
        assert buyers[4][0].call(MALL + paths[4] + "/queue-status")["position"] == 2
        write(buyers[3], MALL + paths[3] + "/cancel")
        assert buyers[4][0].call(MALL + paths[4] + "/queue-status")["position"] == 1
        for n in range(4, 8):
            write(buyers[n], MALL + paths[n] + "/cancel")
        write(other_seat, ADMIN + paths[1] + "/end")

        path = paths[2]
        buyer = buyers[2]
        conversation = owner[0].call(ADMIN + path)
        draft = {"targetSeatId": other_seat[2], "note": "Internal handover", "version": conversation["version"]}
        invitation = write(owner, ADMIN + path + "/transfers", draft)
        transfer = ADMIN + "/transfers/" + str(invitation["id"])
        assert write(owner, transfer + "/accept", status=403)
        assert write(other_seat, transfer + "/reject")["status"] == "REJECTED"
        assert buyer[0].call(MALL + path)["ownerId"] == owner[2]
        invitation = write(owner, ADMIN + path + "/transfers", draft)
        transfer = ADMIN + "/transfers/" + str(invitation["id"])
        card_number = refund_order(buyer[2])
        message = {"clientMessageId": "during-transfer", "body": "still waiting for the reply", "orderNo": card_number}
        assert write(buyer, MALL + path + "/messages", message)["seq"] == 2
        assert write(buyer, MALL + path + "/messages", message)["seq"] == 2
        assert write(other_seat, transfer + "/accept")["status"] == "ACCEPTED"
        assert write(other_seat, transfer + "/accept")["status"] == "ACCEPTED"
        assert write(owner, ADMIN + path + "/messages", {"clientMessageId": "stale", "body": "stale"},
                     status=409)["code"] == "SUPPORT_OWNER_CHANGED"
        assert buyers[0][0].call(MALL + path + "/messages", expected=404)
        history = other_seat[0].call(ADMIN + path + "/messages?afterSeq=1")["items"]
        assert [m["seq"] for m in history] == [2, 3]
        assert history[0]["orderCard"]["orderNo"] == card_number
        assert all("Internal handover" not in m["body"] for m in history)
        assert write(other_seat, ADMIN + path + "/messages", {"clientMessageId": "reply", "body": "answered"})["seq"] == 4
        assert not other_seat[0].call(ADMIN + path)["needsReply"]

        multi = listen(base, other_seat, ADMIN + "/ws")
        assigned_socket = sockets[seats.index(other_seat)]
        assigned_socket.close()
        assert buyer[0].call(MALL + path)["ownerId"] == other_seat[2]
        write(owner, ADMIN + "/seats/me/availability", {"availability": "AWAY"}, method="PUT")
        multi.close()
        poll(lambda: buyer[0].call(MALL + path + "/queue-status"), lambda v: v["status"] == "WAITING")
        print("Support smoke passed: WebSocket, 2 seats/8 buyers, FIFO, deduplication, transfer, and offline requeue.")
    finally:
        buyer_socket.close()
        for socket in sockets:
            socket.close()

    buyer = buyers[0]
    owner = seats[0]
    number = refund_order(buyer[2])
    route = ORDERS + "/" + number + "/after-sales"
    shipping = "/api/admin/orders/" + number + "/shipment"
    assert buyer[0].call(ORDERS + "/" + number)["canRequestRefund"]
    headers = {"Idempotency-Key": "request-one"}
    application = write(buyer, route, {"reason": "First reason", "amount": "0.01"}, **headers)
    assert application["amount"] == "59.70" and application["status"] == "PENDING_REVIEW"
    assert write(buyer, route, {"reason": "First reason"}, **headers)["requestId"] == application["requestId"]
    assert write(buyer, route, {"reason": "Wrong reason"}, status=409, **headers)["code"] == "IDEMPOTENCY_CONFLICT"
    assert buyers[1][0].call("/api/mall/after-sales/" + application["requestId"], expected=404)
    assert write(owner, shipping, {"carrierCode": "SF"}, status=409)["code"] == "FULFILLMENT_BLOCKED"
    review = SALES + "/" + application["requestId"] + "/review"
    assert write(owner, review, {"decision": "REJECT", "note": "Please add details"})["status"] == "REJECTED"
    assert buyer[0].call(ORDERS + "/" + number)["canRequestRefund"]
    application = write(buyer, route, {"reason": "More details"}, **{"Idempotency-Key": "request-two"})
    review = SALES + "/" + application["requestId"] + "/review"
    approved = write(owner, review, {"decision": "APPROVE"})
    assert approved["status"] == "REFUNDING" and approved["refundNo"]
    assert write(owner, review, {"decision": "APPROVE"})["refundNo"] == approved["refundNo"]
    assert owner[0].call(SALES + "?status=REFUNDING")["total"] == 1
    assert write(owner, shipping, {"carrierCode": "STO"}, status=409)["code"] == "FULFILLMENT_BLOCKED"
    second = refund_order(buyer[2])
    assert write(owner, "/api/admin/orders/" + second + "/shipment", {"carrierCode": "STO"})
    assert write(buyer, ORDERS + "/" + second + "/after-sales", {"reason": "Already shipped"}, status=409,
                 **{"Idempotency-Key": "request-three"})["code"] == "REFUND_STATE_CONFLICT"
    print("Refund smoke passed: verified amount, duplicate request/review, access, and shipping/refund exclusion.")


if __name__ == "__main__":
    verify(os.environ.get("FULFILLMENT_QA_URL", "http://127.0.0.1:18181"))

