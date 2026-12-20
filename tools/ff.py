#!/usr/bin/env python3
"""FocusFlow CLI for recording experiment runs and writing word counts.

Standard library only. Configured via FOCUSFLOW_URL and FOCUSFLOW_TOKEN.
"""

from __future__ import annotations

import argparse
import datetime
import json
import math
import os
import queue
import secrets
import signal
import socket
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from typing import Any

DEFAULT_TIMEOUT_SECONDS = 5.0
MAX_CALL_WALL_SECONDS = 20.0
MAX_RETRIES = 3
DEFAULT_HEARTBEAT_SECONDS = 300.0
LOCALHOST_NAMES = frozenset({"localhost", "127.0.0.1", "::1"})


class FocusFlowError(Exception):
    """Raised when a FocusFlow API call or configuration fails."""


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise FocusFlowError(f"Refusing HTTP {code} redirect to avoid leaking credentials")


def generate_uuidv7() -> str:
    """Generate an RFC 9562 UUIDv7 string using only the standard library."""
    timestamp_ms = time.time_ns() // 1_000_000
    rand_a = secrets.randbits(12)
    rand_b = secrets.randbits(62)
    value = (timestamp_ms & 0xFFFFFFFFFFFF) << 80
    value |= 0x7 << 76
    value |= (rand_a & 0xFFF) << 64
    value |= 0b10 << 62
    value |= rand_b & ((1 << 62) - 1)
    return str(uuid.UUID(int=value))


def utc_now_iso() -> str:
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.%fZ")


def validate_base_url(raw_url: str) -> str:
    url = raw_url.strip().rstrip("/")
    if not url:
        raise FocusFlowError("FOCUSFLOW_URL is not set")
    parsed = urllib.parse.urlsplit(url)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise FocusFlowError(f"Invalid FOCUSFLOW_URL: {raw_url!r}")
    hostname = (parsed.hostname or "").lower()
    if parsed.scheme != "https" and hostname not in LOCALHOST_NAMES:
        raise FocusFlowError(
            f"HTTPS is required for FOCUSFLOW_URL (got {parsed.scheme}://{hostname}); "
            "plain HTTP is allowed only for localhost"
        )
    return url


def load_config() -> tuple[str, str]:
    url = validate_base_url(os.environ.get("FOCUSFLOW_URL", ""))
    token = os.environ.get("FOCUSFLOW_TOKEN", "").strip()
    if not token:
        raise FocusFlowError("FOCUSFLOW_TOKEN is not set")
    return url, token


def _retry_base_delay() -> float:
    raw = os.environ.get("FOCUSFLOW_RETRY_DELAY", "").strip()
    if raw:
        try:
            value = float(raw)
            if value >= 0:
                return value
        except ValueError:
            pass
    return 1.0


def _is_retryable_http_status(status: int) -> bool:
    return status == 429 or 500 <= status <= 599


def api_call(
    base_url: str,
    token: str,
    method: str,
    path: str,
    payload: dict[str, Any] | None = None,
    *,
    timeout_seconds: float = DEFAULT_TIMEOUT_SECONDS,
    max_wall_seconds: float = MAX_CALL_WALL_SECONDS,
    max_retries: int = MAX_RETRIES,
) -> dict[str, Any] | None:
    """Execute one FocusFlow ingest request with bounded retries and no redirects."""
    url = f"{base_url}{path}"
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    headers = {
        "Authorization": f"Bearer {token}",
        "Accept": "application/json",
    }
    if data is not None:
        headers["Content-Type"] = "application/json"

    opener = urllib.request.build_opener(_NoRedirectHandler)
    deadline = time.monotonic() + max_wall_seconds
    base_delay = _retry_base_delay()
    last_error: str = "request failed"

    for attempt in range(max_retries + 1):
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            break
        req_timeout = min(timeout_seconds, remaining)
        req = urllib.request.Request(url, data=data, headers=headers, method=method)
        try:
            with opener.open(req, timeout=req_timeout) as resp:
                raw = resp.read()
                if not raw:
                    return None
                return json.loads(raw.decode("utf-8"))
        except FocusFlowError:
            raise
        except urllib.error.HTTPError as exc:
            if 300 <= exc.code <= 399:
                raise FocusFlowError(
                    f"Refusing HTTP {exc.code} redirect to avoid leaking credentials"
                ) from exc
            detail = _extract_error_detail(exc)
            last_error = f"HTTP {exc.code}: {detail}" if detail else f"HTTP {exc.code}"
            if not _is_retryable_http_status(exc.code) or attempt >= max_retries:
                raise FocusFlowError(last_error) from exc
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            last_error = str(exc)
            if attempt >= max_retries:
                raise FocusFlowError(last_error) from exc

        sleep_for = min(base_delay * (2**attempt), max(0.0, deadline - time.monotonic()))
        if sleep_for > 0:
            time.sleep(sleep_for)

    raise FocusFlowError(last_error)


def _extract_error_detail(exc: urllib.error.HTTPError) -> str:
    try:
        raw = exc.read()
        if not raw:
            return ""
        parsed = json.loads(raw.decode("utf-8", errors="replace"))
        if isinstance(parsed, dict):
            for key in ("detail", "title", "message", "error"):
                val = parsed.get(key)
                if isinstance(val, str) and val.strip():
                    return val.strip()
    except Exception:
        return ""
    return ""


def validate_metrics_dict(obj: Any) -> dict[str, int | float | str]:
    if not isinstance(obj, dict):
        raise ValueError("metrics must be a JSON object")
    if len(obj) > 50:
        raise ValueError("metrics may contain at most 50 keys")
    cleaned: dict[str, int | float | str] = {}
    for key, value in obj.items():
        if not isinstance(key, str) or not key or len(key) > 40:
            raise ValueError(f"invalid metric key: {key!r}")
        if isinstance(value, bool):
            raise ValueError(f"metric {key!r} must be a number or string, not boolean")
        if isinstance(value, (int, float)):
            if not math.isfinite(value):
                raise ValueError(f"metric {key!r} must be finite")
            cleaned[key] = value
        elif isinstance(value, str):
            if len(value) > 200:
                raise ValueError(f"metric {key!r} string value exceeds 200 characters")
            cleaned[key] = value
        else:
            raise ValueError(f"metric {key!r} must be a number or string")
    return cleaned


def load_metrics_file(path: str) -> dict[str, int | float | str]:
    with open(path, "r", encoding="utf-8") as handle:
        data = json.load(handle)
    return validate_metrics_dict(data)


def parse_metric_pairs(pairs: list[str]) -> dict[str, int | float | str]:
    parsed: dict[str, Any] = {}
    for item in pairs:
        if "=" not in item:
            raise ValueError(f"metric must use key=value format: {item!r}")
        key, raw_val = item.split("=", 1)
        key = key.strip()
        raw_val = raw_val.strip()
        parsed[key] = _coerce_metric_value(raw_val)
    return validate_metrics_dict(parsed)


def _coerce_metric_value(raw: str) -> int | float | str:
    if raw.lower() in {"true", "false", "nan", "inf", "-inf", "+inf"}:
        return raw
    try:
        return int(raw)
    except ValueError:
        pass
    try:
        num = float(raw)
        if math.isfinite(num):
            return num
    except ValueError:
        pass
    return raw


class _BackgroundReporter:
    """Runs FocusFlow API calls off the main thread so wrapped commands never block."""

    def __init__(self, base_url: str, token: str, run_id: str, heartbeat_seconds: float):
        self._base_url = base_url
        self._token = token
        self._run_id = run_id
        self._heartbeat_seconds = max(0.05, heartbeat_seconds)
        self._tasks: queue.Queue[tuple[str, str, dict[str, Any] | None] | None] = queue.Queue()
        self._stop_heartbeats = threading.Event()
        self._warned = False
        self._warn_lock = threading.Lock()
        self._thread = threading.Thread(target=self._worker, name="ff-reporter", daemon=True)
        self._thread.start()

    def _warn_once(self, message: str) -> None:
        with self._warn_lock:
            if not self._warned:
                self._warned = True
                print(f"ff warning: {message}", file=sys.stderr)

    def enqueue(self, method: str, path: str, payload: dict[str, Any] | None = None) -> None:
        self._tasks.put((method, path, payload))

    def finish_and_join(self, finish_payload: dict[str, Any]) -> None:
        self._stop_heartbeats.set()
        self._tasks.put(("PUT", f"/api/v1/ingest/runs/{self._run_id}", finish_payload))
        self._tasks.put(None)
        self._thread.join(timeout=MAX_CALL_WALL_SECONDS + 2.0)

    def _worker(self) -> None:
        next_heartbeat = time.monotonic() + self._heartbeat_seconds
        while True:
            timeout = None
            if not self._stop_heartbeats.is_set():
                timeout = max(0.01, next_heartbeat - time.monotonic())
            try:
                task = self._tasks.get(timeout=timeout)
            except queue.Empty:
                if not self._stop_heartbeats.is_set():
                    self._send("POST", f"/api/v1/ingest/runs/{self._run_id}/heartbeat", None)
                    next_heartbeat = time.monotonic() + self._heartbeat_seconds
                continue

            if task is None:
                return
            method, path, payload = task
            self._send(method, path, payload)

    def _send(self, method: str, path: str, payload: dict[str, Any] | None) -> None:
        try:
            api_call(self._base_url, self._token, method, path, payload)
        except FocusFlowError as exc:
            self._warn_once(f"FocusFlow API call failed ({exc}); continuing without blocking")


def _build_run_metadata(args: argparse.Namespace) -> dict[str, Any]:
    body: dict[str, Any] = {}
    if getattr(args, "project_id", None):
        body["projectId"] = args.project_id
    elif getattr(args, "project", None):
        body["project"] = args.project
    if getattr(args, "task_id", None):
        body["taskId"] = args.task_id
    if getattr(args, "note", None) is not None:
        body["note"] = args.note
    host = getattr(args, "host", None) or socket.gethostname()[:60]
    if host:
        body["host"] = host[:60]
    return body


def _cmd_run_wrap(argv: list[str]) -> int:
    if "--" in argv:
        sep = argv.index("--")
        ff_args = argv[:sep]
        child_cmd = argv[sep + 1 :]
    else:
        ff_args = argv
        child_cmd = []

    parser = argparse.ArgumentParser(
        prog="ff run",
        description="Wrap a command as a FocusFlow experiment run with periodic heartbeats.",
    )
    parser.add_argument("--name", required=True, help="Run name (max 120 characters)")
    parser.add_argument("--id", dest="run_id", help="Optional client UUIDv7 run ID")
    parser.add_argument("--project", help="Project name")
    parser.add_argument("--project-id", help="Project UUID")
    parser.add_argument("--task-id", help="Task UUID")
    parser.add_argument("--host", help="Host label (defaults to local hostname)")
    parser.add_argument("--note", help="Optional note (max 500 characters)")
    parser.add_argument("--metrics-file", help="JSON file of flat metrics to upload when the command exits")
    parser.add_argument(
        "--heartbeat-seconds",
        type=float,
        default=DEFAULT_HEARTBEAT_SECONDS,
        help="Heartbeat interval in seconds (default: 300)",
    )
    args = parser.parse_args(ff_args)

    if not child_cmd:
        parser.error("expected a command after '--', e.g. ff run --name exp -- python train.py")

    run_id = args.run_id or generate_uuidv7()
    started_at = utc_now_iso()
    metadata = _build_run_metadata(args)

    reporter: _BackgroundReporter | None = None
    try:
        base_url, token = load_config()
        reporter = _BackgroundReporter(base_url, token, run_id, args.heartbeat_seconds)
        start_payload = {
            **metadata,
            "name": args.name,
            "status": "RUNNING",
            "startedAt": started_at,
        }
        reporter.enqueue("PUT", f"/api/v1/ingest/runs/{run_id}", start_payload)
    except FocusFlowError as exc:
        print(f"ff warning: {exc}; running command without FocusFlow reporting", file=sys.stderr)

    child_env = os.environ.copy()
    child_env.pop("FOCUSFLOW_TOKEN", None)

    try:
        proc = subprocess.Popen(child_cmd, env=child_env)
    except OSError as exc:
        print(f"ff: failed to start command {child_cmd[0]!r}: {exc}", file=sys.stderr)
        if reporter is not None:
            reporter.finish_and_join(
                {
                    **metadata,
                    "name": args.name,
                    "status": "FAILED",
                    "startedAt": started_at,
                    "finishedAt": utc_now_iso(),
                }
            )
        return 127

    def _forward_signal(signum: int, _frame: Any) -> None:
        try:
            proc.send_signal(signum)
        except ProcessLookupError:
            pass

    prev_int = signal.getsignal(signal.SIGINT)
    prev_term = signal.getsignal(signal.SIGTERM)
    signal.signal(signal.SIGINT, _forward_signal)
    signal.signal(signal.SIGTERM, _forward_signal)
    try:
        rc = proc.wait()
    finally:
        signal.signal(signal.SIGINT, prev_int)
        signal.signal(signal.SIGTERM, prev_term)

    exit_code = 128 + (-rc) if rc < 0 else rc
    finished_at = utc_now_iso()

    metrics: dict[str, int | float | str] | None = None
    if args.metrics_file:
        try:
            metrics = load_metrics_file(args.metrics_file)
        except (OSError, ValueError, json.JSONDecodeError) as exc:
            print(
                f"ff warning: could not read metrics file {args.metrics_file!r} ({exc}); "
                "finishing run without metrics",
                file=sys.stderr,
            )

    if reporter is not None:
        finish_payload: dict[str, Any] = {
            **metadata,
            "name": args.name,
            "status": "SUCCEEDED" if exit_code == 0 else "FAILED",
            "startedAt": started_at,
            "finishedAt": finished_at,
        }
        if metrics is not None:
            finish_payload["metrics"] = metrics
        reporter.finish_and_join(finish_payload)

    return exit_code


def _cmd_run_start(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="ff run start",
        description="Create a RUNNING experiment run and print its UUIDv7 ID.",
    )
    parser.add_argument("--name", required=True, help="Run name (max 120 characters)")
    parser.add_argument("--id", dest="run_id", help="Optional client UUIDv7 run ID")
    parser.add_argument("--project", help="Project name")
    parser.add_argument("--project-id", help="Project UUID")
    parser.add_argument("--task-id", help="Task UUID")
    parser.add_argument("--host", help="Host label (defaults to local hostname)")
    parser.add_argument("--note", help="Optional note (max 500 characters)")
    args = parser.parse_args(argv)

    base_url, token = load_config()
    run_id = args.run_id or generate_uuidv7()
    payload = {
        **_build_run_metadata(args),
        "name": args.name,
        "status": "RUNNING",
        "startedAt": utc_now_iso(),
    }
    api_call(base_url, token, "PUT", f"/api/v1/ingest/runs/{run_id}", payload)
    print(run_id)
    return 0


def _collect_manual_metrics(metrics_file: str | None, pairs: list[str]) -> dict[str, int | float | str]:
    merged: dict[str, int | float | str] = {}
    if metrics_file:
        merged.update(load_metrics_file(metrics_file))
    if pairs:
        merged.update(parse_metric_pairs(pairs))
    return validate_metrics_dict(merged)


def _cmd_run_metrics(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="ff run metrics",
        description="Merge metrics or a note into an existing experiment run.",
    )
    parser.add_argument("run_id", help="Run UUIDv7")
    parser.add_argument("--metrics-file", help="JSON file of flat metrics")
    parser.add_argument("--metric", action="append", default=[], help="Metric in key=value form (repeatable)")
    parser.add_argument("--note", help="Optional note to update")
    args = parser.parse_args(argv)

    base_url, token = load_config()
    metrics = _collect_manual_metrics(args.metrics_file, args.metric)
    payload: dict[str, Any] = {}
    if metrics:
        payload["metrics"] = metrics
    if args.note is not None:
        payload["note"] = args.note
    if not payload:
        parser.error("provide at least one of --metrics-file, --metric, or --note")
    api_call(base_url, token, "PUT", f"/api/v1/ingest/runs/{args.run_id}", payload)
    return 0


def _cmd_run_finish(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="ff run finish",
        description="Mark an experiment run SUCCEEDED or FAILED.",
    )
    parser.add_argument("run_id", help="Run UUIDv7")
    parser.add_argument(
        "--status",
        choices=["SUCCEEDED", "FAILED"],
        help="Final status (defaults to SUCCEEDED, or derived from --exit-code)",
    )
    parser.add_argument("--exit-code", type=int, help="Derive status from command exit code (0=SUCCEEDED)")
    parser.add_argument("--metrics-file", help="JSON file of flat metrics")
    parser.add_argument("--metric", action="append", default=[], help="Metric in key=value form (repeatable)")
    parser.add_argument("--note", help="Optional note")
    args = parser.parse_args(argv)

    status = args.status
    if status is None:
        if args.exit_code is not None:
            status = "SUCCEEDED" if args.exit_code == 0 else "FAILED"
        else:
            status = "SUCCEEDED"

    base_url, token = load_config()
    payload: dict[str, Any] = {
        "status": status,
        "finishedAt": utc_now_iso(),
    }
    if args.metrics_file or args.metric:
        payload["metrics"] = _collect_manual_metrics(args.metrics_file, args.metric)
    if args.note is not None:
        payload["note"] = args.note
    api_call(base_url, token, "PUT", f"/api/v1/ingest/runs/{args.run_id}", payload)
    return 0


def _cmd_run(argv: list[str]) -> int:
    if not argv or argv[0] in {"-h", "--help"}:
        print(
            "usage: ff run --name NAME [options] -- COMMAND [ARGS...]\n"
            "       ff run {start|metrics|finish} [options]\n\n"
            "Track experiment runs by wrapping a command or calling start/metrics/finish directly.\n"
            "Run 'ff run <subcommand> --help' for subcommand details."
        )
        return 0
    sub = argv[0]
    if sub == "start":
        return _cmd_run_start(argv[1:])
    if sub == "metrics":
        return _cmd_run_metrics(argv[1:])
    if sub == "finish":
        return _cmd_run_finish(argv[1:])
    return _cmd_run_wrap(argv)


def _cmd_words(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(
        prog="ff words",
        description="Record a project word count measurement in FocusFlow.",
    )
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--project", help="Project name")
    group.add_argument("--project-id", help="Project UUID")
    parser.add_argument("count", type=int, help="Word count (0 to 10,000,000)")
    parser.add_argument("--source", help="Optional measurement source label (max 60 characters)")
    parser.add_argument("--counted-at", help="Optional ISO-8601 timestamp (defaults to server now)")
    args = parser.parse_args(argv)

    if args.count < 0 or args.count > 10_000_000:
        parser.error("count must be between 0 and 10,000,000")

    base_url, token = load_config()
    payload: dict[str, Any] = {"words": args.count}
    if args.project_id:
        payload["projectId"] = args.project_id
    else:
        payload["project"] = args.project
    if args.source:
        payload["source"] = args.source
    if args.counted_at:
        payload["countedAt"] = args.counted_at

    api_call(base_url, token, "POST", "/api/v1/ingest/word-counts", payload)
    return 0


def main(argv: list[str] | None = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    if not args or args[0] in {"-h", "--help"}:
        print(
            "usage: ff {run|words} ...\n\n"
            "FocusFlow CLI (standard library only).\n"
            "Environment variables:\n"
            "  FOCUSFLOW_URL    Base server URL (HTTPS required except localhost)\n"
            "  FOCUSFLOW_TOKEN  Personal API token with runs:write and/or words:write\n\n"
            "Commands:\n"
            "  run    Wrap a command as an experiment run, or call start/metrics/finish\n"
            "  words  Record a word count for a project\n"
        )
        return 0

    command = args[0]
    try:
        if command == "run":
            return _cmd_run(args[1:])
        if command == "words":
            return _cmd_words(args[1:])
    except (FocusFlowError, ValueError, OSError, json.JSONDecodeError) as exc:
        print(f"ff: {exc}", file=sys.stderr)
        return 1

    print(f"ff: unknown command {command!r} (expected 'run' or 'words')", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main())
