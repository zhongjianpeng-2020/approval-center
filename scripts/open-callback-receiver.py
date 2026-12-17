#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""联调用的回调接收器（标准库）：打印请求头与报文并返回 {"code":0} 表示成功。

用法：
    python3 scripts/open-callback-receiver.py --port 9099
    python3 scripts/open-callback-receiver.py --port 9099 --app-secret <secret>   # 额外自检回调签名

把 open_app.callback_url 配成 http://127.0.0.1:9099/cb 即可观察真实回调。
"""

import argparse
import hashlib
import hmac
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

APP_SECRET = None


class Handler(BaseHTTPRequestHandler):
    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else b""
        app_key = self.headers.get("X-App-Key") or ""
        timestamp = self.headers.get("X-Timestamp") or ""
        nonce = self.headers.get("X-Nonce") or ""
        sign = self.headers.get("X-Sign") or ""
        print("[callback] path={} eventId={} appKey={} timestamp={} nonce={}".format(
            self.path, self.headers.get("X-Event-Id"), app_key, timestamp, nonce), flush=True)
        print("[callback] body={}".format(body.decode("utf-8", "replace")), flush=True)
        if APP_SECRET:
            canonical = app_key.encode("utf-8") + timestamp.encode("utf-8") + nonce.encode("utf-8") + body
            expected = hmac.new(APP_SECRET.encode("utf-8"), canonical, hashlib.sha256).hexdigest()
            print("[callback] X-Sign={} expected={} verify={}".format(
                sign, expected, "OK" if hmac.compare_digest(sign, expected) else "FAIL"), flush=True)
        response = json.dumps({"code": 0, "msg": "ok"}).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json;charset=UTF-8")
        self.send_header("Content-Length", str(len(response)))
        self.end_headers()
        self.wfile.write(response)

    def log_message(self, fmt, *args):
        return


def main():
    global APP_SECRET
    parser = argparse.ArgumentParser(description="审批中心回调接收器（联调用）")
    parser.add_argument("--port", type=int, default=9099)
    parser.add_argument("--app-secret", default=None, help="提供时校验 X-Sign 并打印 verify=OK/FAIL")
    args = parser.parse_args()
    APP_SECRET = args.app_secret
    print("[callback] listening on http://127.0.0.1:{}".format(args.port), flush=True)
    HTTPServer(("127.0.0.1", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
