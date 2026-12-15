"""Verify expanded after-sales with isolated database and gateway, with real refunds disabled."""
from datetime import datetime
import os

from verify_fulfillment import poll, sql
from verify_support_refunds import ORDERS, SALES, register, refund_order, write

REFUND = "REFUND_ONLY"
RETURN = "RETURN_REFUND"
INTERCEPT = "INTERCEPT_REFUND"
MALL_SALES = "/api/mall/after-sales"


def verify(base):
    buyer = register(base)
    other = register(base)
    admin = register(base, admin=True)

    def order_url(number):
        return f"{ORDERS}/{number}"

    def ship(number):
        path = f"/api/admin/orders/{number}/shipment"
        data = write(admin, path, {"carrierCode": "SF"})
        return path, data

    def sign(path, data):
        while data["stage"] != "SIGNED":
            data = write(admin, path + "/advance", {"version": data["version"]})
        return data

    def options(number, account=buyer, status=200):
        return account[0].call(order_url(number) + "/after-sales/options", expected=status)

    def apply(number, type, code, key, status=200, note=None):
        return write(buyer, order_url(number) + "/after-sales",
                     {"type": type, "reasonCode": code, "note": note}, status=status, **{"Idempotency-Key": key})

    def check(number):
        return buyer[0].call(order_url(number))

    number = refund_order(buyer[2])
    assert [entry["type"] for entry in options(number)["options"]] == [REFUND]
    assert options(number, other, 404)
    path, shipment = ship(number)
    assert {entry["type"] for entry in options(number)["options"]} == {RETURN, INTERCEPT}
    assert "deadlineAt" not in options(number)
    assert apply(number, REFUND, "OTHER", "wrong-phase", 409, note="exception")
    assert apply(number, RETURN, "OTHER", "missing-note", 400)
    early = write(buyer, order_url(number) + "/confirm-receipt")
    assert early["status"] == "COMPLETED" and "afterSaleDeadlineAt" not in early
    signed = sign(path, shipment)
    deadline = options(number)["deadlineAt"]
    auto = datetime.fromisoformat(signed["receiptDueAt"].replace("Z", "+00:00"))
    assert (datetime.fromisoformat(deadline.replace("Z", "+00:00")) - auto).total_seconds() == 604800
    assert [entry["type"] for entry in options(number)["options"]] == [RETURN]
    sale = apply(number, RETURN, "QUALITY_ISSUE", "quality")
    assert sale["requestedDeadlineAt"] == deadline
    sale_id = sale["requestId"]
    sale_admin = f"{SALES}/{sale_id}"
    sale_buyer = f"{MALL_SALES}/{sale_id}"
    sql(f"UPDATE order_header SET after_sale_deadline_at=UTC_TIMESTAMP(6) WHERE order_no='{number}'")
    assert apply(number, RETURN, "QUALITY_ISSUE", "quality")["requestId"] == sale_id
    assert write(admin, sale_admin + "/review", {"decision": "REQUEST_INFO", "note": "Describe defect"})["status"] == "NEEDS_INFO"
    assert write(other, sale_buyer + "/supplement", {"note": "not mine"}, status=404)
    assert write(buyer, sale_buyer + "/supplement", {"note": "Defect detail"})["status"] == "PENDING_REVIEW"
    address = {"name": "QA Returns", "phone": "12345678", "address": "1 Test Warehouse"}
    waiting = write(admin, sale_admin + "/review", {"decision": "APPROVE", "returnAddress": address})
    assert waiting["status"] == "WAITING_RETURN" and waiting["returnAddress"] == address
    assert "refundNo" not in waiting
    assert write(admin, sale_admin + "/confirm-return", {"restock": True}, status=409)
    sent = write(buyer, sale_buyer + "/return-shipment", {"carrier": "SF", "trackingNo": "RETURN-123"})
    assert sent["status"] == "RETURN_IN_TRANSIT"
    result = write(admin, sale_admin + "/confirm-return", {"restock": False, "note": "Damaged"})
    assert result["status"] == "REFUNDING" and result["restock"] is False
    assert write(admin, sale_admin + "/confirm-return", {"restock": False})["refundNo"] == result["refundNo"]
    assert write(admin, sale_admin + "/confirm-return", {"restock": True}, status=409)
    assert sql(f"SELECT COUNT(*) FROM refund_transaction WHERE refund_no='{result['refundNo']}'") == "1"

    expired = refund_order(buyer[2])
    sql(f"UPDATE order_header SET after_sale_deadline_at=UTC_TIMESTAMP(6) WHERE order_no='{expired}'")
    assert not options(expired)["options"]
    assert apply(expired, REFUND, "UNWANTED", "too-late", 409)["code"] == "AFTER_SALE_EXPIRED"

    intercept = refund_order(buyer[2])
    path, shipment = ship(intercept)
    sale = apply(intercept, INTERCEPT, "NOT_RECEIVED", "intercept")
    sale_admin = f"{SALES}/{sale['requestId']}"
    approved = write(admin, sale_admin + "/review", {"decision": "APPROVE"})
    assert approved["status"] == "WAITING_INTERCEPT" and "refundNo" not in approved
    sign(path, shipment)
    sql(f"UPDATE order_header SET receipt_due_at=UTC_TIMESTAMP(6) - INTERVAL 1 SECOND WHERE order_no='{intercept}'")
    snapshot = check(intercept)
    assert snapshot["status"] == "SHIPPED" and snapshot["receiptAutoPaused"]
    assert write(admin, sale_admin + "/review", {"decision": "REJECT", "note": "Parcel was delivered"})["status"] == "REJECTED"
    completed = poll(lambda: check(intercept), lambda order: order["status"] == "COMPLETED")
    assert completed["receiptSource"] == "SYSTEM" and not completed["receiptAutoPaused"]
    assert completed["afterSaleDeadlineAt"] == snapshot["afterSaleDeadlineAt"]

    print("Expanded after-sales smoke passed: stage policies, early confirmation, expiration, supplements, "
          "return address and tracking, inspection idempotency, intercept, and automatic receipt recovery.")


if __name__ == "__main__":
    verify(os.environ.get("FULFILLMENT_QA_URL", "http://127.0.0.1:18181"))

