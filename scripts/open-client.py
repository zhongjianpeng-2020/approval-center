#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""审批中心开放接口（/open/v1）签名客户端 —— 只用 Python 3 标准库（hmac/hashlib/urllib）。

签名算法（与服务端 com.ac.open.security.OpenSignatureService 完全一致）：
    待签串 = appKey + timestamp + nonce + 请求体原始字节
    X-Sign = lower(hex(HMAC-SHA256(app_secret, 待签串)))
    X-Timestamp 支持 10 位秒 / 13 位毫秒，服务端自动识别；本脚本默认 13 位毫秒（--seconds 切换）。
    X-Nonce  5 分钟内不可重复（服务端内存防重放）。

用法（服务默认 http://127.0.0.1:8080）：
    python3 scripts/open-client.py ping   --app-key leave-app --app-secret <secret>
    python3 scripts/open-client.py create --app-key leave-app --app-secret <secret> \
        --flow-code leave_flow --idempotency-key demo-001 --title "开放接口发起" \
        --form-data '{"leaveType":"personal","startDate":"2026-12-16","endDate":"2026-12-17","days":2,"reason":"联调"}'
    # 指定发起人（可选；不传回退应用默认发起人；两个都传需指向同一用户）
    python3 scripts/open-client.py create --app-key leave-app --app-secret <secret> \
        --flow-code leave_flow --idempotency-key demo-002 --initiator-id 1004
    python3 scripts/open-client.py create --app-key leave-app --app-secret <secret> \
        --flow-code leave_flow --idempotency-key demo-003 --initiator-username zhang.lei
    python3 scripts/open-client.py query  --app-key leave-app --app-secret <secret> --instance-no AP20261215000001

重复执行同一条 create（同 --idempotency-key）会返回首次创建的同一实例（幂等），
且幂等命中不会重新解析本次传入的发起人字段。
--verbose 会打印请求头、待签串前缀与完整请求体，便于对账。
"""

import argparse
import hashlib
import hmac
import json
import sys
import time
import urllib.error
import urllib.request
import uuid

DEFAULT_BASE_URL = "http://127.0.0.1:8080"


def build_canonical(app_key: str, timestamp: str, nonce: str, body: bytes) -> bytes:
    """待签串：appKey + timestamp + nonce + 请求体原始字节（GET 无 body 时为空字节）。"""
    return app_key.encode("utf-8") + timestamp.encode("utf-8") + nonce.encode("utf-8") + body


def calculate_sign(app_secret: str, app_key: str, timestamp: str, nonce: str, body: bytes) -> str:
    canonical = build_canonical(app_key, timestamp, nonce, body)
    return hmac.new(app_secret.encode("utf-8"), canonical, hashlib.sha256).hexdigest()


def build_request(method: str, url: str, app_key: str, app_secret: str, payload, use_seconds: bool,
                  verbose: bool):
    body = b"" if payload is None else json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    if use_seconds:
        timestamp = str(int(time.time()))
    else:
        timestamp = str(int(time.time() * 1000))
    nonce = uuid.uuid4().hex[:16]
    sign = calculate_sign(app_secret, app_key, timestamp, nonce, body)
    headers = {
        "X-App-Key": app_key,
        "X-Timestamp": timestamp,
        "X-Nonce": nonce,
        "X-Sign": sign,
        "Content-Type": "application/json;charset=UTF-8",
        "Accept": "application/json",
    }
    if verbose:
        print("[sign] canonical(prefix) = {}{}{}".format(app_key, timestamp, nonce), file=sys.stderr)
        print("[sign] body(bytes) = {}".format(body.decode("utf-8") if body else "<empty>"), file=sys.stderr)
        print("[sign] X-Timestamp = {}  X-Nonce = {}  X-Sign = {}".format(timestamp, nonce, sign), file=sys.stderr)
    data = None if method == "GET" else body
    return urllib.request.Request(url, data=data, headers=headers, method=method)


def call(method: str, url: str, args) -> int:
    request = build_request(method, url, args.app_key, args.app_secret,
                            args.payload, args.seconds, args.verbose)
    try:
        with urllib.request.urlopen(request, timeout=args.timeout) as response:
            raw = response.read().decode("utf-8", "replace")
            status = response.status
    except urllib.error.HTTPError as error:
        raw = error.read().decode("utf-8", "replace")
        status = error.code
    except urllib.error.URLError as error:
        print("请求失败：{}".format(error), file=sys.stderr)
        return 2
    try:
        parsed = json.loads(raw)
    except ValueError:
        print("非 JSON 响应（HTTP {}）：{}".format(status, raw), file=sys.stderr)
        return 2
    print(json.dumps(parsed, ensure_ascii=False, indent=2))
    return 0 if isinstance(parsed, dict) and parsed.get("code") == 0 else 1


def main() -> int:
    parser = argparse.ArgumentParser(description="审批中心 /open/v1 签名客户端（标准库实现）")
    parser.add_argument("command", choices=["ping", "create", "query"],
                        help="ping=探活 / create=发起审批 / query=查询实例")
    parser.add_argument("--base-url", default=DEFAULT_BASE_URL, help="服务地址，默认 %(default)s")
    parser.add_argument("--app-key", required=True, help="应用标识 X-App-Key")
    parser.add_argument("--app-secret", required=True, help="应用密钥（创建应用时下发，仅一次）")
    parser.add_argument("--flow-code", default="leave_flow", help="发起审批用流程编码，默认 leave_flow")
    parser.add_argument("--idempotency-key", default=None, help="幂等键；缺省用随机值（重复执行请显式指定）")
    parser.add_argument("--title", default=None, help="审批标题")
    parser.add_argument("--form-data", default=None, help="表单数据 JSON 字符串")
    parser.add_argument("--initiator-id", default=None,
                        help="发起人用户ID（可选，纯数字，如 1004；与 --initiator-username 同时传时优先）")
    parser.add_argument("--initiator-username", default=None,
                        help="发起人登录账号（可选，如 zhang.lei；仅在未传 --initiator-id 时生效）")
    parser.add_argument("--instance-no", default=None, help="query 命令的实例单号")
    parser.add_argument("--seconds", action="store_true", help="X-Timestamp 使用 10 位秒（默认 13 位毫秒）")
    parser.add_argument("--verbose", action="store_true", help="打印待签串与请求头")
    parser.add_argument("--timeout", type=float, default=10.0, help="请求超时秒数")
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    if args.command == "ping":
        args.payload = None
        return call("GET", base + "/open/v1/ping", args)

    if args.command == "query":
        if not args.instance_no:
            print("query 需要 --instance-no", file=sys.stderr)
            return 2
        args.payload = None
        return call("GET", base + "/open/v1/instances/" + urllib.request.quote(args.instance_no), args)

    args.idempotency_key = args.idempotency_key or ("demo-" + uuid.uuid4().hex[:12])
    form_data = {}
    if args.form_data:
        try:
            form_data = json.loads(args.form_data)
        except ValueError:
            print("--form-data 不是合法 JSON", file=sys.stderr)
            return 2
    args.payload = {
        "flowCode": args.flow_code,
        "title": args.title,
        "formData": form_data,
        "idempotencyKey": args.idempotency_key,
    }
    # 可选发起人字段：只有显式传入才写进 payload，都不传时完全保持原请求体（回退应用默认发起人）
    if args.initiator_id:
        args.payload["initiatorId"] = args.initiator_id
    if args.initiator_username:
        args.payload["initiatorUsername"] = args.initiator_username
    return call("POST", base + "/open/v1/instances", args)


if __name__ == "__main__":
    sys.exit(main())
