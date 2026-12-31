"""青橙优选商品、会场与秒杀环节约束。分数用于排序，不代表通过审核的概率。"""
from api.schemas import Citation
from rag.catalog import product_term, PRODUCTS

FLASH = {
    "取消预约": ("取消预约", "撤销预约", "取消提醒"),
    "预约": ("预约", "提醒", "预订"),
    "地址": ("地址", "改址", "收货地"),
    "冷却": ("冷却", "关单", "再抢", "取消订单", "未付款", "未支付", "没付钱"),
    "限购": ("限购", "几件", "几次", "两件", "多件", "最多", "限量"),
    "重复提交": ("重复", "多次提交", "点两次", "连点"),
    "库存": ("库存", "回补", "额度"),
    "建单": ("建单", "pending", "created", "超时", "订单号"),
    "结果": ("结果", "failed", "none", "失败", "无记录"),
}


def rank_policies(question: str, candidates: list[Citation]):
    query = question.lower().replace(" ", "")
    product = product_term(query)
    flash = "秒杀" in query or "抢购" in query
    found = {t for t in ("金卡", "银卡", "国补") if t in query}
    if flash:
        found.add("秒杀")
        topic = next((t for t, words in FLASH.items() if any(w in query for w in words)), None)
        if topic:
            found.add(topic)
    elif product:
        found.add(product)
    rows = []
    for c in candidates:
        tags = set(c.metadata["tags"])
        matched = tags & found
        excluded = set()
        missing = set()
        if flash:
            if "秒杀" not in tags:
                excluded.add("非秒杀活动")
            missing = (tags & FLASH.keys()) - found
        elif "秒杀" in tags:
            missing.add("秒杀")
        elif product:
            excluded = (tags & PRODUCTS.keys()) - {product}
        else:
            missing.add("商品型号")
        delta = .16 * len(matched) - .25 * len(excluded) - .20 * bool(missing)
        reasons = []
        if matched:
            reasons.append(f"匹配 {'、'.join(sorted(matched))} +{.16 * len(matched):.2f}")
        if excluded:
            reasons.append(f"互斥 {'、'.join(sorted(excluded))} −{.25 * len(excluded):.2f}")
        if missing:
            reasons.append(f"未明确{'、'.join(sorted(missing))} −0.20")
        rows.append(dict(policy_id=c.metadata["policy_id"], title=c.title, tags=sorted(tags),
                         initial=c.score, score=round(c.score + delta, 3), reasons=reasons,
                         eligible=not (excluded or missing)))
    rows.sort(key=lambda row: row["score"], reverse=True)
    return sorted(found), rows
