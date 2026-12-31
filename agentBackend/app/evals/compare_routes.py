"""逐题运行真实 Agent，单独记录规则守卫之前的路由结果。仅用于固定演示用例。"""
import json
import os
import sys
import time
from pathlib import Path

import yaml
from pydantic import ValidationError

from api.routes import eval_runner
from api.schemas import RoutePlanCandidate
from models.router_client import RouteModelClient
from state.session_state import client

from config.settings import CASES_PATH

folder = CASES_PATH.parent / "evals"
labels = yaml.safe_load((folder / 'route_labels.yml').read_text(encoding='utf8'))
rows = eval_runner.load_cases()
assert list(labels) == [r['case_id'] for r in rows]
invoke = RouteModelClient._invoke_chain
chat = eval_runner.agent.chat
route = eval_runner.agent.route_model_client.plan_route_candidate


def observe_output(*args, **kwargs):
    raw = invoke(*args, **kwargs)
    payload = RouteModelClient._extract_json_object(raw)
    item['candidate'] = payload
    try:
        RoutePlanCandidate.model_validate(payload)
    except ValidationError as e:
        item['errors'] = [{'field': '.'.join(map(str, err['loc'])), 'error': err['msg']}
                          for err in e.errors(include_input=False, include_url=False)]
    return raw


def observe_route(*args, **kwargs):
    start = time.perf_counter()
    result = route(*args, **kwargs)
    item.update(valid=result.candidate is not None, fallback=result.fallback_reason,
                raw_intent=result.candidate.intent if result.candidate else None,
                route_ms=round((time.perf_counter()-start)*1000))
    return result


def observe_chat(*args, **kwargs):
    result = chat(*args, **kwargs)
    item['intent'] = result.session_state['intent']
    item['sources'] = [c.arguments.get('fact_source') for c in result.tool_calls]
    item['final_model'] = result.session_state['model']['final_answer']['used_model']
    return result


if __name__ == '__main__':
    RouteModelClient._invoke_chain = staticmethod(observe_output)
    eval_runner.agent.route_model_client.plan_route_candidate = observe_route
    eval_runner.agent.chat = observe_chat
    assert client.ping()
    with Path(sys.argv[1]).open('x', encoding='utf8') as out:
        for key, expected in labels.items():
            item = dict(case=key, expected=expected)
            try:
                result = eval_runner.run(key).results[0]
                item.update(passed=result.passed, failures=result.failure_categories,
                            missing=result.missing_signals, forbidden=result.forbidden_text_hits,
                            answer=result.actual_answer, tools=result.actual_tools,
                            citations=result.actual_citations, events=result.actual_trace_events)
            except Exception as exc:
                item.update(passed=False, exception=type(exc).__name__)
            print(json.dumps(item, ensure_ascii=False), file=out, flush=True)
