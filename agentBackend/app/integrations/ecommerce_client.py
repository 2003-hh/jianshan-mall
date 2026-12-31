"""青橙优选业务后端集成层。项目代码通过这里获取实时订单事实。"""

from __future__ import annotations

import json
import os
import re
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Literal
from uuid import uuid4

import httpx
import yaml
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

from config.settings import ecommerce_base_url, load_agent_env

DEMO_SEED_ORDER_MIRRORS: dict[str, dict[str, Any]] = {
    "SO20260601090000008-a1000008": {
        "orderNo": "SO20260601090000008-a1000008",
        "userId": "U1001",
        "paymentStatus": "PAID",
        "fulfillmentStatus": "PAID_PENDING_SHIPMENT",
        "items": [{"productName": "降噪蓝牙耳机"}],
    },
    "SO20260602103000009-a1000009": {
        "orderNo": "SO20260602103000009-a1000009",
        "userId": "U1001",
        "paymentStatus": "PAID",
        "fulfillmentStatus": "SHIPPED",
        "logisticsStatus": "IN_TRANSIT",
        "items": [{"productName": "65W GaN 快充充电器"}],
    },
    "SO20260712090000010-a1000010": {
        "orderNo": "SO20260712090000010-a1000010",
        "userId": "U1001",
        "paymentStatus": "PAID",
        "fulfillmentStatus": "DELIVERED",
        "logisticsStatus": "SIGNED",
        "deliveredAt": "2026-07-12T09:00:00",
        "returnable": True,
        "items": [{"productName": "降噪蓝牙耳机", "returnable": True}],
    },
}

DEMO_SEED_PRODUCT_MIRRORS: list[dict[str, Any]] = [
    {
        "id": 1,
        "name": "声境 Air Pro 主动降噪耳机",
        "code": "SKU-AUD-101",
        "category": "影音娱乐",
        "price": 599.0,
        "stock": 520,
        "active": True,
        "returnable": True,
        "highlights": "主动降噪，双设备连接",
        "promotion": None,
    }
]

DEMO_SEED_AFTER_SALE_MIRRORS: dict[str, list[dict[str, Any]]] = {
    "SO20260602103000009-a1000009": [
        {
            "requestId": "AS-STORY-REFUND-0009",
            "orderNo": "SO20260602103000009-a1000009",
            "userId": "U1001",
            "requestType": "REFUND",
            "status": "REVIEWING",
        }
    ]
}


from contextvars import ContextVar

selected_sale: ContextVar[dict[str, Any] | None] = ContextVar("selected_sale", default=None)
mall_grant: ContextVar[str] = ContextVar("mall_grant", default="")


def demo_seed_mirror_enabled() -> bool:
    """业务种子镜像只供显式离线项目测试使用，不能掩盖在线接口故障。"""
    return not mall_grant.get() and os.getenv("AGENT_COURSE_OFFLINE_FACTS") == "1"


def _with_fact_source(value: dict[str, Any], source: str) -> dict[str, Any]:
    return {**value, "_fact_source": source}

def delegated_service_headers() -> dict[str, str]:
    """售后服务只用业务事实中的当前用户构造已认证 Agent 服务身份。"""
    load_agent_env()
    if not mall_grant.get():
        return {}
    token = os.getenv("AGENT_BRIDGE_TOKEN", "")
    bridge = Path(__file__).resolve().parents[2] / ".jianshan" / "bridge.properties"
    if not token and bridge.is_file():
        token = next((line.partition("=")[2].strip()
                      for line in bridge.read_text(encoding="utf-8").splitlines()
                      if line.startswith("agent.bridge.token=")), "")
    return {"X-Agent-Service-Token": token.strip(), "X-Agent-Grant": mall_grant.get()}


def ecommerce_get(
    path: str,
) -> dict[str, Any] | list[Any] | None:
    """封装业务后端 GET 调用，统一处理响应结构和错误边界。"""
    # 项目业务后端通常运行在 localhost；不继承宿主机 HTTP 代理，避免本地请求被代理劫持。
    with httpx.Client(timeout=5, trust_env=False) as client:
        response = client.get(
            f"{ecommerce_base_url()}{path}",
            headers=delegated_service_headers() if path.startswith("/api/agent/private/") else {},
        )
    response.raise_for_status()
    payload = response.json()
    if not isinstance(payload, dict) or payload.get("success") is not True:
        return None
    return payload.get("data")

def order_fact_from_ecommerce(target_order_no: str, current_user_id: str) -> dict[str, Any] | None:
    """从业务后端读取订单事实；失败时返回空值，交给 Agent 降级或转人工。"""
    if mall_grant.get():
        if not re.fullmatch(r"[a-zA-Z0-9_-]+", target_order_no):
            return None
        order = ecommerce_get(f"/api/agent/private/orders/{target_order_no}")
        if isinstance(order, dict) and order.get("userId") == current_user_id:
            return _with_fact_source(order, "trade-service")
        return None
    if not demo_seed_mirror_enabled():
        return None
    mirror = DEMO_SEED_ORDER_MIRRORS.get(target_order_no)
    return _with_fact_source(mirror, "demo_seed_mirror") if mirror else None


def products_from_ecommerce(keyword: str) -> list[dict[str, Any]]:
    """查询实时商品事实；项目离线演练只回退到固定、可识别的商品样例。"""
    try:
        query_keyword = product_query_keyword(keyword)
        products = ecommerce_get(f"/api/agent/products?{httpx.QueryParams({'keyword': query_keyword})}")
    except Exception:
        products = None
    if isinstance(products, list):
        return [_with_fact_source(item, "product-service") for item in products if isinstance(item, dict)]
    if not demo_seed_mirror_enabled():
        return []
    normalized = keyword.replace(" ", "")
    return [
        _with_fact_source(item, "demo_seed_mirror")
        for item in DEMO_SEED_PRODUCT_MIRRORS
        if product_query_keyword(normalized) in str(item.get("name"))
    ]


def product_query_keyword(user_message: str) -> str:
    """把自然语言商品咨询收窄成业务后端可搜索的关键词。"""
    from rag.catalog import product_term, SEARCH_TERMS
    term = product_term(user_message)
    if term:
        return SEARCH_TERMS.get(term, term)
    for keyword in ("耳机", "相机", "蓝牙"):
        if keyword in user_message:
            return keyword
    return user_message.strip()


def after_sale_requests_from_ecommerce(order_id: str, current_user_id: str) -> list[dict[str, Any]] | None:
    """按订单号读取售后进度；None 表示业务接口不可用，空列表表示确认没有记录。"""
    sale = selected_sale.get()
    if mall_grant.get() and sale is not None:
        return [_with_fact_source(sale, "trade-service")] if sale.get("orderNo") == order_id else None
    requests = None
    if mall_grant.get() and re.fullmatch(r"[a-zA-Z0-9_-]+", order_id):
        requests = ecommerce_get(f"/api/agent/private/orders/{order_id}/after-sales")
    if isinstance(requests, list):
        return [_with_fact_source(item, "trade-service") for item in requests if isinstance(item, dict)]
    if not demo_seed_mirror_enabled():
        return None
    return [_with_fact_source(item, "demo_seed_mirror") for item in DEMO_SEED_AFTER_SALE_MIRRORS.get(order_id, [])]
