"""正式售后图使用同步 Redis 最新检查点，保留中断写入，按独立工作流恢复。"""
from base64 import b64decode, b64encode
import json

from langgraph.checkpoint.base import BaseCheckpointSaver, CheckpointTuple, WRITES_IDX_MAP
from state.session_state import client


class SupportSaver(BaseCheckpointSaver):
    """每个 thread 只运行单层串行图，不提供历史回滚。"""

    @staticmethod
    def key(config):
        return "jianshan:agent:sale:graph:" + config["configurable"]["thread_id"]

    def pack(self, obj):
        kind, raw = self.serde.dumps_typed(obj)
        return json.dumps([kind, b64encode(raw).decode("ascii")])

    def unpack(self, data):
        kind, raw = json.loads(data)
        return self.serde.loads_typed((kind, b64decode(raw)))

    def get_tuple(self, config):
        key = self.key(config)
        data = client.get(key)
        if data is None:
            return None
        checkpoint, metadata = self.unpack(data)
        cid = checkpoint["id"]
        given = config["configurable"].get("checkpoint_id")
        if given and given != cid:
            return None
        saved = {"configurable": {**config["configurable"], "checkpoint_ns": "", "checkpoint_id": cid}}
        pending = [self.unpack(value) for value in client.hvals(f"{key}:{cid}")]
        return CheckpointTuple(saved, checkpoint, metadata, pending_writes=pending)

    def put(self, config, checkpoint, metadata, new_versions):
        key = self.key(config)
        values = checkpoint["channel_values"]
        # 未完成正式售后不依赖聊天有效期。未提交草稿留出通知重试窗口。
        ttl = None if values.get("request_id") and not values.get("closed") else 30 * 86400
        previous = config["configurable"].get("checkpoint_id")
        with client.pipeline() as pipe:
            pipe.set(key, self.pack((checkpoint, metadata)), ex=ttl)
            if previous:
                pipe.delete(f"{key}:{previous}")
            pipe.execute()
        return {"configurable": {"thread_id": config["configurable"]["thread_id"],
                                 "checkpoint_ns": "", "checkpoint_id": checkpoint["id"]}}

    def put_writes(self, config, writes, task_id, task_path=""):
        key = self.key(config) + ":" + config["configurable"]["checkpoint_id"]
        with client.pipeline() as pipe:
            for position, (channel, value) in enumerate(writes):
                idx = WRITES_IDX_MAP.get(channel, position)
                write = self.pack((task_id, channel, value))
                save = pipe.hset if idx < 0 else pipe.hsetnx
                save(key, f"{task_id}:{idx}", write)
            pipe.expire(key, 30 * 86400)
            pipe.execute()
