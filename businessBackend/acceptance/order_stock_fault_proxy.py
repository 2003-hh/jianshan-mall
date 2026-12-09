"""Local acceptance fixture. Forwards to 18084 and can drop a stock response after commit."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Barrier
from urllib.error import HTTPError
from urllib.request import Request, urlopen
import json, os

directory = Path(os.environ["ORDER_QA_FAULT_DIR"])
barrier = Barrier(2)

class Proxy(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
            chunks = []
            while True:
                size = int(self.rfile.readline().split(b";",1)[0], 16)
                if not size:
                    while self.rfile.readline() not in (b"\r\n", b""):
                        pass
                    break
                chunks.append(self.rfile.read(size))
                self.rfile.read(2)
            payload = b"".join(chunks)
        else:
            payload = self.rfile.read(int(self.headers["Content-Length"]))
        action = self.path.rsplit("/",1)[-1]
        ids = [row["productId"] for row in json.loads(payload)] if action in ("reserve","release") else []
        try:
            switches = json.loads((directory/"fault.json").read_text())
        except (FileNotFoundError, json.JSONDecodeError):
            switches = {}
        if action=="reserve" and switches.get("barrier") in ids:
            barrier.wait(timeout=8)
        request = Request("http://127.0.0.1:18084"+self.path, data=payload,headers={
            "Content-Type":"application/json","X-Trade-Internal-Token":self.headers["X-Trade-Internal-Token"]})
        try:
            response=urlopen(request,timeout=10)
        except HTTPError as error:
            response=error
        with response:
            body=response.read()
            if response.code==200 and ((action=="reserve" and switches.get("dropReserve") in ids)
                                       or (action=="release" and switches.get("dropRelease") in ids)):
                self.close_connection = True
                return
            self.send_response(response.code)
            self.send_header("Content-Type", response.headers.get("Content-Type","application/json"))
            self.send_header("Content-Length",str(len(body)))
            self.end_headers()
            self.wfile.write(body)

ThreadingHTTPServer(("127.0.0.1",18086),Proxy).serve_forever()
