"""青橙优选会话与审批状态。反馈和回填列表仅用于本地调试。"""
import json
import os
from typing import Any

from redis import Redis
from api.schemas import FeedbackRecord
from config.settings import load_agent_env

load_agent_env()

client = Redis.from_url(
    os.getenv("JIANSHAN_AGENT_REDIS_URL", "redis://127.0.0.1:16389/0"),
    decode_responses=True, socket_connect_timeout=2, socket_timeout=3,
)


class RedisState:
    def __init__(self, namespace: str, ttl: int):
        self.prefix = f"jianshan:agent:v1:{namespace}:"
        self.ttl = ttl

    def key(self, identity):
        return self.prefix + json.dumps(identity, ensure_ascii=False)

    def get(self, identity):
        raw = client.get(self.key(identity))
        return json.loads(raw) if raw is not None else None

    def __setitem__(self, identity, value):
        client.set(self.key(identity), json.dumps(value, ensure_ascii=False), ex=self.ttl)

    def claim(self, identity, value) -> bool:
        return bool(client.set(self.key(identity), json.dumps(value), ex=self.ttl, nx=True))

    def increment(self, identity) -> int:
        key = self.key(identity)
        with client.pipeline() as pipe:
            return pipe.incr(key).expire(key, self.ttl).execute()[0]


SESSION_MEMORIES = RedisState("memory", 86400)
MESSAGE_COUNT_BY_SESSION = RedisState("turn", 86400)
COMMON_HIT_CACHE = RedisState("faq", 3600)
WORKFLOW_CHECKPOINTS = RedisState("checkpoint", 86400)
SUBMITTED_ACTIONS = RedisState("submitted", 604800)
FEEDBACK_RECORDS: list[FeedbackRecord] = []
BACKFILLED_CASES: list[dict[str, Any]] = []
