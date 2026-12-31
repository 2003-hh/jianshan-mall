"""单独检查高风险回复边界，不改动 100 条固定回归集。"""
import unittest
import os
from workflows.after_sale_graph import RECEIVED_RETURN_GRAPH
from unittest.mock import patch
from uuid import uuid4

from agents.customer_service_agent import AfterSalesAgent
from api.schemas import ChatRequest
from workflows.answers import blocked_refund_answer, refund_answer, return_answer
from workflows.after_sale_graph import REFUND_APPROVAL_GRAPH


class WorkflowAnswerTests(unittest.TestCase):
    def test_unverified_refund_does_not_imply_shipment(self):
        for status in ['CANCELED', 'UNKNOWN', 'PENDING_PAYMENT']:
            order = {'fulfillmentStatus': status}
            eligible, reason = REFUND_APPROVAL_GRAPH.assess_eligibility(order)
            self.assertFalse(eligible)
            answer = blocked_refund_answer(order, reason)
            self.assertNotIn('已经发货', answer)
            self.assertNotIn('等待人工审批', answer)
        self.assertIn('支付', blocked_refund_answer(None, 'payment_not_paid'))

    def test_invalid_combination_fails_closed(self):
        for status in ['blocked', 'completed', None]:
            workflow = dict(order_id='A', status=status, workflow_type='unshipped_refund',
                            pending_action='require_approval')
            self.assertIn('无法核实', refund_answer(workflow))
        workflow = dict(order_id='B', status='paused', workflow_type='received_return',
                        pending_action='prepare_return_application',
                        eligibility_status='eligible_for_application',
                        eligibility_reason='signed_time_missing')
        self.assertIn('无法核实', return_answer(workflow, order_id='B'))

    @patch.dict(os.environ, {"AGENT_COURSE_TODAY": "2026-07-15"})
    def test_actual_graph_output(self):
        for day, phrase in [(8, "可以准备退货申请"), (7, "超过商城售后截止时间")]:
            order = dict(orderNo="DEMO", fulfillmentStatus="DELIVERED",
                         deliveredAt=f"2026-07-{day:02}T09:00:00", returnable=True,
                         afterSaleDeadlineAt=f"2026-07-{day+8:02}T00:00:00+08:00")
            graph = RECEIVED_RETURN_GRAPH.run(order, return_reason="七天无理由", citations=[])
            text = return_answer(graph, order_id=order["orderNo"])
            self.assertIn("DEMO", text)
            self.assertIn(phrase, text)
            self.assertIn("无法核实", return_answer(graph, order_id=None))

    def test_model_cannot_replace_decision(self):
        agent = AfterSalesAgent()
        request = ChatRequest(session_id='check-'+uuid4().hex, runtime_user_id='U1001',
                              user_message='退货退款', reasoning_view='teaching')
        with patch.object(agent.answer_model_client, 'compose_answer',
                          side_effect=AssertionError('不应由模型改写交易结论')) as compose:
            for intent in ('refund_request','return_request'):
                for action in ('answer_user','transfer_to_human','ask_clarification'):
                    result = agent._compose_final_answer(
                        request=request, intent=intent, answer='未提交', risk_level='high',
                        next_action=action, tool_calls=[], citations=[], workflow=None,
                        cache_hit=False, degraded=False, enable_reasoning=True, context_report={})
                    self.assertEqual(result.answer, '未提交')
                    self.assertFalse(result.used_model)
                    self.assertIsNone(result.reasoning_content)
            compose.assert_not_called()


if __name__ == '__main__':
    unittest.main()
