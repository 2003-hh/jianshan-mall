"""项目内置知识片段。售后服务把售后、订单、秒杀和会员规则集中成可引用 Citation。"""

from __future__ import annotations

import hashlib
from dataclasses import dataclass
from typing import Any

from api.schemas import *
from runtime.logging_setup import log_agent_event
from rag.catalog import product_term, PRODUCTS
from rag.rerank import rank_policies
from rag.documents import load_knowledge_citation
from rag.hybrid_retrieval import normalize_query, retrieve_knowledge
from safety.source_guard import inspect_source
from state.session_state import COMMON_HIT_CACHE

REFUND_POLICY = load_knowledge_citation("after_sale_policy.md")
RETURN_POLICY = load_knowledge_citation("received_return_policy.md")
MIN_EVIDENCE_SCORE = 0.34


@dataclass(frozen=True)
class KnowledgePathResult:
    """稳定知识路径的确定性结果，供 Agent 编排层直接拼装响应。"""

    answer: str
    citations: list[Citation]
    risk_level: RiskLevel
    next_action: NextAction
    needs_human_approval: bool
    cache_hit: bool = False
    cache_key: str | None = None
    rerank: dict[str, Any] | None = None
    retrieval_debug: dict[str, Any] | None = None
    trace_events: tuple[tuple[str, dict[str, Any]], ...] = ()


def low_confidence_result(session_id: str, intent: Intent) -> KnowledgePathResult:
    """纯知识低置信场景保守兜底，不让模型编造隐藏规则。"""
    answer = (
        "没有检索到青橙优选已发布且与当前问题充分匹配的可信 FAQ，我不能用相似但无关的知识代替答案。建议补充具体问题，或转人工客服进一步核实。"
        if intent == "faq_query"
        else "没有找到和问题对应的青橙优选规则，我不能编造优惠或服务承诺。请提供商品型号或具体业务环节，也可以转人工客服核实。"
    )
    log_agent_event(
        "RAG_LOW_CONFIDENCE",
        "可信证据不足，RAG 已停止生成并转入保守兜底",
        teaching=True,
        intent=intent,
        evidence_count=0,
        next_action="transfer_to_human",
    )
    return KnowledgePathResult(
        answer=answer,
        citations=[],
        risk_level="medium",
        next_action="transfer_to_human",
        needs_human_approval=False,
        trace_events=(
            (
                "rag_low_confidence_fallback",
                {
                    "session_id": session_id,
                    "intent": intent,
                    "hit_count": 0,
                    "retrieval_stage": "pre_retrieval",
                    "pending_action": "transfer_to_human",
                    "status": "low_confidence",
                },
            ),
        ),
    )


def faq_knowledge_result(session_id: str, user_message: str) -> KnowledgePathResult:
    """按真实问题选择 FAQ 证据；公共缓存只保存通过证据门的知识答案。"""
    term = product_term(user_message)
    retrieval = retrieve_knowledge(user_message, "faq_query", top_k=8)
    citation = next(
        (
            item
            for item in retrieval.citations
            if (item.metadata or {}).get("knowledge_domain") == "faq"
            and (term in item.metadata.get("tags", []) if term else not PRODUCTS.keys() & set(item.metadata.get("tags", [])))
            and item.score >= MIN_EVIDENCE_SCORE
        ),
        None,
    )
    if citation is None:
        log_agent_event(
            "RAG_EVIDENCE_GATE",
            "FAQ 候选未通过最低证据分数门",
            teaching=True,
            accepted=False,
            threshold=MIN_EVIDENCE_SCORE,
            candidates=[
                {"policy_id": (item.metadata or {}).get("policy_id"), "score": item.score}
                for item in retrieval.citations
            ],
        )
        fallback = low_confidence_result(session_id, "faq_query")
        return KnowledgePathResult(
            answer=fallback.answer,
            citations=[],
            risk_level=fallback.risk_level,
            next_action=fallback.next_action,
            needs_human_approval=fallback.needs_human_approval,
            retrieval_debug={
                **retrieval.debug,
                "faq_selection": {
                    "accepted": False,
                    "reason": "no_candidate_passed_evidence_gate",
                    "threshold": MIN_EVIDENCE_SCORE,
                    "selected_policy_id": None,
                },
            },
            trace_events=fallback.trace_events,
        )

    metadata = citation.metadata or {}
    policy_id = str(metadata["policy_id"])
    index_version = str(retrieval.debug["index_version"])
    cache_key = f"faq:{index_version}:{policy_id}"
    source_report = inspect_source("rag_document", citation.snippet)
    if source_report["tainted"]:
        log_agent_event(
            "RAG_SOURCE_GUARD",
            "候选知识包含不可信指令，已在进入 Prompt 前拒绝",
            teaching=True,
            policy_id=policy_id,
            source=citation.source,
            guard_reason=source_report.get("reason"),
        )
        fallback = low_confidence_result(session_id, "faq_query")
        return KnowledgePathResult(
            answer=fallback.answer,
            citations=[],
            risk_level=fallback.risk_level,
            next_action=fallback.next_action,
            needs_human_approval=fallback.needs_human_approval,
            retrieval_debug={
                **retrieval.debug,
                "faq_selection": {
                    "accepted": False,
                    "reason": "tainted_knowledge_rejected",
                    "threshold": MIN_EVIDENCE_SCORE,
                    "selected_policy_id": policy_id,
                },
            },
            trace_events=fallback.trace_events,
        )
    selection_debug = {
        **retrieval.debug,
        "faq_selection": {
            "accepted": True,
            "reason": "top_ranked_candidate_passed_evidence_gate",
            "threshold": MIN_EVIDENCE_SCORE,
            "selected_policy_id": policy_id,
            "selected_score": citation.score,
            "knowledge_version": metadata.get("knowledge_version"),
            "cache_key": cache_key,
        },
    }
    log_agent_event(
        "RAG_EVIDENCE_GATE",
        "FAQ 头部候选已通过证据门",
        teaching=True,
        accepted=True,
        threshold=MIN_EVIDENCE_SCORE,
        selected_policy_id=policy_id,
        selected_score=citation.score,
        knowledge_version=metadata.get("knowledge_version"),
    )
    cached = COMMON_HIT_CACHE.get(cache_key)
    if cached:
        log_agent_event(
            "RAG_ANSWER_CACHE_HIT",
            "已命中经过证据校验的公共知识答案缓存",
            teaching=True,
            cache_key=cache_key,
            policy_id=policy_id,
            cache_scope=metadata.get("cache_scope") or "public_shared",
        )
        answer = str(cached["answer"])
    else:
        answer = citation.snippet.strip()
        # policy_id 与索引版本共同确定公共知识；模型话术和 Runtime Context 永不进入缓存。
        COMMON_HIT_CACHE[cache_key] = {
            "answer": answer,
            "policy_id": policy_id,
            "knowledge_version": str(metadata.get("knowledge_version") or index_version),
            "query_fingerprint": hashlib.sha256(normalize_query(user_message).encode("utf-8")).hexdigest()[:12],
            "source": "verified_knowledge_answer",
            "scope": str(metadata.get("cache_scope") or "public_shared"),
        }
        log_agent_event(
            "RAG_ANSWER_CACHE_WRITE",
            "可信知识答案已写入公共缓存，Runtime Context 不进入缓存",
            teaching=True,
            cache_key=cache_key,
            policy_id=policy_id,
            knowledge_version=metadata.get("knowledge_version"),
            cache_scope=metadata.get("cache_scope") or "public_shared",
        )
    return KnowledgePathResult(
        answer=answer,
        citations=[citation],
        risk_level="low",
        next_action="answer_user",
        needs_human_approval=False,
        cache_hit=bool(cached),
        cache_key=cache_key,
        retrieval_debug=selection_debug,
        trace_events=(
            (
                "rag_pre_retrieved",
                {
                    "session_id": session_id,
                    "hit_count": 1,
                    "retrieval_stage": "pre_retrieval",
                    "policy_id": policy_id,
                    "score": citation.score,
                    "knowledge_version": metadata.get("knowledge_version"),
                },
            ),
        ),
    )


def promotion_policy_result(session_id: str, user_message: str) -> KnowledgePathResult:
    """重排活动与会员政策，只向回答层提供适用的条款。"""
    normalized = normalize_query(user_message)
    if any(term in normalized for term in ("隐藏券", "火星会员", "不存在的活动", "未知活动", "未发布")):
        return low_confidence_result(session_id, "promotion_query")

    retrieval = retrieve_knowledge(user_message, "promotion_query", top_k=8)
    candidates = retrieval.citations
    found, rows = rank_policies(user_message, candidates)
    by_id = {c.metadata["policy_id"]: c for c in candidates}
    applicable = [r["policy_id"] for r in rows if r["eligible"] and r["initial"] >= MIN_EVIDENCE_SCORE]
    selected = applicable[:1]
    for row in rows:
        row["selected"] = row["policy_id"] in selected
        if row["initial"] < MIN_EVIDENCE_SCORE:
            row["reasons"].append("初始证据不足")
    debug = {
        "mode": "metadata_rules",
        "policy_ids": [row["policy_id"] for row in rows],
        "scores": {row["policy_id"]: row["score"] for row in rows},
        "reasons": {row["policy_id"]: row["reasons"] for row in rows},
        "tags": found, "candidates": rows, "selected": selected,
    }
    events = (
        ("rag_pre_retrieved", {
            "session_id": session_id, "hit_count": len(selected),
            "retrieval_stage": "pre_retrieval", "policy_id": next(iter(selected), None),
            "candidate_policy_ids": list(by_id),
        }),
        ("rag_reranked", {
            "session_id": session_id, "mode": debug["mode"],
            "reranked_policy_ids": debug["policy_ids"], "top_policy_id": next(iter(selected), None),
            "rerank_reasons": debug["reasons"], "candidates": rows, "tags": found,
        }),
    )
    if not selected:
        fallback = low_confidence_result(session_id, "promotion_query")
        return KnowledgePathResult(
            answer=fallback.answer, citations=[], risk_level=fallback.risk_level,
            next_action=fallback.next_action, needs_human_approval=False,
            rerank=debug, retrieval_debug=retrieval.debug, trace_events=events + fallback.trace_events,
        )
    citations = [by_id[key] for key in selected]
    return KnowledgePathResult(
        answer="\n".join(c.snippet for c in citations), citations=citations,
        risk_level="low", next_action="answer_user", needs_human_approval=False,
        rerank=debug, retrieval_debug=retrieval.debug, trace_events=events,
    )
