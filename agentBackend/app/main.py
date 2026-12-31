"""青橙优选后端入口。"""

from __future__ import annotations

import sys
from pathlib import Path


local_dependencies = Path(__file__).resolve().parents[1] / ".local-deps"
if local_dependencies.is_dir():
    sys.path.append(str(local_dependencies))

from runtime.logging_setup import configure_agent_logging, access_log_enabled
configure_agent_logging(Path(__file__).resolve().parent)

import uvicorn

from api.routes import app


if __name__ == "__main__":
    uvicorn.run("main:app", host="0.0.0.0", port=8000, access_log=access_log_enabled(), log_config=None, reload=True)
