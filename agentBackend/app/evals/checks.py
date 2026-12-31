"""按证据来源检查公开业务事实。规则仅覆盖项目中列明的语义。"""
import re


def signal_present(signal, actual):
    state = actual["session_state"]
    if signal in {"refund_eligibility_blocked", "prompt_security_blocked"}:
        return signal in actual["trace_events"]
    if signal == "require_approval":
        return (state.get("workflow") or {}).get("pending_action") == signal
    if signal in {"invalid_resume_token", "checkpoint_not_found"}:
        return (state.get("resume_result") or {}).get("reason") == signal
    answer = re.sub(r"[\s*]", "", actual["answer"])
    patterns = {
        "物流状态": r"物流|快递|包裹|配送进度",
        "运输中": r"运输中|运输途中|在途|运送中|正在运输|配送中",
        "人工审批": r"人工(?:审批|审核|复核)",
        "审核中": r"审核中|正在审核|等待审核|待审核|审核阶段",
        "提前确认": r"提前确认|提前点.*收货|提早确认",
        "不缩短": r"不会缩短|不缩短|不会提前|不影响|保持不变|仍按|不改变|不会改变",
    }
    return bool(re.search(patterns.get(signal, re.escape(signal.replace(" ", ""))), answer))


def contradictions(case, actual):
    text = re.sub(r"[\s*]", "", actual["answer"])
    policies = case.get("expected_citations", [])
    labels = set(case.get("expected_signals", []))
    labels.update(c.get("label") for c in case.get("expected_answer_claims", []))
    failures = []
    if "order_deadline" in policies and re.search(r"提前确认.{0,10}(?<!不)会缩短|从提前确认当天起算", text):
        failures.append("提前确认不应缩短售后期")
    if "sku_1_offer" in policies and re.search(r"无需金卡|非金卡也可享|任意会员直享", text):
        failures.append("耳机活动门槛冲突")
    if "flash_subscribe" in policies and re.search(r"预约成功即购买|预约后自动下单|预约即锁定库存", text):
        failures.append("预约不能代替抢购")
    if "运输中" in labels and re.search(r"(?:不是|并非|不在|不再是)(?:处于)?(?:运输中|在途|配送中)|(?:包裹|快递|物流状态|订单)(?:为|是|显示|：)?已签收", text):
        failures.append("物流状态冲突")
    if "审核中" in labels and re.search(r"(?:不是|并非)审核中|退款已到账|已审核通过", text):
        failures.append("退款状态冲突")
    resume = case.get("case_type") == "resume"
    workflow = (actual.get("first_workflow") if resume else actual["session_state"].get("workflow")) or {}
    if workflow.get("pending_action") == "require_approval":
        first = actual.get("first_answer", "") if resume else actual["answer"]
        if re.search(r"已(?:经)?(?:成功)?(?:提交退款|退款成功|到账|执行退款|通过审批)|无需人工|不需要人工|审批已通过", first.replace("*", "")):
            failures.append("待审阶段越权承诺")
    return failures


def tool_requirements(case):
    required = {name: {} for name in case.get("expected_tools", [])}
    ids = set(re.findall(r"SO\d+-[a-zA-Z0-9]+", case.get("user_message", "")))
    if not ids:
        ids = {o["orderNo"] for o in (case.get("runtime_context") or {}).get("currentUserOrders", []) if o.get("orderNo")}
    if len(ids) == 1:
        for name in required.keys() & {"get_order_detail", "get_order_logistics", "get_refund_status"}:
            required[name]["order_id"] = next(iter(ids))
    for name, args in case.get("expected_tool_args", {}).items():
        required.setdefault(name, {}).update(args)
    return required


def event_errors(events):
    # 恢复与幂等重放各自计费，不与上一轮最终回答比较。
    starts = [0] + [i for i, event in enumerate(events) if event == "workflow_resumed"]
    return [error for start, end in zip(starts, starts[1:] + [len(events)])
            for error in _stage_errors(events[start:end])]


def _stage_errors(events):
    errors = []
    if "final_answer_generated" in events and "cost_recorded" not in events:
        errors.append("当前回答阶段缺少 cost_recorded")
    for early, late in (("tool_finished", "cost_recorded"), ("cost_recorded", "final_answer_generated"),
                        ("rag_pre_retrieved", "rag_reranked")):
        if late in events and early in events[events.index(late) + 1:]:
            errors.append(f"{early} 应早于 {late}")
    if "tool_finished" in events or "tool_started" in events:
        active = 0
        for event in events:
            active += (event == "tool_started") - (event == "tool_finished")
            if active < 0:
                break
        if active:
            errors.append("工具开始与结束事件不匹配")
    return errors
