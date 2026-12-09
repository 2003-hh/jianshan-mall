"""Order-core acceptance against disposable MySQL plus a local stock fault proxy."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import re
from subprocess import check_output
from time import monotonic, sleep
from urllib.request import Request, urlopen
from uuid import uuid4

from verify_trade import Client


def poll(predicate, seconds=35):
    deadline = monotonic() + seconds
    while monotonic() < deadline:
        value = predicate()
        if value:
            return value
        sleep(0.3)
    raise AssertionError("Timed out waiting for durable order recovery")


def sql(statement):
    schema = os.environ["ORDER_QA_DB"]
    assert re.fullmatch(r"Ecommerce_order_core_qa_[0-9]+", schema)
    return check_output(["E:/software/MySQL/MySQL Server 8.0/bin/mysql.exe", "--no-defaults",
                         "--host=127.0.0.1", "--port=13317", "--user="+os.environ["MALL_DB_USER"],
                         "--database="+schema, "--batch", "--skip-column-names", "--execute="+statement],
                        text=True).strip()


def verify(base, fault_dir):
    guest, a, b, admin = (Client(base) for _ in range(4))
    orders, cart, preview = "/api/mall/orders", "/api/mall/cart/items", "/api/mall/checkout/preview"
    admin_orders, products = "/api/admin/orders", "/api/admin/products"
    assert guest.call(orders, expected=401)["code"] == "UNAUTHORIZED"
    assert guest.call(admin_orders, expected=401)["code"] == "UNAUTHORIZED"
    assert guest.call("/internal/trade/stock/JM-" + "a"*32, expected=404)
    credentials = [{"username":"qa_order_"+uuid4().hex[:10], "password":uuid4().hex} for _ in range(2)]
    for client, account in zip((a, b), credentials):
        client.register(account)
        client.login(account)
    assert a.call(admin_orders, expected=403)["code"] == "FORBIDDEN"
    atk, btk = a.token(), b.token()
    admin.login({"username":os.environ["TRADE_QA_ADMIN_USER"],"password":os.environ["TRADE_QA_ADMIN_PASSWORD"]})
    adm = admin.token()
    cat = admin.call("/api/admin/product-categories")["items"][0]["id"]
    marker = "QA-ORDER-" + uuid4().hex
    address_input = {"name":"QA Receiver","phone":"12345678901","region":"Original Region","street":"Original Street"}
    aid = a.call("/api/mall/addresses","POST",address_input,201,atk)["id"]
    bid = b.call("/api/mall/addresses","POST",address_input,201,btk)["id"]

    def fixture(number, stock):
        item = {"name":f"{marker}-{number}","code":f"{marker}-{number}","stock":stock,"categoryId":cat,
                "price":"19.90","imageUrl":"/products/noise-cancelling-earbuds.png"}
        row = admin.call(products,"POST",item,201,adm)
        admin.call(f"{products}/{row['id']}/status","PUT",{"active":True,"version":row["version"]},headers=adm)
        return row["id"], item

    def stock(pid):
        return admin.call(f"{products}/{pid}")["stock"]

    def intent(pid, address, quantity=1):
        return {"mode":"BUY_NOW","productId":pid,"quantity":quantity,"addressId":address}

    def quote(client, headers, params):
        result = client.call(preview,"POST",params,headers=headers)
        assert result["canSubmit"] and result["checkoutTokenExpiresAt"]
        assert "QA Receiver" not in result["checkoutToken"]
        return {**params,"checkoutToken":result["checkoutToken"]}

    def submit(client, headers, data, key=None, expected=201):
        return client.call(orders,"POST",data,expected,{**headers,"Idempotency-Key":key or uuid4().hex})

    def cancel(client, headers, order, expected=200):
        return client.call(f"{orders}/{order['orderNo']}/cancel","POST",expected=expected,headers=headers)

    def control(**values):
        (fault_dir/"fault.json").write_text(json.dumps(values),encoding="utf-8")

    p1, fields = fixture(1, 8)
    row = a.call(f"{cart}/{p1}","PUT",{"quantity":3},headers=atk)
    cart_intent = {"mode":"CART","addressId":aid}
    stale_cart = quote(a, atk, cart_intent)
    a.call(f"{cart}/{p1}","PUT",{"quantity":4,"id":row["id"],"version":row["version"]},headers=atk)
    assert submit(a, atk, stale_cart, expected=409)["code"] == "CHECKOUT_CHANGED"
    row = a.call(f"{cart}/{p1}")
    a.call(f"{cart}/{p1}","PUT",{"quantity":3,"id":row["id"],"version":row["version"]},headers=atk)
    payload = quote(a, atk, cart_intent)
    key = uuid4().hex
    same_session = {**atk,**a.cookie_header(),"Idempotency-Key":key}

    def parallel_submit(_):
        return Client(base).call(orders,"POST",payload,None,same_session)

    with ThreadPoolExecutor(max_workers=2) as threads:
        statuses = sorted(threads.map(parallel_submit, range(2)))
    assert statuses == [200,201], statuses
    order = submit(a, atk, payload, key, expected=200)
    no = order["orderNo"]
    assert order["status"]=="PENDING_PAYMENT" and order["paymentStatus"]=="UNPAID" and order["canCancel"]
    assert order["payable"]=="59.70" and order["freight"]=="0.00" and not order["canPay"]
    assert stock(p1)==5 and a.call(cart)["total"]==0
    assert sql(f"SELECT COUNT(*) FROM order_header WHERE order_no='{no}'")=="1"
    assert submit(a, atk, {**payload,"addressId":bid}, key, 409)["code"]=="IDEMPOTENCY_CONFLICT"
    assert b.call(f"{orders}/{no}",expected=404)["code"]=="ORDER_NOT_FOUND"
    assert cancel(b,btk,order,404)["code"]=="ORDER_NOT_FOUND"
    assert admin.call(admin_orders+"?orderNo="+no)["items"][0]["address"]["phone"]=="***8901"
    assert admin.call(admin_orders+"/"+no)["address"]["street"]=="Original Street"
    admin.call(admin_orders+"/SO20260422110000002-a1000002",expected=404)
    legacy=admin.call(admin_orders+"/SO20260422081500002-a1000002")
    assert legacy["status"]=="PAID_PENDING_SHIPMENT" and legacy["items"][0]["name"]
    assert a.call(orders+"?status=PENDING_PAYMENT")["total"]==1

    prior=quote(a,atk,intent(p1,aid))
    latest=admin.call(f"{products}/{p1}")
    edit={k:v for k,v in fields.items() if k not in ("code","stock")}
    admin.call(f"{products}/{p1}","PUT",{**edit,"name":"Renamed fixture","price":"21.00","version":latest["version"]},headers=adm)
    assert submit(a,atk,prior,expected=409)["code"]=="CHECKOUT_CHANGED"
    before_address=quote(a,atk,intent(p1,aid))
    a.call(f"/api/mall/addresses/{aid}","PUT",{**address_input,"street":"Changed Street"},headers=atk)
    assert submit(a,atk,before_address,expected=409)["code"]=="CHECKOUT_CHANGED"
    detail=a.call(f"{orders}/{no}")
    assert detail["address"]["street"]=="Original Street" and detail["items"][0]["unitPrice"]=="19.90"
    assert detail["items"][0]["name"]==fields["name"] and detail["items"][0]["productCode"]==fields["code"]

    sql(f"UPDATE order_header SET payment_started_at=UTC_TIMESTAMP(6), expires_at=UTC_TIMESTAMP(6) WHERE order_no='{no}'")
    assert cancel(a,atk,order,409)["code"]=="PAYMENT_REQUIRES_RECONCILIATION"
    sleep(1.2)
    assert stock(p1)==5 and a.call(f"{orders}/{no}")["status"]=="PENDING_PAYMENT"
    assert sql(f"SELECT payment_status FROM order_header WHERE order_no='{no}'")=="UNPAID"
    sql(f"UPDATE order_header SET payment_started_at=NULL, expires_at=DATE_ADD(UTC_TIMESTAMP(6),INTERVAL 5 MINUTE) WHERE order_no='{no}'")
    assert cancel(a,atk,order)["status"]=="CANCELLED"
    assert cancel(a,atk,order)["status"]=="CANCELLED" and stock(p1)==8 and a.call(cart)["total"]==0
    a.call("/api/mall/auth/logout","POST",headers=atk)
    a.login(credentials[0])
    atk=a.token()
    assert a.call(f"{orders}/{no}")["status"]=="CANCELLED"

    p2, _=fixture(2,1)
    p3, _=fixture(3,4)
    def ledger(number, action, lines=None):
        headers={"X-Trade-Internal-Token":os.environ["TRADE_INTERNAL_TOKEN"],"Content-Type":"application/json"}
        route=f"http://127.0.0.1:18084/internal/trade/stock/{number}"+("/"+action if action else "")
        req=Request(route, data=None if lines is None else json.dumps(lines).encode(), headers=headers)
        with urlopen(req,timeout=10) as response:
            return json.load(response)

    number="JM-"+uuid4().hex
    lines=[{"productId":p2,"quantity":2,"unitPrice":"19.90"},{"productId":p3,"quantity":1,"unitPrice":"19.90"}]
    assert ledger(number,"reserve",lines)["failureCode"]=="INSUFFICIENT_STOCK"
    assert ledger(number,"",None)["status"]=="REJECTED"
    assert stock(p2)==1 and stock(p3)==4
    abort="JM-"+uuid4().hex
    assert ledger(abort,"release",[lines[1]])["status"]=="RELEASED"
    assert ledger(abort,"reserve",[lines[1]])["status"]=="RELEASED" and stock(p3)==4

    # Force both submissions past quote validation before the last unit is reserved.
    control(barrier=p2)
    q1, q2=(quote(a,atk,intent(p2,aid)),quote(b,btk,intent(p2,bid)))
    with ThreadPoolExecutor(max_workers=2) as threads:
        results=list(threads.map(lambda values: submit(*values),[(a,atk,q1),(b,btk,q2)]))
    control()
    assert sorted(item["status"] for item in results)==["CREATE_FAILED","PENDING_PAYMENT"], results
    assert stock(p2)==0
    assert next(x for x in results if x["status"]=="CREATE_FAILED")["failureCode"]=="INSUFFICIENT_STOCK"

    a.call(f"{cart}/{p3}","PUT",{"quantity":2},headers=atk)
    buy=submit(a,atk,quote(a,atk,intent(p3,aid)))
    assert buy["source"]=="BUY_NOW" and a.call(f"{cart}/{p3}")["quantity"]==2
    assert buy["status"]=="PENDING_PAYMENT" and stock(p3)==3
    sql(f"UPDATE order_header SET expires_at=UTC_TIMESTAMP(6) WHERE order_no='{buy['orderNo']}'")
    expired=poll(lambda: (row if (row:=a.call(f"{orders}/{buy['orderNo']}"))["status"]=="CANCELLED" else None))
    assert expired["closeReason"]=="PAYMENT_EXPIRED" and stock(p3)==4

    control(dropReserve=p3)
    pending=submit(a,atk,quote(a,atk,cart_intent),expected=202)
    pending_no=pending["orderNo"]
    assert pending["status"]=="CREATING" and stock(p3)==2
    current=a.call(f"{cart}/{p3}")
    a.call(f"{cart}/{p3}","PUT",{"quantity":1,"id":current["id"],"version":current["version"]},headers=atk)
    (fault_dir/"restart.request").touch()
    poll(lambda:(fault_dir/"restart.done").exists())
    control(dropRelease=p3)
    sql(f"UPDATE order_header SET next_action_at=UTC_TIMESTAMP(6) WHERE order_no='{pending_no}'")
    resumed=poll(lambda: (row if (row:=a.call(f"{orders}/{pending_no}"))["status"]=="PENDING_PAYMENT" else None))
    assert stock(p3)==2 and a.call(f"{cart}/{p3}")["quantity"]==1
    closing=cancel(a,atk,resumed,202)
    assert closing["status"]=="CLOSING" and stock(p3)==4
    control()
    sql(f"UPDATE order_header SET next_action_at=UTC_TIMESTAMP(6) WHERE order_no='{pending_no}'")
    poll(lambda:a.call(f"{orders}/{pending_no}")["status"]=="CANCELLED")
    assert cancel(a,atk,resumed)["status"]=="CANCELLED" and stock(p3)==4
    print("Order gateway: snapshots, quote changes, idempotency, admin/consumer ownership, atomic stock, "
          "last-unit race, durable restart and release recovery, cart CAS cleanup, expiry and payment safeguard passed.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", required=True)
    parser.add_argument("--fault-dir", required=True, type=Path)
    args = parser.parse_args()
    verify(args.base, args.fault_dir)
